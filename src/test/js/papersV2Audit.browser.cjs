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

async function blockStorageWrites(page, prefix) {
    await page.evaluate(prefix => {
        const setItem = Storage.prototype.setItem;
        Storage.prototype.setItem = function (key, value) {
            if (key.startsWith(prefix)) throw new DOMException('Storage unavailable', 'QuotaExceededError');
            return setItem.call(this, key, value);
        };
    }, prefix);
}

async function duplicateSubmission(page, dialog, retrySelector) {
    await page.locator(dialog).evaluate((element, retrySelector) => {
        element.querySelector('form').dispatchEvent(new Event('submit', {cancelable: true}));
        element.querySelector(retrySelector).click();
    }, retrySelector);
}

function doubleClickSubmit(button) {
    return button.evaluate(element => {
        element.click();
        element.click();
    });
}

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
    const officeRetry = page.locator('[data-editor-retry]');
    await expect(officeRetry).toBeEnabled();
    await expect(submit).toBeDisabled();
    await expect(review).toBeHidden();
    assert.equal(puts.length, 2);
    const officeConflict = await response(page, 'PUT', edit, () => officeRetry.click(), 409);
    const officeProblem = await officeConflict.json();
    assert.equal(officeProblem.code, 'PAPER_OFFICE_CONFLICT');
    assert.equal(officeProblem.receiptFinalized, true);
    await page.locator('[data-editor-refresh]').click();
    await assertBlocked(3);
    await expect(officeRetry).toBeHidden();
    assert.equal((await readPaper(concurrent)).paper.sheets, 24);
    await review.click();
    await response(page, 'PUT', edit, () => submit.click(), 200);
    assert.deepEqual(puts[2], puts[1]);
    assert.equal(puts[3].expectedOfficeId, 2);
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
        await duplicateSubmission(page, deletion, '[data-delete-retry]');
        committed = (await route.fetch({maxRedirects: 0, maxRetries: 0})).status();
        await blockStorageWrites(page, 'ape.papers-v2.delete:');
        await route.abort('failed');
    }, {times: 1});
    await doubleClickSubmit(page.locator(deletion + ' button[type=submit]'));
    await expect(page.locator(deletion + ' [data-operation-message]')).toContainText('сохранена');
    assert.equal(committed, 204);
    assert.equal(requests.length, 1);
    await duplicateSubmission(page, deletion, '[data-delete-retry]');
    await expect(page.locator(deletion + ' [data-operation-message]')).toContainText('Запрос не отправлен');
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
    await expect(page.locator(deletion + ' button[type=submit]')).toBeDisabled();
    await recoverLogin(page, deletion + ' [data-request-actions] a', deletion + ' [data-request-actions] button', 'paper-lab-both');
    await expect(page.locator('#paperDeleteRecovery button')).toHaveCount(0);
    assert.equal(requests.length, 2);
    await login(page, 'paper-lab-super');
    await page.goto(base + '/papersKrilova');
    await page.locator('#paperDeleteRecovery button').click();
    assert.equal(requests.length, 2);
    assert.equal(previews, 2);
    await page.screenshot({path: path.join(out, 'delete-recovery.png')});
    await page.route('**' + remove, async route => {
        await duplicateSubmission(page, deletion, '[data-delete-retry]');
        const saved = await route.fetch({maxRedirects: 0, maxRetries: 0});
        await blockStorageWrites(page, 'ape.papers-v2.delete:');
        await route.fulfill({response: saved});
    }, {times: 1});
    await response(page, 'DELETE', remove, () => page.locator('[data-delete-retry]').click(), 204);
    await expect(page.locator(deletion + ' [data-operation-message]')).toContainText('не смог очистить');
    assert.equal(requests.length, 3);
    await page.reload();
    await page.locator('#paperDeleteRecovery button').click();
    assert.equal(requests.length, 3);
    await response(page, 'DELETE', remove, () => page.locator('[data-delete-retry]').click(), 204);
    await expect(page.locator(deletion)).toBeHidden();
    await expect(page.locator('#paperDeleteRecovery button')).toHaveCount(0);
    assert.ok(requests[0].key);
    assert.deepEqual(requests, Array(4).fill(requests[0]));
    assert.deepEqual(await journal(), afterDelete);
    results.push('DELETE: duplicate submits, storage failure after dispatch, failed cleanup and 403 preserve one original command and one journal entry');

    await page.locator('tr[data-paper-id="12"] [data-paper-menu-toggle]').click();
    await page.locator('tr[data-paper-id="12"] [data-paper-delete]').click();
    const deleteSubmit = page.locator(deletion + ' button[type=submit]');
    await expect(deleteSubmit).toBeEnabled();
    let blockedDeletes = 0;
    page.on('request', request => {
        if (request.method() === 'DELETE' && new URL(request.url()).pathname === '/api/papers-v2/12') blockedDeletes++;
    });
    await blockStorageWrites(page, 'ape.papers-v2.delete:');
    await deleteSubmit.click();
    await expect(page.locator(deletion + ' [data-operation-message]')).toContainText('Запрос не отправлен');
    await expect(page.locator('[data-delete-retry]')).toBeHidden();
    await deleteSubmit.click();
    await expect(page.locator(deletion + ' [data-operation-message]')).toContainText('Запрос не отправлен');
    assert.equal(blockedDeletes, 0);
    assert.deepEqual(await journal(), afterDelete);
    results.push('Two DELETE submissions are blocked when the recovery command cannot be persisted');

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
    await response(page, 'PUT', edit, () => doubleClickSubmit(submit), 403);
    await waitForStoredStatus('unknown');
    const original = records[0];
    await recoverLogin(page, '[data-editor-login]', '[data-editor-reload]', 'paper-lab');
    await page.locator('[data-recover-paper="21"]').click();
    const retry = page.locator('[data-editor-retry]');
    await expect(retry).toBeEnabled();
    assert.equal(records.length, 1);

    let savedStatus;
    let savedBody;
    await page.route('**' + edit, async route => {
        await duplicateSubmission(page, editor, '[data-editor-retry]');
        const saved = await route.fetch({maxRedirects: 0, maxRetries: 0});
        savedStatus = saved.status();
        savedBody = await saved.text();
        await blockStorageWrites(page, 'ape.papers-v2.drafts:');
        await route.abort('failed');
    }, {times: 1});
    await retry.click();
    await expect(page.locator('#paperEditorMessage')).toContainText('Результат сохранения неизвестен');
    assert.equal(savedStatus, 200);
    assert.deepEqual(records, [original, original]);
    await waitForStoredStatus('unknown');
    await duplicateSubmission(page, editor, '[data-editor-retry]');
    await expect(page.locator('#paperEditorMessage')).toContainText('Запрос не отправлен');
    assert.equal(records.length, 2);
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
    await page.route('**' + edit, async route => {
        await duplicateSubmission(page, editor, '[data-editor-retry]');
        const saved = await route.fetch({maxRedirects: 0, maxRetries: 0});
        await blockStorageWrites(page, 'ape.papers-v2.drafts:');
        await route.fulfill({response: saved});
    }, {times: 1});
    const unclean = await response(page, 'PUT', edit, () => retry.click(), 200);
    assert.equal(await unclean.text(), savedBody);
    await expect(page.locator('#paperEditorMessage')).toContainText('не смог очистить');
    assert.equal(records.length, 3);
    await page.reload();
    await page.locator('[data-recover-paper="21"]').click();
    await expect(retry).toBeEnabled();
    assert.equal(records.length, 3);
    const replay = await response(page, 'PUT', edit, () => retry.click(), 200);
    assert.equal(await replay.text(), savedBody);
    await expect(page.locator(editor)).toBeHidden();
    assert.equal(await storedCommand(), undefined);
    assert.deepEqual(records, Array(4).fill(original));
    const final = await readPaper(page);
    assert.equal(final.paper.sheets, initial.paper.sheets + 4);
    assert.equal(final.paper.officePaper.id, 1);
    assert.equal(BigInt(final.version), BigInt(initial.version) + 2n);
    assert.equal((await journal()).length, journalAfterStock.length + 1);
    fs.writeFileSync(path.join(out, 'put-replay-key.txt'), original.key);
    results.push('PUT: 403, lost committed reply, office change and failed cleanup preserve one UUID and return identical response bytes');

    const journalBeforeRejection = await journal();
    const attemptsBeforeRejection = records.length;
    await openEditor(page);
    await page.locator('#paperDelta').fill('-25');
    const finish = page.locator('[data-editor-finish-recovery]');
    await concurrent.goto(base + '/papers');
    await updatePaper(concurrent, {expectedVersion: final.version, delta: -10, expectedOfficeId: 1});
    const reduced = await readPaper(page);
    assert.equal(reduced.paper.sheets, 21);

    await page.route('**' + edit, async route => {
        const rejected = await route.fetch({maxRedirects: 0, maxRetries: 0});
        await blockStorageWrites(page, 'ape.papers-v2.drafts:');
        await route.fulfill({response: rejected});
    }, {times: 1});
    const refused = await response(page, 'PUT', edit, () => submit.click(), 422);
    const refusalBody = await refused.body();
    assert.equal(refused.headers()['content-type'], 'application/problem+json');
    assert.equal((await refused.json()).code, 'NEGATIVE_STOCK');
    assert.equal((await refused.json()).receiptFinalized, true);
    await expect(finish).toBeVisible();
    await expect(retry).toBeHidden();
    await finish.click();
    await expect(page.locator('#paperEditorMessage')).toContainText('не смог очистить');
    await expect(submit).toBeDisabled();
    assert.equal(records.length, attemptsBeforeRejection + 1);
    const originalRefusal = records.at(-1);
    assert.equal((await storedCommand()).key, originalRefusal.key);

    await page.reload();
    await page.locator('[data-recover-paper="21"]').click();
    await expect(retry).toBeEnabled();
    assert.equal(records.length, attemptsBeforeRejection + 1);
    const refusedAgain = await response(page, 'PUT', edit, () => retry.click(), 422);
    assert.equal(refusedAgain.headers()['content-type'], refused.headers()['content-type']);
    assert.deepEqual(await refusedAgain.body(), refusalBody);
    await expect(retry).toBeHidden();
    assert.deepEqual(records.at(-1), originalRefusal);
    assert.equal(await storedCommand(), undefined);
    assert.deepEqual(await readPaper(page), reduced);
    assert.equal((await journal()).length, journalBeforeRejection.length + 1);

    await page.reload();
    await page.locator('[data-recover-paper="21"]').click();
    await expect(page.locator('#paperDelta')).toHaveValue('-25');
    await expect(page.locator('#paperEditorMessage')).toContainText('Недостаточно листов');
    assert.equal(records.length, attemptsBeforeRejection + 2);
    await page.locator('#paperDelta').fill('-2');
    await response(page, 'PUT', edit, () => submit.click(), 200);
    await expect(page.locator(editor)).toBeHidden();
    assert.equal(records.length, attemptsBeforeRejection + 3);
    const corrected = records.at(-1);
    assert.notEqual(corrected.key, originalRefusal.key);
    assert.equal(JSON.parse(corrected.body).delta, -2);
    const correctedSnapshot = await readPaper(page);
    assert.equal(correctedSnapshot.paper.sheets, 19);
    assert.equal(BigInt(correctedSnapshot.version), BigInt(reduced.version) + 1n);
    assert.equal((await journal()).length, journalBeforeRejection.length + 2);
    fs.writeFileSync(path.join(out, 'negative-stock-keys.json'), JSON.stringify({
        rejected: originalRefusal.key, corrected: corrected.key
    }));
    fs.writeFileSync(path.join(out, 'restart-replay.json'), JSON.stringify({
        snapshot: correctedSnapshot, journalCount: (await journal()).length,
        commands: [
            {...original, status: 200, type: replay.headers()['content-type'],
                bytes: (await replay.body()).toString('base64')},
            {...originalRefusal, status: 422, type: refused.headers()['content-type'],
                bytes: refusalBody.toString('base64')}
        ]
    }));
    results.push('Real NEGATIVE_STOCK, failed local cleanup, identical 422 replay and reload allow a corrected delta with a new UUID');
    await context.close();
}

async function replayAfterRestart(browser) {
    const {commands, snapshot, journalCount} = JSON.parse(fs.readFileSync(path.join(out, 'restart-replay.json'), 'utf8'));
    const context = await browser.newContext({serviceWorkers: 'block'});
    try {
        await context.route('**/*', route => new URL(route.request().url()).origin === base ? route.continue() : route.abort());
        const page = await context.newPage();
        await login(page, 'paper-lab');
        await page.goto(base + '/papers');
        const csrf = await page.locator('meta[name=pv2-csrf]').first().getAttribute('content');
        const csrfHeader = await page.locator('meta[name=pv2-csrf-header]').first().getAttribute('content');
        for (const command of commands) {
            const result = await page.request.put(base + edit, {
                maxRedirects: 0,
                headers: {[csrfHeader]: csrf, 'Idempotency-Key': command.key, 'Content-Type': 'application/json'},
                data: command.body
            });
            assert.equal(result.status(), command.status);
            assert.equal(result.headers()['content-type'], command.type);
            assert.equal((await result.body()).toString('base64'), command.bytes);
        }
        assert.deepEqual(await readPaper(page), snapshot);
        const journal = await page.request.get(base + '/api/paperLogs');
        assert.equal(journal.status(), 200);
        assert.equal((await journal.json()).length, journalCount);
        results.push('Full JAR restart: original HTTP 200 and 422 receipts replay byte-for-byte without stock or journal changes');
    } finally {
        await context.close();
    }
}

(async () => {
    const browser = await chromium.launch({executablePath: process.env.APE_CHROMIUM_EXECUTABLE, headless: true,
        args: ['--no-proxy-server', '--disable-background-networking', '--disable-component-update']});
    console.log('Chromium ' + browser.version());
    try {
        if (process.argv.includes('--after-restart')) await replayAfterRestart(browser);
        else await run(browser);
    } finally {
        const report = process.argv.includes('--after-restart') ? 'restart-results.json' : 'browser-results.json';
        fs.writeFileSync(path.join(out, report), JSON.stringify(results, null, 2));
        results.forEach(line => console.log('PASS ' + line));
        await browser.close();
    }
})().catch(error => {
    console.error(error.message);
    process.exitCode = 1;
});
