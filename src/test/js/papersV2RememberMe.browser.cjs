const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {chromium} = require('playwright');

const base = process.env.APE_BROWSER_URL;
const out = process.env.APE_BROWSER_ARTIFACTS;
const password = process.env.APE_BROWSER_LOGIN;
const phase = process.argv.includes('--phase=after-restart') ? 'after-restart' : 'first';
assert.equal(base, 'http://127.0.0.1:18187');
assert.ok(out && password);

const writeJson = (name, value) => fs.writeFileSync(path.join(out, name), JSON.stringify(value, null, 2));
const login = async page => {
    await page.goto(base + '/login');
    const remember = page.locator('input[name="remember-me"]');
    assert.equal(await remember.count(), 1, 'Remember Me checkbox is absent');
    assert.equal(await remember.getAttribute('type'), 'checkbox');
    await page.locator('[name=username]').fill('paper-lab');
    await page.locator('[name=password]').fill(password);
    await remember.check();
    await Promise.all([page.waitForNavigation(), page.locator('button[type=submit]').click()]);
    assert.equal(new URL(page.url()).searchParams.has('error'), false);
};

const protectedGet = async page => page.evaluate(async url => {
    const response = await fetch(url, {credentials: 'same-origin', cache: 'no-store'});
    return {status: response.status, text: await response.text()};
}, base + '/api/papers-v2/21');

const run = async () => {
const browser = await chromium.launch({
    executablePath: process.env.APE_CHROMIUM_EXECUTABLE,
    headless: true,
    args: ['--no-proxy-server', '--disable-background-networking', '--disable-component-update']
});
console.log('Chromium ' + browser.version());

try {
    const context = await browser.newContext({viewport: {width: 1100, height: 900}, serviceWorkers: 'block'});
    await context.route('**/*', route =>
        new URL(route.request().url()).origin === base ? route.continue() : route.abort());
    const page = await context.newPage();
    page.setDefaultTimeout(10000);
    await login(page);

    let cookies = await context.cookies();
    const rememberCookie = cookies.find(cookie => cookie.name === 'remember-me');
    assert.ok(rememberCookie, 'Remember Me cookie was not issued');
    assert.ok(rememberCookie.expires > Date.now() / 1000, 'Remember Me cookie is not persistent');
    assert.equal(rememberCookie.path, '/');
    assert.equal(rememberCookie.secure, false);
    writeJson('remember-cookie-metadata.json', {
        name: rememberCookie.name,
        domain: rememberCookie.domain,
        path: rememberCookie.path,
        httpOnly: rememberCookie.httpOnly,
        secure: rememberCookie.secure,
        sameSite: rememberCookie.sameSite,
        persistent: rememberCookie.expires > Date.now() / 1000
    });
    if (phase === 'after-restart') {
        const token = process.env.APE_REMEMBER_COOKIE;
        assert.ok(token, 'Remember Me token was not supplied to the restart phase');
        await context.clearCookies();
        await context.addCookies([{
            name: 'remember-me',
            value: token,
            domain: '127.0.0.1',
            path: '/',
            httpOnly: rememberCookie.httpOnly,
            secure: false,
            sameSite: rememberCookie.sameSite
        }]);
        const restored = await protectedGet(page);
        assert.equal(restored.status, 200, 'Remember Me did not restore authorization after JAR restart');
        assert.match(restored.text, /"paper"/);
        await page.goto(base + '/papers');
        const requests = [];
        page.on('request', request => {
            if (request.method() === 'PUT' || request.method() === 'DELETE') requests.push(request);
        });
        assert.equal(await page.locator('[data-editor-recovery] button').count(), 0,
            'A new browser context incorrectly restored sessionStorage draft');
        assert.equal(requests.length, 0, 'A new browser context sent an automatic write');
        writeJson('remember-me-after-restart.json', {protectedGet: restored.status, automaticWrites: requests.length});
        console.log('PASS Remember Me restores authorization after application restart');
        await context.close();
        return;
    }

    await page.goto(base + '/papers');
    await page.locator('tr[data-paper-id="21"] [data-edit-paper]').click();
    await page.locator('#paperDelta').fill('+1');
    const editUrl = base + '/api/papers-v2/21';
    const requests = [];
    page.on('request', request => {
        if (request.url() === editUrl && request.method() === 'PUT') {
            requests.push({key: request.headers()['idempotency-key'], body: request.postData()});
        }
    });
    let committedBody;
    await page.route('**/api/papers-v2/21', async route => {
        const response = await route.fetch({maxRedirects: 0, maxRetries: 0});
        committedBody = await response.text();
        await route.abort('failed');
    }, {times: 1});
    const beforeLogs = await page.evaluate(async url => (await (await fetch(url)).json()).length, base + '/api/paperLogs');
    await page.locator('#paperEditor [type=submit]').click();
    await page.locator('[data-editor-retry]').waitFor({state: 'visible'});
    assert.equal(requests.length, 1);
    const original = requests[0];
    const sessionBefore = (await context.cookies()).find(cookie => cookie.name === 'JSESSIONID');
    assert.ok(sessionBefore, 'JSESSIONID was not issued');

    await context.clearCookies({name: 'JSESSIONID'});
    const restored = await protectedGet(page);
    assert.equal(restored.status, 200, 'Remember Me did not restore authorization after session expiry');
    assert.equal(requests.length, 1, 'Session restoration caused an automatic PUT');
    await page.reload();
    await page.locator('[data-recover-paper="21"]').click();
    assert.equal(await page.locator('[data-editor-retry]').isVisible(), true);
    await page.locator('[data-editor-retry]').click();
    await page.locator('#paperEditor').waitFor({state: 'hidden'});
    assert.equal(requests.length, 2);
    assert.deepEqual(requests[1], original, 'Manual retry changed UUID or original body');
    const afterPaper = JSON.parse(await protectedGet(page).then(result => result.text));
    const afterLogs = await page.evaluate(async url => (await (await fetch(url)).json()).length, base + '/api/paperLogs');
    assert.equal(afterPaper.paper.sheets, 20);
    assert.equal(afterLogs, beforeLogs + 1);
    writeJson('remember-me-first.json', {
        cookiePersistent: true,
        initialJsession: true,
        protectedGetAfterSessionExpiry: restored.status,
        automaticWritesBeforeRetry: 1,
        totalPutRequests: requests.length,
        sameUuidAndBodyOnManualRetry: true,
        responseAfterCommit: committedBody !== undefined,
        logsBefore: beforeLogs,
        logsAfter: afterLogs,
        sheetsAfter: afterPaper.paper.sheets
    });
    fs.writeFileSync(path.join(out, 'remember-cookie.token'), (await context.cookies())
        .find(cookie => cookie.name === 'remember-me').value);
    await context.close();
    console.log('PASS Remember Me restores auth after JSESSIONID expiry and preserves manual UUID retry');

    const restartedContext = await browser.newContext({viewport: {width: 1100, height: 900}, serviceWorkers: 'block'});
    await restartedContext.addCookies([rememberCookie]);
    const restartedPage = await restartedContext.newPage();
    await restartedPage.goto(base + '/papers');
    const contextRestored = await protectedGet(restartedPage);
    assert.equal(contextRestored.status, 200);
    await restartedPage.goto(base + '/papers');
    assert.equal(await restartedPage.locator('[data-editor-recovery] button').count(), 0,
        'sessionStorage draft was incorrectly claimed after browser context restart');
    writeJson('remember-me-context-restart.json', {
        protectedGet: contextRestored.status,
        pendingDraftRestored: false,
        automaticWrites: 0
    });
    await restartedContext.close();
    console.log('PASS New browser context restores Remember Me auth without claiming sessionStorage');
} finally {
    await browser.close();
}
};

run().catch(error => {
    console.error(error.message);
    process.exitCode = 1;
});
