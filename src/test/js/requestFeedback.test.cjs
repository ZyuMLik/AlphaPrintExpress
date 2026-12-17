const assert = require('node:assert/strict');
const test = require('node:test');
const loadRequestFeedback = require('./requestFeedbackHarness.cjs');

class Element extends EventTarget {
    children = [];
    replaceChildren() { this.children = []; }
    append(...children) { this.children.push(...children); }
}

function setup(fetch, sharedStorage, sessionUrl) {
    let reloads = 0;
    const context = loadRequestFeedback({
        document: {createElement: () => new Element(),
            currentScript: {dataset: {loginUrl: '/ape/login', sessionUrl}}},
        location: {origin: 'http://localhost', reload: () => { reloads += 1; }},
        sessionStorage: sharedStorage,
        fetch
    });
    return {...context.window.apeRequest, reloads: () => reloads, storage: context.sessionStorage};
}

const json = data => new Response(JSON.stringify(data), {headers: {'Content-Type': 'application/json'}});

test('refreshes stale CSRF on demand and submits only when the caller explicitly retries', async () => {
    const sent = [];
    const stale = () => new Response(null, {status: 403, headers: {'X-APE-Request-Error': 'csrf'}});
    const options = {method: 'PUT', body: '{"delta":2}',
        headers: {'X-CSRF-TOKEN': 'fixture-old', 'Idempotency-Key': 'fixture-command'}};
    const scope = {actor: '7', authority: 'paperAdmin'};
    const calls = [
        stale(), json({accountId: '7', paperAdmin: true, csrfHeader: 'X-CSRF-TOKEN', csrfToken: 'fixture-fresh'}),
        json({saved: true})
    ];
    const client = setup(async (url, init) => {
        sent.push([String(url), init]);
        return calls.shift();
    }, undefined, '/ape/api/session-context');
    await assert.rejects(client.write('/ape/write', options, undefined, scope), {kind: 'refreshed-csrf'});
    assert.deepEqual(sent.map(([, init]) => init.method ?? 'GET'), ['PUT', 'GET']);
    assert.equal(sent[1][0], 'http://localhost/ape/api/session-context');
    assert.equal(sent[1][1].cache, 'no-store');
    await client.write('/ape/write', options, undefined, scope);
    assert.equal(sent[2][1].body, options.body);
    assert.equal(sent[2][1].headers['Idempotency-Key'], 'fixture-command');
    assert.equal(sent[2][1].headers['X-APE-Expected-Account'], '7');
    assert.equal(sent[2][1].headers['X-CSRF-TOKEN'], 'fixture-fresh');
});

test('separates lost login, account changes and lost permission after a CSRF rejection', async () => {
    for (const [accountId, kind] of [[null, 'unauthorized'], ['8', 'account-changed'], ['7', 'forbidden']]) {
        let calls = 0;
        const client = setup(async () => ++calls === 1
            ? new Response(null, {status: 403, headers: {'X-APE-Request-Error': 'csrf'}})
            : json({accountId, paperAdmin: false, csrfHeader: 'X-CSRF-TOKEN', csrfToken: 'fixture-fresh'}),
        undefined, '/ape/api/session-context');
        await assert.rejects(client.write('/ape/write', {method: 'PUT'}, undefined,
            {actor: '7', authority: 'paperAdmin'}), {kind});
        assert.equal(calls, 2);
    }
});

test('expired sessions and login redirects are distinct from ambiguous 403 and unexpected HTML', async () => {
    const redirected = (url) => Object.assign({url, redirected: true});
    for (const [response, kind] of [
        [new Response(null, {status: 401}), 'unauthorized'],
        [new Response(null, {status: 403}), 'forbidden'],
        [redirected('http://localhost/ape/login?expired'), 'unauthorized'],
        [redirected('http://localhost/ape/other'), 'redirect'],
        [{type: 'opaqueredirect', status: 0}, 'redirect'],
        [new Response('<html>proxy error</html>', {headers: {'Content-Type': 'text/html'}}), 'html']
    ]) {
        let calls = 0;
        const client = setup(async (_, options) => {
            assert.equal(options.redirect, 'manual');
            assert.equal(options.credentials, 'same-origin');
            calls++;
            return response;
        });
        await assert.rejects(client.request('/ape/api/papers-v2/21', {method: 'PUT'}), {kind});
        assert.equal(calls, 1);
    }
});

test('network and timeout failures never replay a write', async () => {
    let calls = 0;
    const offline = setup(async () => {
        calls++;
        throw new TypeError('offline');
    });
    await assert.rejects(offline.request('/write', {method: 'DELETE'}), {kind: 'network'});
    const deadline = setup((_, {signal}) => {
        calls++;
        return new Promise((resolve, reject) => {
            signal.addEventListener('abort', () => reject(signal.reason), {once: true});
        });
    });
    // Keep the test process alive while the unreferenced AbortSignal timer runs.
    const keeper = setTimeout(() => {}, 1000);
    try {
        await assert.rejects(deadline.request('/write', {method: 'POST'}, {timeout: 5}), {kind: 'timeout'});
    } finally {
        clearTimeout(keeper);
    }
    assert.equal(calls, 2);
});

test('after a stale CSRF refusal, login and reload preserve values without sending another write', async () => {
    const sent = [];
    const field = {value: 'Черновик'};
    const checkbox = {type: 'checkbox', checked: true};
    const client = setup(async (_, options) => {
        sent.push(options);
        return new Response(null, {status: 403});
    });
    let refusal;
    try {
        await client.request('/write', {method: 'POST', headers: {'X-CSRF-TOKEN': 'synthetic-old'}});
    } catch (error) {
        refusal = error;
    }
    assert.equal(refusal.kind, 'forbidden');
    assert.match(refusal.message, /недостаточно прав.*токен/);
    const actions = new Element();
    client.showActions(actions, refusal, () => client.preserveBeforeReload('draft',
        client.captureFields([field, checkbox]), new Element()));
    assert.equal(actions.children[0].href, '/ape/login');
    assert.equal(actions.children[0].target, '_blank');
    assert.equal(actions.children[0].rel, 'noopener');
    assert.equal(client.reloads(), 0);
    actions.children[2].dispatchEvent(new Event('click'));
    assert.equal(client.reloads(), 1);
    assert.equal(sent.length, 1);

    const restored = setup(async (_, options) => {
        sent.push(options);
        return json({ok: true});
    }, client.storage);
    field.value = '';
    checkbox.checked = false;
    restored.restoreFields([field, checkbox], restored.takeDraft('draft'));
    assert.equal(field.value, 'Черновик');
    assert.equal(checkbox.checked, true);
    assert.equal(sent.length, 1);
    assert.equal(restored.takeDraft('draft'), null);
    await restored.request('/write', {method: 'POST', headers: {'X-CSRF-TOKEN': 'synthetic-new'}});
    assert.equal(sent.length, 2);
    assert.equal(sent[1].headers['X-CSRF-TOKEN'], 'synthetic-new');
});

test('failure to persist a draft prevents a recovery button from reloading the page', () => {
    const client = setup(async () => assert.fail('Unexpected request'), {
        setItem() { throw new Error('Storage disabled'); }
    });
    const message = new Element();
    const actions = new Element();
    client.showActions(actions, {kind: 'forbidden'},
        () => client.preserveBeforeReload('draft', ['value'], message));
    actions.children[2].dispatchEvent(new Event('click'));
    assert.equal(client.reloads(), 0);
    assert.match(message.textContent, /Черновик нельзя сохранить/);
});

test('optional body inspection preserves empty HTTP errors and checks JSON after media type', async () => {
    const queue = [
        new Response('', {status: 409, headers: {'Content-Type': 'application/problem+json'}}),
        new Response('', {headers: {'Content-Type': 'application/json'}}),
        new Response('<html>', {headers: {'Content-Type': 'text/html'}}),
        new Response('invalid', {headers: {'Content-Type': 'application/json'}})
    ];
    const client = setup(async () => queue.shift());
    const options = {inspectBody: true};
    await assert.rejects(client.request('/ape/write', {}, options), {kind: 'http', status: 409});
    assert.equal((await client.request('/ape/write', {}, options)).data, undefined);
    await assert.rejects(client.request('/ape/write', {}, options), {kind: 'html', status: 200});
    await assert.rejects(client.request('/ape/write', {}, options), {kind: 'invalid', status: 200});
});

test('Prices rejects a refreshed CSRF context from a replacement with the same numeric id', async () => {
    const rejected = new Response(null, {status: 403, headers: {'X-APE-Request-Error': 'csrf'}});
    const responses = [
        rejected, json({accountId: '7', accountInstanceUuid: 'replacement', paperAdmin: true,
            csrfHeader: 'X-CSRF-TOKEN', csrfToken: 'replacement-token'})
    ];
    const sent = [];
    const client = setup(async (_url, init) => { sent.push(init); return responses.shift(); },
        undefined, '/ape/api/session-context');
    await assert.rejects(client.write('/ape/agency', {method: 'PUT'}, {jsonProblems: true},
        {actor: '7', actorInstance: 'original', authority: 'paperAdmin'}), {kind: 'account-changed'});
    assert.deepEqual(sent.map(options => options.method ?? 'GET'), ['PUT', 'GET']);
});

test('Prices skips cached CSRF for another instance and opts into JSON Problem Details', async () => {
    const sent = [];
    const rejected = new Response(null, {status: 403, headers: {'X-APE-Request-Error': 'csrf'}});
    const problem = () => new Response('{"code":"OPERATION_CLOSED"}',
        {status: 409, headers: {'Content-Type': 'application/json'}});
    const responses = [
        rejected, json({accountId: '7', accountInstanceUuid: 'first', paperAdmin: true,
            csrfHeader: 'X-CSRF-TOKEN', csrfToken: 'fixture-first'}),
        problem(), problem()
    ];
    const client = setup(async (_url, init) => { sent.push(init); return responses.shift(); },
        undefined, '/ape/api/session-context');
    await assert.rejects(client.write('/ape/agency', {method: 'PUT'}, undefined,
        {actor: '7', actorInstance: 'first', authority: 'paperAdmin'}), {kind: 'refreshed-csrf'});
    const options = {method: 'POST', headers: {'X-CSRF-TOKEN': 'fixture-second'}};
    await assert.rejects(client.write('/ape/agency', options, {jsonProblems: true},
        {actor: '7', actorInstance: 'second', authority: 'paperAdmin'}),
        {kind: 'http', status: 409, problem: {code: 'OPERATION_CLOSED'}});
    assert.equal(sent[2].headers['X-CSRF-TOKEN'], 'fixture-second');
    assert.equal(sent[2].headers['X-APE-Expected-Account-Instance'], 'second');
    await assert.rejects(client.write('/ape/papers', options, undefined, {actor: '7'}),
        {kind: 'http', status: 409, problem: undefined});
});

test('draft inspection distinguishes an absent key, corruption and denied reads', () => {
    const client = setup(() => assert.fail('Unexpected request'));
    assert.equal(client.inspectDraft('draft').draft, null);
    client.storage.setItem('draft', 'null');
    assert.equal(client.inspectDraft('draft').corrupt, true);
    client.storage.setItem('draft', '{"value":1}');
    assert.equal(client.inspectDraft('draft').draft.value, 1);
    const denied = setup(() => assert.fail('Unexpected request'), {
        getItem() { throw new Error('Storage read denied'); }
    });
    assert.equal(denied.inspectDraft('draft').unavailable, true);
});
