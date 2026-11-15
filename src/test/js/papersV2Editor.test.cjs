const assert = require('node:assert/strict');
const {randomUUID} = require('node:crypto');
const {readFileSync} = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');
const loadRequestFeedback = require('./requestFeedbackHarness.cjs');

const script = readFileSync(path.join(__dirname, '../../main/resources/static/js/papers-v2/editor.js'), 'utf8');
const storageKey = 'ape.papers-v2.drafts:/api/papers-v2:7';
const settle = () => new Promise(resolve => setImmediate(resolve));

class Element extends EventTarget {
    children = [];
    dataset = {};
    isConnected = true;
    textContent = '';
    value = '';
    nodes = new Map();
    querySelector(key) {
        if (!this.nodes.has(key)) this.nodes.set(key, new Element());
        return this.nodes.get(key);
    }
    querySelectorAll() { return []; }
    replaceChildren() { this.children = []; }
    append(node) { this.children.push(node); }
    get childElementCount() { return this.children.length; }
    focus() {}
    closest() { return null; }
    setAttribute() {}
    toggleAttribute() {}
    showModal() { this.open = true; }
    close() { this.open = false; this.dispatchEvent(new Event('close')); }
}

function storage() {
    const data = new Map();
    return {
        blocked: false,
        readBlocked: false,
        getItem(key) {
            if (this.readBlocked) throw new Error('Storage unreadable');
            return data.get(key) ?? null;
        },
        setItem(key, value) {
            if (this.blocked) throw new Error('Storage disabled');
            data.set(key, value);
        }
    };
}

function snapshot(office = 2, sheets = 19) {
    return {version: '7', paper: {id: 21, name: 'Paper', cell: 'A-1', density: 300, width: 324,
        height: 487, sheets, officePaper: {id: office, office: String(office)}}};
}

function setup(store, current, replies = [], deadline) {
    const document = new Element();
    document.createElement = () => new Element();
    const dialog = document.querySelector('#paperEditor');
    dialog.dataset = {api: '/api/papers-v2', actor: '7'};
    const form = dialog.querySelector('form');
    form.elements = {namedItem: key => form.querySelector(key)};
    const save = dialog.querySelector('[type="submit"]');
    const retry = dialog.querySelector('[data-editor-retry]');
    const finish = dialog.querySelector('[data-editor-finish-recovery]');
    const review = dialog.querySelector('[data-editor-review-office]');
    const recovery = document.querySelector('#paperEditorRecovery');
    const delta = form.elements.namedItem('delta');
    const writes = [];
    const draft = () => JSON.parse(store.getItem(storageKey))?.['21'];
    const context = loadRequestFeedback({
        document, sessionStorage: store, crypto: {randomUUID}, CustomEvent,
        fetch: async (_, options) => {
            if (options.method === 'PUT') {
                writes.push({key: options.headers['Idempotency-Key'], body: options.body, atSend: draft()?.pending});
                const reply = replies.shift();
                if (typeof reply === 'function') return reply(options.signal);
                if (reply instanceof Error) throw reply;
                if (reply instanceof Response) return reply;
                return new Response(reply === 200 ? JSON.stringify(current) : null,
                    {status: reply, headers: {'Content-Type': 'application/json'}});
            }
            return new Response(JSON.stringify(current), {headers: {'Content-Type': 'application/json'}});
        }
    });
    if (deadline) context.AbortSignal = {timeout: () => deadline.signal};
    vm.runInContext(script, context);
    return {
        save, retry, review, finish, delta, writes, draft, message: dialog.querySelector('#paperEditorMessage'),
        async open() {
            if (recovery.children.length) recovery.children[0].dispatchEvent(new Event('click'));
            else {
                const button = new Element();
                button.closest = () => ({dataset: {paperId: '21'}});
                const event = new Event('click');
                Object.defineProperty(event, 'target', {value: {closest: () => button}});
                document.querySelector('#stock').dispatchEvent(event);
            }
            await settle();
        },
        change(value) {
            delta.value = value;
            delta.name = 'delta';
            const event = new Event('input');
            Object.defineProperty(event, 'target', {value: delta});
            form.dispatchEvent(event);
        },
        async submit() { form.dispatchEvent(new Event('submit', {cancelable: true})); await settle(); },
        async replay() { retry.dispatchEvent(new Event('click')); await settle(); },
        async finishLocally() { finish.dispatchEvent(new Event('click')); await settle(); }
    };
}

test('403 then lost retry preserves the original command across reload and office change', async () => {
    const store = storage();
    const first = setup(store, snapshot(), [403]);
    await first.open();
    first.change('+3');
    await first.submit();
    const refused = first.draft().pending;
    assert.equal(refused.status, 'unknown');
    assert.equal(first.writes[0].atSend.status, 'unknown');

    const loggedIn = setup(store, snapshot(), [new TypeError('response lost')]);
    await loggedIn.open();
    assert.equal(loggedIn.writes.length, 0);
    await loggedIn.replay();
    assert.deepEqual(loggedIn.draft().pending, {...refused, status: 'unknown'});
    assert.deepEqual(loggedIn.writes[0].atSend, loggedIn.draft().pending);

    const moved = setup(store, snapshot(1, 22), [403]);
    await moved.open();
    assert.equal(moved.review.hidden, true);
    assert.equal(moved.save.disabled, true);
    await moved.submit();
    assert.equal(moved.writes.length, 0);
    await moved.replay();
    assert.deepEqual(moved.draft().pending, refused);

    const resolved = setup(store, snapshot(1, 22), [200]);
    await resolved.open();
    assert.equal(resolved.review.hidden, true);
    await resolved.replay();
    assert.equal(resolved.writes[0].key, refused.key);
    assert.equal(resolved.writes[0].body, refused.body);
    assert.equal(resolved.draft(), undefined);
});

test('403 retains the pending command even after an office change', async () => {
    const store = storage();
    const page = setup(store, snapshot(), [403]);
    await page.open();
    page.change('+3');
    await page.submit();
    const original = page.draft().pending;
    const resumed = setup(store, snapshot(), [200]);
    await resumed.open();
    await resumed.replay();
    assert.equal(resumed.writes[0].key, original.key);
    assert.equal(resumed.writes[0].body, original.body);
    assert.equal(resumed.draft(), undefined);
    const first = setup(store, snapshot(), [403]);
    await first.open();
    first.change('+3');
    await first.submit();
    const pending = first.draft().pending;
    const moved = setup(store, snapshot(1), [problem(409, 'PAPER_OFFICE_CONFLICT', 'expectedOfficeId')]);
    await moved.open();
    assert.deepEqual(moved.draft().pending, pending);
    assert.equal(moved.review.hidden, true);
    await moved.submit();
    assert.equal(moved.writes.length, 0);
    await moved.replay();
    assert.equal(moved.writes[0].key, pending.key);
    assert.equal(moved.writes[0].body, pending.body);
    assert.equal(moved.draft().pending, undefined);
    assert.equal(moved.draft().rejection.code, 'PAPER_OFFICE_CONFLICT');
});

test('legacy refused flag and ambiguous HTML do not authorize dropping an unresolved command', async () => {
    const store = storage();
    const original = {key: randomUUID(), body: '{"expectedVersion":"7","delta":3,"expectedOfficeId":2}'};
    store.setItem(storageKey, JSON.stringify({21: {delta: '+3', deltaOfficeId: 2, changes: {},
        pending: {...original, refused: true}}}));
    const page = setup(store, snapshot(1, 22), [new Response('<html>Unavailable</html>', {
        headers: {'Content-Type': 'text/html'}
    })]);
    await page.open();
    assert.equal(page.review.hidden, true);
    await page.replay();
    assert.deepEqual(page.draft().pending, {...original, status: 'unknown'});
    assert.equal(page.save.disabled, true);
    assert.equal(page.writes.length, 1);
});

test('storage failure blocks both initial PUT and replay while preserving persisted UUID', async () => {
    const store = storage();
    const first = setup(store, snapshot(), [403]);
    await first.open();
    first.change('+3');
    store.blocked = true;
    await first.submit();
    assert.equal(first.writes.length, 0);
    assert.match(first.message.textContent, /Запрос не отправлен/);
    store.blocked = false;
    await first.submit();
    const refused = first.draft().pending;
    const restored = setup(store, snapshot());
    await restored.open();
    store.blocked = true;
    await restored.replay();
    assert.equal(restored.writes.length, 0);
    assert.deepEqual(restored.draft().pending, refused);
    assert.match(restored.message.textContent, /Запрос не отправлен/);
});

test('double submit and manual retries during a pending PUT send only the original command', async () => {
    const store = storage();
    let rejectInitial;
    let finishReplay;
    const page = setup(store, snapshot(), [
        () => new Promise((_, reject) => { rejectInitial = reject; }),
        () => new Promise(resolve => { finishReplay = resolve; })
    ]);
    await page.open();
    page.change('+3');
    await Promise.all([page.submit(), page.submit(), page.replay()]);
    assert.equal(page.writes.length, 1);
    const {key, body} = page.draft().pending;
    rejectInitial(new TypeError('network failure'));
    await settle();
    await page.submit();
    assert.equal(page.writes.length, 1);
    await Promise.all([page.replay(), page.replay(), page.submit()]);
    assert.equal(page.writes.length, 2);
    assert.equal(page.writes[1].key, key);
    assert.equal(page.writes[1].body, body);
    finishReplay(new Response(null, {status: 403}));
    await settle();
    await Promise.all([page.replay(), page.submit()]);
    assert.equal(page.writes.length, 2);
    assert.deepEqual(page.draft().pending, {key, body, status: 'unknown'});
});

for (const committed of [false, true]) {
    test('write failure in storage after PUT retains the persisted command (commit: ' + committed + ')', async () => {
        const store = storage();
        const response = snapshot(2, 22);
        const reply = () => {
            store.blocked = true;
            if (!committed) throw new TypeError('response lost');
            return new Response(JSON.stringify(response), {headers: {'Content-Type': 'application/json'}});
        };
        const page = setup(store, snapshot(), [reply]);
        await page.open();
        page.change('+3');
        await page.submit();
        const original = page.writes[0].atSend;
        assert.deepEqual(page.draft().pending, original);
        assert.equal(page.save.disabled, true);
        assert.match(page.message.textContent, committed ? /не смог очистить/ : /Результат сохранения неизвестен/);
        await page.submit();
        await page.replay();
        assert.equal(page.writes.length, 1);
        store.blocked = false;
        const restored = setup(store, response, [200]);
        await restored.open();
        assert.equal(restored.writes.length, 0);
        await restored.replay();
        assert.equal(restored.writes[0].key, original.key);
        assert.equal(restored.writes[0].body, original.body);
        assert.equal(restored.draft(), undefined);
    });
}

test('PUT cannot overwrite unseen pending commands after a startup storage read failure', async () => {
    const store = storage();
    const pending = {key: randomUUID(), body: '{"delta":3}', status: 'unknown'};
    store.setItem(storageKey, JSON.stringify({21: {pending, delta: '+3', changes: {}}}));
    store.readBlocked = true;
    const page = setup(store, snapshot());
    await page.open();
    store.readBlocked = false;
    page.change('+2');
    await page.submit();
    assert.equal(page.writes.length, 0);
    assert.deepEqual(page.draft().pending, pending);
    assert.match(page.message.textContent, /Запрос не отправлен/);
});

function problem(status, code, field = 'delta', overrides = {}) {
    return new Response(JSON.stringify({
        status, code, field, detail: 'Склад отклонил изменение', receiptFinalized: true,
        ...(status === 409 ? {currentVersion: '8'} : {}), ...overrides
    }), {
        status, headers: {'Content-Type': 'application/problem+json'}
    });
}

test('a second transactional NEGATIVE_STOCK resolves the original key after failed cleanup and reload', async () => {
    const store = storage();
    const page = setup(store, snapshot(), [() => {
        store.blocked = true;
        return problem(422, 'NEGATIVE_STOCK');
    }]);
    await page.open();
    page.change('-8');
    await page.submit();
    const {key, body} = page.draft().pending;
    assert.equal(page.finish.hidden, false);
    assert.equal(page.retry.hidden, true);
    assert.equal(page.save.disabled, true);
    await page.finishLocally();
    assert.equal(page.writes.length, 1);
    assert.equal(page.draft().pending.key, key);
    assert.match(page.message.textContent, /не смог очистить/);

    store.blocked = false;
    const recovered = setup(store, snapshot(2, 4), [problem(422, 'NEGATIVE_STOCK')]);
    await recovered.open();
    assert.equal(recovered.writes.length, 0);
    await recovered.replay();
    assert.equal(recovered.writes[0].atSend.status, 'unknown');
    assert.equal(recovered.writes[0].key, key);
    assert.equal(recovered.writes[0].body, body);
    assert.equal(recovered.draft().pending, undefined);
    assert.equal(recovered.draft().rejection.code, 'NEGATIVE_STOCK');
    assert.equal(recovered.draft().rejection.key, key);

    const reloaded = setup(store, snapshot(2, 4), [200]);
    await reloaded.open();
    assert.equal(reloaded.writes.length, 0);
    assert.equal(reloaded.delta.value, '-8');
    assert.equal(reloaded.retry.hidden, true);
    reloaded.change('-2');
    await reloaded.submit();
    assert.equal(reloaded.writes.length, 1);
    assert.notEqual(reloaded.writes[0].key, key);
    assert.equal(JSON.parse(reloaded.writes[0].body).delta, -2);
});

test('confirmed rejection can be finalized locally without another PUT', async () => {
    const store = storage();
    const page = setup(store, snapshot(), [() => {
        store.blocked = true;
        return problem(422, 'NEGATIVE_STOCK');
    }]);
    await page.open();
    page.change('-8');
    await page.submit();
    const original = page.draft().pending;
    await page.finishLocally();
    assert.deepEqual(page.draft().pending, original);
    assert.equal(page.save.disabled, true);
    store.blocked = false;
    await page.finishLocally();
    assert.equal(page.writes.length, 1);
    assert.equal(page.draft().pending, undefined);
    assert.equal(page.draft().rejection.key, original.key);
    assert.equal(page.delta.value, '-8');
    assert.equal(page.finish.hidden, true);
    page.change('-2');
    assert.equal(page.save.disabled, false);
});

for (const [label, reply] of [
    ['403', () => new Response(null, {status: 403})],
    ['401', () => new Response(null, {status: 401})],
    ['old 422 without a receipt marker', () => problem(422, 'NEGATIVE_STOCK', 'delta', {receiptFinalized: undefined})],
    ['422 with mismatched body status', () => problem(422, 'NEGATIVE_STOCK', 'delta', {status: 400})],
    ['409 with another command under the same key', () => problem(409, 'IDEMPOTENCY_KEY_REUSED', 'Idempotency-Key')],
    ['unknown 422', () => problem(422, 'OTHER_REJECTION')],
    ['unknown 400', () => problem(400, 'OTHER_REJECTION')],
    ['422 with unrecognized field', () => problem(422, 'NEGATIVE_STOCK', 'sheets')]
]) {
    test('unknown PUT followed by ' + label + ' preserves UUID across reload', async () => {
        const store = storage();
        const pending = {key: randomUUID(), body: '{"delta":3}', status: 'unknown'};
        store.setItem(storageKey, JSON.stringify({21: {pending, delta: '+3', deltaOfficeId: 2, changes: {}}}));
        const result = reply();
        const page = setup(store, snapshot(), [result]);
        await page.open();
        await page.replay();
        const restored = setup(store, snapshot(1), [200]);
        await restored.open();
        assert.equal(restored.writes.length, 0);
        assert.equal(restored.save.disabled, true);
        assert.equal(restored.finish.hidden, true);
        assert.equal(restored.retry.hidden, false);
        await restored.replay();
        assert.equal(restored.writes[0].key, pending.key);
        assert.equal(restored.writes[0].body, pending.body);
    });
}

test('a legacy cached rejection cannot release a pending command', async () => {
    const store = storage();
    const pending = {key: randomUUID(), body: '{"delta":3}', status: 'unknown'};
    store.setItem(storageKey, JSON.stringify({21: {delta: '+3', changes: {}, pending: {
        ...pending, outcome: {kind: 'rejected', code: 'NEGATIVE_STOCK', detail: 'Старый ответ'}
    }}}));
    const page = setup(store, snapshot(), [200]);
    await page.open();
    assert.equal(page.finish.hidden, true);
    assert.equal(page.save.disabled, true);
    assert.equal(page.writes.length, 0);
    await page.replay();
    assert.equal(page.writes[0].key, pending.key);
    assert.equal(page.writes[0].body, pending.body);
});

test('an aborted PUT deadline preserves the unknown outcome across reload', async () => {
    const store = storage();
    const pending = {key: randomUUID(), body: '{"delta":3}', status: 'unknown'};
    store.setItem(storageKey, JSON.stringify({21: {pending, delta: '+3', deltaOfficeId: 2, changes: {}}}));
    const deadline = new AbortController();
    const page = setup(store, snapshot(), [signal => new Promise((_, reject) => {
        signal.addEventListener('abort', () => reject(signal.reason), {once: true});
    })], deadline);
    await page.open();
    const replay = page.replay();
    deadline.abort(new DOMException('Timed out', 'TimeoutError'));
    await replay;
    assert.match(page.message.textContent, /не ответил вовремя/);
    const restored = setup(store, snapshot(1), [200]);
    await restored.open();
    assert.equal(restored.writes.length, 0);
    assert.equal(restored.save.disabled, true);
    assert.equal(restored.finish.hidden, true);
    await restored.replay();
    assert.equal(restored.writes[0].key, pending.key);
    assert.equal(restored.writes[0].body, pending.body);
});
