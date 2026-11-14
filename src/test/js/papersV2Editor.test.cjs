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
        getItem: key => data.get(key) ?? null,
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

function setup(store, current, replies = []) {
    const document = new Element();
    document.createElement = () => new Element();
    const dialog = document.querySelector('#paperEditor');
    dialog.dataset = {api: '/api/papers-v2', actor: '7'};
    const form = dialog.querySelector('form');
    form.elements = {namedItem: key => form.querySelector(key)};
    const save = dialog.querySelector('[type="submit"]');
    const retry = dialog.querySelector('[data-editor-retry]');
    const review = dialog.querySelector('[data-editor-review-office]');
    const recovery = document.querySelector('#paperEditorRecovery');
    const delta = form.elements.namedItem('delta');
    const writes = [];
    const draft = () => JSON.parse(store.getItem(storageKey))?.['21'];
    vm.runInContext(script, loadRequestFeedback({
        document, sessionStorage: store, crypto: {randomUUID}, CustomEvent,
        fetch: async (_, options) => {
            if (options.method === 'PUT') {
                writes.push({key: options.headers['Idempotency-Key'], body: options.body, atSend: draft()?.pending});
                const reply = replies.shift();
                if (reply instanceof Error) throw reply;
                if (reply instanceof Response) return reply;
                return new Response(reply === 200 ? JSON.stringify(current) : null,
                    {status: reply, headers: {'Content-Type': 'application/json'}});
            }
            return new Response(JSON.stringify(current), {headers: {'Content-Type': 'application/json'}});
        }
    }));
    return {
        save, retry, review, writes, draft, message: dialog.querySelector('#paperEditorMessage'),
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
        async replay() { retry.dispatchEvent(new Event('click')); await settle(); }
    };
}

test('403 then lost retry preserves the original command across reload and office change', async () => {
    const store = storage();
    const first = setup(store, snapshot(), [403]);
    await first.open();
    first.change('+3');
    await first.submit();
    const refused = first.draft().pending;
    assert.equal(refused.status, 'refused');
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
    assert.equal(moved.draft().pending.status, 'refused');
    assert.equal(moved.draft().pending.priorUnknown, true);

    const resolved = setup(store, snapshot(1, 22), [200]);
    await resolved.open();
    assert.equal(resolved.review.hidden, true);
    await resolved.replay();
    assert.equal(resolved.writes[0].key, refused.key);
    assert.equal(resolved.writes[0].body, refused.body);
    assert.equal(resolved.draft(), undefined);
});

test('a known refusal alone permits office review; same-office replay can succeed', async () => {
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
    const moved = setup(store, snapshot(1));
    await moved.open();
    assert.equal(moved.draft().pending, undefined);
    assert.equal(moved.review.hidden, false);
    await moved.submit();
    assert.equal(moved.writes.length, 0);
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
    assert.deepEqual(page.draft().pending, {...original, status: 'unknown', priorUnknown: true});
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
