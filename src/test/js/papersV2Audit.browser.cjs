// Run against the isolated full-stack Papers lab with Playwright and Chromium.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {chromium} = require('playwright');
const {expect} = require('playwright/test');

const base = process.env.APE_BROWSER_URL;
const out = process.env.APE_BROWSER_ARTIFACTS;
assert.equal(base, 'http://127.0.0.1:18185');
assert.ok(process.env.APE_BROWSER_LOGIN && out);
const edit = '/api/papers-v2/21';
const remove = '/api/papers-v2/11';
const editor = '#paperEditor';
const deletion = '#paperDelete';
const results = [];

async function login(page, name) {
    await page.goto(base + '/login');
    await page.locator('[name=username]').fill(name);
    await page.locator('[name=password]').fill(process.env.APE_BROWSER_LOGIN);
    await Promise.all([page.waitForNavigation(), page.locator('button[type=submit]').click()]);
    assert.equal(new URL(page.url()).searchParams.has('error'), false);
}

async function response(page, method, url, action, status) {
    const [res] = await Promise.all([
        page.waitForResponse(r => new URL(r.url()).pathname === url && r.request().method() === method),
        action()
    ]);
    assert.equal(res.status(), status);
    return res;
}

async function readPaper(page) {
    const result = await page.request.get(base + edit);
    assert.equal(result.status(), 200);
    return result.json();
}

async function updatePaper(page, payload) {
    const status = await page.evaluate(async ({url, payload}) => {
        const token = document.querySelector('meta[name=pv2-csrf]').content;
        const header = document.querySelector('meta[name=pv2-csrf-header]').content;
        return (await fetch(url, {method: 'PUT', headers: {
            'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID(), [header]: token
        }, body: JSON.stringify(payload)})).status;
    }, {url: edit, payload});
    assert.equal(status, 200);
}

async function openEditor(page) {
    await page.locator('tr[data-paper-id="21"] [data-edit-paper]').click();
    await expect(page.locator('#paperDelta')).toBeVisible();
}

async function logout(context) {
    const tab = await context.newPage();
    await tab.goto(base + '/logout');
    await Promise.all([tab.waitForNavigation(), tab.locator('form button[type=submit]').click()]);
    await tab.close();
}

async function recoverLogin(page, link, reload, account) {
    const [tab] = await Promise.all([page.waitForEvent('popup'), page.locator(link).click()]);
    await login(tab, account);
    await tab.close();
    await Promise.all([page.waitForEvent('load'), page.locator(reload).click()]);
}

async function run(browser) {
    const context = await browser.newContext({viewport: {width: 900, height: 1050}, serviceWorkers: 'block'});
    await context.route('**/*', route => new URL(route.request().url()).origin === base ? route.continue() : route.abort());
    const page = await context.newPage();
    const concurrent = await context.newPage();
    const puts = [];
    page.on('request', request => {
        if (request.method() === 'PUT' && new URL(request.url()).pathname === edit) {
            puts.push(request.postDataJSON());
        }
    });
    const submit = page.locator(editor + ' button[type=submit]');
    const review = page.locator('[data-editor-review-office]');
    const assertBlocked = async expected => {
        await expect(review).toBeEnabled();
        await expect(submit).toBeDisabled();
        await expect(page.locator('#paperEditorMessage')).toContainText('Филиал');
        await expect(page.locator('#paperDelta')).toHaveValue('+3');
        await page.locator(editor + ' form').evaluate(form => form.dispatchEvent(new Event('submit', {cancelable: true})));
        assert.equal(puts.length, expected);
    };
    const move = async officeId => {
        await concurrent.goto(base + '/papers');
        const {paper, version} = await readPaper(concurrent);
        await updatePaper(concurrent, {expectedVersion: version, delta: 0, metadata: {
            name: paper.name, cell: paper.cell, density: paper.density, width: paper.width, height: paper.height, officeId
        }});
    };

    await login(page, 'paper-lab');
    await page.goto(base + '/papers');
    const seeded = await readPaper(page);
    assert.deepEqual([seeded.version, seeded.paper.name, seeded.paper.cell, seeded.paper.sheets, seeded.paper.officePaper.id],
        ['0', 'Tracked', 'B-1', 19, 2], 'Expected the fresh synthetic browser fixture');
    await openEditor(page);
    await page.locator('#paperDelta').fill('+3');
    await page.locator(editor + ' .pv2-editor-close').click();
    await page.locator('[data-editor-close-draft]').click();
    await move(1);
    await openEditor(page);
    await assertBlocked(0);
    await page.reload();
    await page.locator('[data-recover-paper="21"]').click();
    await assertBlocked(0);
    await page.screenshot({path: path.join(out, 'office-review.png')});
    await review.click();
    assert.equal(puts.length, 0);
    // A new stock delta in the same office increments the version before our submit.
    const {version} = await readPaper(concurrent);
    await updatePaper(concurrent, {expectedVersion: version, delta: 2, expectedOfficeId: 1});
    await response(page, 'PUT', edit, () => submit.click(), 200);
    assert.equal(puts[0].expectedOfficeId, 1);
    await expect(page.locator(editor)).toBeHidden();
    assert.equal((await readPaper(concurrent)).paper.sheets, 24);
    results.push('Office change blocks PUT after close/reload; explicit review and same-office concurrent delta pass');

    await openEditor(page);
    await page.locator('#paperDelta').fill('+3');
    await move(2);
    await logout(context);
    await response(page, 'PUT', edit, () => submit.click(), 403);
    await expect(page.locator('[data-editor-login]')).toBeVisible();
    await recoverLogin(page, '[data-editor-login]', '[data-editor-reload]', 'paper-lab');
    await page.locator('[data-recover-paper="21"]').click();
    await assertBlocked(2);
    await expect(page.locator('[data-editor-retry]')).toBeHidden();
    assert.equal((await readPaper(concurrent)).paper.sheets, 24);
    await review.click();
    await response(page, 'PUT', edit, () => submit.click(), 200);
    assert.equal(puts[2].expectedOfficeId, 2);
    assert.equal((await readPaper(concurrent)).paper.sheets, 27);
    results.push('Office change after real logout and 403 requires review after reauthentication');

    await login(page, 'paper-lab-super');
    await page.goto(base + '/papersKrilova');
    const journal = async () => {
        const result = await page.request.get(base + '/api/paperLogs');
        assert.equal(result.status(), 200);
        return result.json();
    };
    const beforeDelete = await journal();
    const requests = [];
    let previews = 0;
    page.on('request', request => {
        const url = new URL(request.url()).pathname;
        if (url === remove && request.method() === 'DELETE') {
            requests.push({key: request.headers()['idempotency-key'], body: request.postData()});
        }
        if (url === remove + '/delete-preview') previews++;
    });
    await page.locator('tr[data-paper-id="11"] [data-paper-menu-toggle]').click();
    await page.locator('tr[data-paper-id="11"] [data-paper-delete]').click();
    await expect(page.locator(deletion + ' button[type=submit]')).toBeEnabled();
    let committed;
    await page.route('**' + remove, async route => {
        committed = (await route.fetch({maxRedirects: 0, maxRetries: 0})).status();
        await route.abort('failed');
    }, {times: 1});
    await page.locator(deletion + ' button[type=submit]').click();
    await expect(page.locator(deletion + ' [data-operation-message]')).toContainText('сохранена');
    assert.equal(committed, 204);
    assert.equal(requests.length, 1);
    assert.equal((await page.request.get(base + remove + '/delete-preview')).status(), 404);
    const afterDelete = await journal();
    assert.equal(afterDelete.length, beforeDelete.length + 1);
    await page.locator(deletion + ' footer [data-operation-close]').click();
    await page.reload();
    await expect(page.locator('tr[data-paper-id="11"]')).toHaveCount(0);
    await page.locator('#paperDeleteRecovery button').click();
    assert.equal(previews, 2);
    await logout(context);
    await response(page, 'DELETE', remove, () => page.locator('[data-delete-retry]').click(), 403);
    await expect(page.locator(deletion + ' [data-request-actions] a')).toBeVisible();
    await recoverLogin(page, deletion + ' [data-request-actions] a', deletion + ' [data-request-actions] button', 'paper-lab-both');
    await expect(page.locator('#paperDeleteRecovery button')).toHaveCount(0);
    assert.equal(requests.length, 2);
    await login(page, 'paper-lab-super');
    await page.goto(base + '/papersKrilova');
    await page.locator('#paperDeleteRecovery button').click();
    assert.equal(requests.length, 2);
    assert.equal(previews, 2);
    await page.screenshot({path: path.join(out, 'delete-recovery.png')});
    await response(page, 'DELETE', remove, () => page.locator('[data-delete-retry]').click(), 204);
    await expect(page.locator(deletion)).toBeHidden();
    await expect(page.locator('#paperDeleteRecovery button')).toHaveCount(0);
    assert.ok(requests[0].key);
    assert.deepEqual(requests, [requests[0], requests[0], requests[0]]);
    assert.deepEqual(await journal(), afterDelete);
    results.push('Committed DELETE with lost reply and 404 preview resolves only on explicit same-account replay with identical bytes');

    await page.locator('tr[data-paper-id="12"] [data-paper-menu-toggle]').click();
    await page.locator('tr[data-paper-id="12"] [data-paper-delete]').click();
    const deleteSubmit = page.locator(deletion + ' button[type=submit]');
    await expect(deleteSubmit).toBeEnabled();
    let blockedDeletes = 0;
    page.on('request', request => {
        if (request.method() === 'DELETE' && new URL(request.url()).pathname === '/api/papers-v2/12') blockedDeletes++;
    });
    await page.evaluate(() => {
        const setItem = Storage.prototype.setItem;
        Storage.prototype.setItem = function (key, value) {
            if (key.startsWith('ape.papers-v2.delete:')) throw new DOMException('Storage unavailable', 'QuotaExceededError');
            return setItem.call(this, key, value);
        };
    });
    await deleteSubmit.click();
    await expect(page.locator(deletion + ' [data-operation-message]')).toContainText('Запрос не отправлен');
    await page.locator('[data-delete-retry]').click();
    await expect(page.locator(deletion + ' [data-operation-message]')).toContainText('Запрос не отправлен');
    assert.equal(blockedDeletes, 0);
    assert.deepEqual(await journal(), afterDelete);
    results.push('DELETE and its manual retry are blocked when the recovery command cannot be persisted');

    await login(page, 'paper-lab');
    await page.goto(base + '/papers');
    await openEditor(page);
    const initial = await readPaper(page);
    const records = [];
    page.on('request', request => {
        if (request.method() === 'PUT' && new URL(request.url()).pathname === edit) {
            records.push({key: request.headers()['idempotency-key'], body: request.postData()});
        }
    });
    const storedCommand = () => page.evaluate(() => {
        const key = 'ape.papers-v2.drafts:/api/papers-v2:7';
        return JSON.parse(sessionStorage.getItem(key))?.['21']?.pending;
    });
    const waitForStoredStatus = status => expect.poll(async () => (await storedCommand())?.status).toBe(status);
    await page.locator('#paperDelta').fill('+4');
    await logout(context);
    await response(page, 'PUT', edit, () => submit.click(), 403);
    await waitForStoredStatus('refused');
    const original = records[0];
    await recoverLogin(page, '[data-editor-login]', '[data-editor-reload]', 'paper-lab');
    await page.locator('[data-recover-paper="21"]').click();
    const retry = page.locator('[data-editor-retry]');
    await expect(retry).toBeEnabled();
    assert.equal(records.length, 1);

    let savedStatus;
    let savedBody;
    await page.route('**' + edit, async route => {
        const saved = await route.fetch({maxRedirects: 0, maxRetries: 0});
        savedStatus = saved.status();
        savedBody = await saved.text();
        await route.abort('failed');
    }, {times: 1});
    await retry.click();
    await expect(page.locator('#paperEditorMessage')).toContainText('Результат сохранения неизвестен');
    assert.equal(savedStatus, 200);
    assert.deepEqual(records, [original, original]);
    await waitForStoredStatus('unknown');
    const applied = await readPaper(page);
    assert.equal(applied.paper.sheets, initial.paper.sheets + 4);
    assert.equal(BigInt(applied.version), BigInt(initial.version) + 1n);
    const journalAfterStock = await journal();
    assert.equal(journalAfterStock.length, afterDelete.length + 1);

    await move(1);
    await page.reload();
    await page.locator('[data-recover-paper="21"]').click();
    await expect(retry).toBeEnabled();
    const unresolved = await storedCommand();
    assert.equal(unresolved.status, 'unknown');
    assert.deepEqual({key: unresolved.key, body: unresolved.body}, original);
    await expect(submit).toBeDisabled();
    await expect(review).toBeHidden();
    await page.locator(editor + ' form').evaluate(form => form.dispatchEvent(new Event('submit', {cancelable: true})));
    assert.equal(records.length, 2);
    await page.screenshot({path: path.join(out, 'put-replay-after-move.png')});
    const replay = await response(page, 'PUT', edit, () => retry.click(), 200);
    assert.equal(await replay.text(), savedBody);
    await expect(page.locator(editor)).toBeHidden();
    assert.equal(await storedCommand(), undefined);
    assert.deepEqual(records, [original, original, original]);
    const final = await readPaper(page);
    assert.equal(final.paper.sheets, initial.paper.sheets + 4);
    assert.equal(final.paper.officePaper.id, 1);
    assert.equal(BigInt(final.version), BigInt(initial.version) + 2n);
    assert.equal((await journal()).length, journalAfterStock.length + 1);
    fs.writeFileSync(path.join(out, 'put-replay-key.txt'), original.key);
    results.push('403, reauthentication, committed lost PUT and office move preserve one original UUID; replay returns identical bytes');
    await context.close();
}

(async () => {
    const browser = await chromium.launch({executablePath: process.env.APE_CHROMIUM_EXECUTABLE, headless: true,
        args: ['--no-proxy-server', '--disable-background-networking', '--disable-component-update']});
    console.log('Chromium ' + browser.version());
    try {
        await run(browser);
    } finally {
        fs.writeFileSync(path.join(out, 'browser-results.json'), JSON.stringify(results, null, 2));
        results.forEach(line => console.log('PASS ' + line));
        await browser.close();
    }
})().catch(error => {
    console.error(error.message);
    process.exitCode = 1;
});
