import assert from 'node:assert/strict';
import test from 'node:test';
import {webcrypto} from 'node:crypto';
globalThis.crypto ??= webcrypto;
import {mount, parsePrice, readRow} from '../../main/resources/static/js/prices-agency-editor.mjs';

const tiers = [1, 10, 25, 50, 100, 250, 500];
const prices = start => Object.fromEntries(tiers.map((tier, i) => ['from' + tier, start + i]));
const account = '00000000-0000-4000-8000-000000000007';
const otherAccount = '00000000-0000-4000-8000-000000000008';
const filmId = '00000000-0000-4000-8000-000000000011';
const row = (start, id = 11) => ({id, tariffInstanceUuid: filmId, microns: 32, name: 'Плёнка', prices: prices(start)});
const codes = {APPLIED: null, CLOSED: 'OPERATION_CLOSED', CONFLICT: 'AGENCY_LAMINATION_CONFLICT', FAILED: 'AGENCY_LAMINATION_INSTANCE_GONE'};

function answer(options, state, current, previous = 21) {
    const operation = {id: options.headers['Idempotency-Key'], tariffId: 11,
        accountInstanceUuid: account, tariffInstanceUuid: filmId, state, code: codes[state],
        pricesAtCompletion: state === 'APPLIED' ? JSON.parse(options.body).updated :
            state === 'CONFLICT' ? prices(previous) : null,
        completedAt: '2026-12-16T08:00:00Z'};
    const reply = {operation, current};
    if (options.method === 'POST' || state === 'APPLIED') return {status: 200, data: reply};
    throw {status: state === 'FAILED' ? 404 : 409, problem: {...reply, code: codes[state]}};
}


class Element {
    constructor() {
        this.dataset = {};
        this.attributes = new Map();
        this.listeners = new Map();
        this.classList = new Set();
        this.classList.remove = this.classList.delete;
        this.textContent = '';
        this.children = [];
    }
    append(...children) { this.children.push(...children); }
    replaceChildren(...children) { this.children = children; }
    addEventListener(name, callback) { this.listeners.set(name, callback); }
    setAttribute(name, value) { this.attributes.set(name, value); }
    removeAttribute(name) { this.attributes.delete(name); }
    focus() { document.activeElement = this; }
    after(node) { this.next = node; }
    remove() { this.removed = true; }
    click() { if (!this.disabled) return this.listeners.get('click')?.(); }
}

function setup(respond, {drafts = new Map(), actor = '7', actorInstance = account, server = prices(-1),
    empty = false, storageAvailable = true, corruptRead = false, failClear = false, failedReads = 0} = {}) {
    globalThis.document = {
        createElement: () => new Element(),
        createElementNS: (namespace, tagName) => Object.assign(new Element(), {namespace, tagName}),
        querySelector: name => ({content: name.includes('header') ? 'X-CSRF-TOKEN' : 'fixture-token'})
    };
    const pencils = empty ? [] : [new Element(), new Element()];
    const cells = tiers.map(tier => Object.assign(new Element(), {textContent: String(server['from' + tier])}));
    const film = Object.assign(new Element(), {cells: [{textContent: 'Плёнка'}, {textContent: '32'}],
        querySelector: selector =>
        cells[tiers.indexOf(Number(selector.match(/from(\d+)/)[1]))]});
    pencils.forEach((pencil, i) => {
        pencil.dataset.agencyEdit = String(11 + i);
        pencil.dataset.agencyTariffInstance = filmId;
        pencil.closest = () => film;
    });
    const panel = new Element();
    const card = Object.assign(new Element(), {querySelectorAll: () => pencils});
    const nodes = Object.fromEntries(['message', 'resolution', 'current', 'recovery',
        'reload', 'accept', 'rebase', 'icon', 'context', 'storage', 'discard', 'detached'].map(name => [name, new Element()]));
    card.querySelector = () => nodes.context;
    panel.querySelector = selector => nodes[selector.slice(13, -1)];
    panel.closest = () => card;
    panel.dataset = {actor, actorInstance, agencyApi: '/api/prices/lamination/agency'};
    const calls = [];
    const storage = {};
    mount(panel, {
        async write(...args) { calls.push(args); return respond(...args); },
        needsRecovery: error => ['account-changed', 'unauthorized', 'redirect'].includes(error.kind),
        showActions: (_, error) => { storage.recovery = error.kind; },
        saveDraft(key, draft) {
            if (!storageAvailable) return false;
            drafts.set(key, JSON.stringify(draft));
            return true;
        },
        inspectDraft: key => storageAvailable && failedReads-- <= 0 ?
            {draft: corruptRead ? null : JSON.parse(drafts.get(key) ?? 'null')} : {unavailable: true},
        clearDraft: key => !failClear && drafts.delete(key)
    });
    const pencil = pencils[0];
    const inputs = () => cells.map(c => c.children[0]);
    const edit = () => pencil.click();
    const fill = (start = 21) => inputs().forEach((input, i) => {
        input.value = String(start + i);
        input.listeners.get('input')();
    });
    const save = () => pencil.next.children[0].click();
    const cancel = () => pencil.next.children[1].click();
    const key = name => card.listeners.get('keydown')({
        key: name, target: document.activeElement, preventDefault() {}, stopPropagation() {}
    });
    const decode = () => JSON.parse(calls.at(-1)[1].body);
    const readDraft = () => JSON.parse(drafts.get('ape.prices.agency.' + actorInstance) ?? 'null');
    const displayed = () => cells.map(c => Number(c.textContent));
    return {pencils, cells, nodes, card, calls, storage, pencil, inputs, edit, fill, save, cancel, key,
        decode, readDraft, displayed, denyReads: count => { failedReads = count; }};
}

test('strict price parsing and response identity', () => {
    for (const bad of ['', '0', '-1', '+1', '1.0', '1e2', '1a', ' 5', '١', '2147483648']) {
        assert.equal(parsePrice(bad), null);
    }
    assert.equal(parsePrice('1'), 1);
    assert.equal(parsePrice('2147483647'), 2147483647);
    assert.equal(readRow(row(20, 12), '11'), null);
    assert.equal(readRow(row(0), '11'), null);
    assert.deepEqual(readRow(row(0), '11', -2147483648), prices(0));
});

test('named icon buttons are ordered save then cancel and cancel restores focus', () => {
    const t = setup(() => assert.fail('Unexpected write'));
    t.edit();
    const [save, cancel] = t.pencil.next.children;
    for (const [button, label] of [[save, 'Сохранить'], [cancel, 'Отменить']]) {
        assert.equal(button.type, 'button');
        assert.equal(button.title, label);
        assert.equal(button.attributes.get('aria-label'), label);
        const [icon] = button.children;
        assert.equal(icon.namespace, 'http://www.w3.org/2000/svg');
        assert.equal(icon.tagName, 'svg');
        assert.equal(icon.attributes.get('aria-hidden'), 'true');
    }
    t.fill();
    cancel.click();
    assert.deepEqual(t.cells.map(c => Number(c.textContent)), Object.values(prices(-1)));
    assert.equal(document.activeElement, t.pencil);
    assert.equal(t.calls.length, 0);
    assert.equal(t.readDraft(), null);
});

test('one active row, keyboard cancel, validation of every field and focus', async () => {
    const t = setup(() => assert.fail('Unexpected write'));
    t.edit();
    assert.equal(document.activeElement, t.inputs()[0]);
    assert.equal(t.nodes.context.textContent, 'Редактируется: Плёнка, 32 мкн');
    assert.equal(t.pencils[1].disabled, true);
    for (let index = 0; index < tiers.length; index++) {
        t.fill();
        t.inputs()[index].value = '0';
        await t.save();
        assert.equal(t.inputs()[index].attributes.get('aria-invalid'), 'true');
        assert.equal(document.activeElement, t.inputs()[index]);
        assert.equal(t.nodes.message.dataset.tone, 'error');
        assert.equal(t.nodes.icon.hidden, false);
    }
    t.card.listeners.get('keydown')({key: 'Escape', preventDefault() {}, stopPropagation() {}});
    assert.equal(document.activeElement, t.pencil);
    assert.deepEqual(t.cells.map(c => Number(c.textContent)), Object.values(prices(-1)));
    assert.equal(t.calls.length, 0);
});

test('single explicit PUT persists a checked operation, uses current prices, and returns focus', async () => {
    let finish;
    const t = setup((_url, options) => {
        assert.equal(t.readDraft().operation.id, options.headers['Idempotency-Key']);
        return new Promise(resolve => { finish = () => resolve(answer(options, 'APPLIED', row(32))); });
    });
    t.edit();
    t.fill();
    t.key('Enter');
    assert.equal(t.calls.length, 0);
    const saving = t.save();
    await t.save();
    t.key('Escape');
    assert.equal(t.calls.length, 1);
    assert.deepEqual(t.decode(), {original: prices(-1), updated: prices(21)});
    assert.equal(t.pencil.next.children[1].disabled, true);
    finish();
    await saving;
    assert.deepEqual(t.displayed(), Object.values(prices(32)));
    assert.equal(document.activeElement, t.pencil);
    assert.equal(t.readDraft(), null);
});

for (const state of Object.keys(codes)) {
    for (const empty of [false, true]) {
        test(`reconciliation ${state}, absent row=${empty}`, async () => {
            const drafts = new Map();
            const t = setup(() => { throw {kind: 'network'}; }, {drafts});
            t.edit();
            t.fill();
            await t.save();
            t.cancel();
            t.key('Escape');
            assert.equal(t.readDraft().operation.id, t.calls[0][1].headers['Idempotency-Key']);
            const after = setup((url, options) => {
                assert.match(url, /operations\/reconcile$/);
                assert.equal(options.method, 'POST');
                assert.deepEqual(JSON.parse(options.body), t.decode());
                return answer(options, state, empty ? null : row(63));
            }, {drafts, empty});
            if (!empty) {
                assert.equal(after.pencil.next.children[0].disabled, true);
                assert.equal(after.pencil.next.children[1].disabled, true);
            }
            await after.nodes.reload.click();
            assert.equal(after.calls[0][1].headers['Idempotency-Key'], t.calls[0][1].headers['Idempotency-Key']);
            if (empty) {
                assert.equal(after.nodes.discard.hidden, false);
                after.key('Escape');
            } else if (state !== 'APPLIED') {
                assert.equal(after.nodes.resolution.hidden, false);
                after.cancel();
            }
            if (!empty) assert.deepEqual(after.displayed(), Object.values(prices(63)));
            assert.equal(after.readDraft(), null);
        });
    }
}

test('repeated reload before PUT reaches server permits only the same closing POST', async () => {
    const drafts = new Map();
    const before = setup(() => { throw {kind: 'network'}; }, {drafts});
    before.edit();
    before.fill();
    await before.save();
    const first = setup(() => { throw {kind: 'network'}; }, {drafts});
    await first.nodes.reload.click();
    assert.equal(first.readDraft().operation.id, before.readDraft().operation.id);
    const again = setup((_url, options) => answer(options, 'CLOSED', row(-1)), {drafts});
    assert.equal(again.pencil.next.children[0].disabled, true);
    await again.nodes.reload.click();
    assert.equal(again.pencil.next.children[0].disabled, false);
    assert.equal(again.readDraft().operation, null);
    assert.equal(again.inputs()[0].value, '21');
});

for (const failure of [() => ({status: 200, data: {operation: {state: 'APPLIED'}}}),
    () => { throw {status: 409, problem: {code: 'AGENCY_LAMINATION_CONFLICT', current: row(11)}}; },
    () => { throw {status: 404, problem: {code: 'OPERATION_NOT_FOUND'}}; },
    () => { throw {status: 503}; }]) {
    test('malformed or unresolved reply cannot unlock the editor', async () => {
        const t = setup(failure);
        t.edit();
        t.fill();
        await t.save();
        assert.equal(t.pencil.next.children[0].disabled, true);
        assert.equal(t.pencil.next.children[1].disabled, true);
        assert.equal(t.nodes.reload.hidden, false);
        assert.ok(t.readDraft().operation);
    });
}

test('cancel after rebasing and a second conflict restores latest server prices', async () => {
    let server = 60;
    const t = setup((_url, options) => answer(options, 'CONFLICT', row(server++)));
    t.edit();
    t.fill();
    await t.save();
    t.nodes.rebase.click();
    await t.save();
    assert.deepEqual(t.decode().original, prices(60));
    assert.notEqual(t.calls[0][1].headers['Idempotency-Key'], t.calls[1][1].headers['Idempotency-Key']);
    t.cancel();
    assert.deepEqual(t.displayed(), Object.values(prices(61)));
});

test('same numeric account id cannot open or clear another instance draft', () => {
    const drafts = new Map();
    const old = setup(() => assert.fail('Unexpected write'), {drafts});
    old.edit();
    old.fill();
    const replacement = setup(() => assert.fail('Unexpected write'), {drafts, actorInstance: otherAccount});
    assert.equal(replacement.pencil.hidden, undefined);
    replacement.edit();
    replacement.fill(88);
    replacement.cancel();
    const same = setup(() => assert.fail('Unexpected write'), {drafts});
    assert.equal(same.inputs()[0].value, '21');
});

test('persistent storage read denial blocks new drafts on every retry', () => {
    const drafts = new Map();
    const t = setup(() => assert.fail('Unexpected write'), {drafts, storageAvailable: false});
    for (let i = 0; i < 2; i++) {
        t.edit();
        t.nodes.reload.click();
        assert.equal(t.pencil.disabled, true);
        assert.equal(t.pencil.next, undefined);
        assert.equal(drafts.size, 0);
        assert.match(t.nodes.message.textContent, /Хранилище черновика временно недоступно/);
    }
});

test('retry after read errors restores only the original operation and sends only POST', async () => {
    const drafts = new Map();
    const original = setup(() => { throw {kind: 'network'}; }, {drafts});
    original.edit();
    original.fill();
    await original.save();
    const pending = original.readDraft();
    const restored = setup((_url, options) => {
        assert.equal(options.method, 'POST');
        assert.equal(options.headers['Idempotency-Key'], pending.operation.id);
        assert.deepEqual(JSON.parse(options.body), pending.operation.body);
        return answer(options, 'APPLIED', row(40));
    }, {drafts, failedReads: 2});
    restored.edit();
    restored.nodes.reload.click();
    restored.edit();
    assert.equal(restored.pencil.next, undefined);
    assert.deepEqual(restored.readDraft(), pending);
    restored.nodes.reload.click();
    assert.equal(restored.pencil.next.children[0].disabled, true);
    assert.deepEqual(restored.readDraft(), pending);
    await restored.nodes.reload.click();
    assert.equal(restored.calls.length, 1);
    assert.deepEqual(restored.displayed(), Object.values(prices(40)));
});

test('temporary read failure during editing cannot overwrite, submit or clear the stored draft', async () => {
    const t = setup(() => assert.fail('Unexpected write'));
    t.edit();
    t.fill();
    const stored = t.readDraft();
    t.denyReads(3);
    const input = t.inputs()[0];
    input.value = '999';
    input.listeners.get('input')();
    await t.save();
    t.cancel();
    assert.deepEqual(t.readDraft(), stored);
    assert.equal(t.calls.length, 0);
});

test('storage readback failure blocks PUT before network access', async () => {
    const t = setup(() => assert.fail('Unexpected write'), {corruptRead: true});
    t.edit();
    t.fill();
    await t.save();
    assert.equal(t.nodes.storage.hidden, false);
    assert.equal(t.calls.length, 0);
});

for (const state of ['APPLIED', 'CONFLICT']) {
    test(`AT-12: contradictory ${state} preserves the original operation`, async () => {
        const t = setup((_url, options) => {
            if (state === 'CONFLICT') return answer(options, state, row(40), -1);
            const reply = answer(options, state, row(40));
            reply.data.operation.pricesAtCompletion = prices(80);
            return reply;
        });
        t.edit();
        t.fill();
        await t.save();
        const pending = t.readDraft();
        assert.ok(pending.operation);
        assert.match(t.nodes.message.textContent, /не подтверждён/);
        await t.save();
        await t.nodes.reload.click();
        assert.deepEqual(t.calls.map(([, options]) => options.method), ['PUT', 'POST']);
        assert.deepEqual(t.readDraft(), pending);
    });
}

test('late response cannot erase a newer draft, and failed removal is visible', async () => {
    const drafts = new Map();
    let settle;
    const old = setup((_url, options) => new Promise(resolve => {
        settle = () => resolve(answer(options, 'APPLIED', row(40)));
    }), {drafts});
    old.edit();
    old.fill();
    const result = old.save();
    const newer = {...old.readDraft(), draftId: crypto.randomUUID(), operation: null};
    drafts.set('ape.prices.agency.' + account, JSON.stringify(newer));
    settle();
    await result;
    assert.deepEqual(old.readDraft(), newer);
    const reopened = setup((_url, options) => answer(options, 'APPLIED', row(40)), {drafts, failClear: true});
    await reopened.save();
    assert.equal(reopened.nodes.storage.hidden, false);
    assert.ok(reopened.readDraft().operation);
});

test('lamination headings follow each consecutive group without reordering price rows', async () => {
    const {readFileSync} = await import('node:fs');
    const {runInNewContext} = await import('node:vm');
    const source = readFileSync(new URL('../../main/resources/static/js/prices.js', import.meta.url), 'utf8');
    const matte = ['Матовая рулонная', 125];
    const matteOtherThickness = ['Матовая рулонная', 32];
    const packet = ['Матовая пакетная', 75];
    const glossy = ['Глянцевая рулонная', 32];
    const silk = ['Рулонная Silk Feel', 28];

    for (const columns of [9, 10]) {
        for (const films of [[matte, matteOtherThickness, packet, glossy, silk],
            [packet, glossy, matte, silk, matteOtherThickness]]) {
            const tables = ['.laminations', '.laminations-agency'].map(selector => ({
                selector, rows: films.map(([name, thickness]) => {
                    const headings = [];
                    return {
                        cells: [{textContent: name}, {textContent: String(thickness)}],
                        headings,
                        insertAdjacentHTML(position, html) {
                            assert.equal(position, 'beforebegin');
                            headings.push(html);
                        }
                    };
                })
            }));
            runInNewContext(source, {document: {
                querySelectorAll: selector => tables.find(table => table.selector === selector).rows,
                querySelector: () => ({cells: Array(columns)})
            }});
            for (const {rows} of tables) {
                const expected = films[0] === matte
                    ? [['МАТОВАЯ ЛАМИНАЦИЯ', 'Рулонная'], [], ['Пакетная'],
                        ['ГЛЯНЦЕВАЯ ЛАМИНАЦИЯ', 'Рулонная'], ['СПЕЦИАЛИЗИРОВАННАЯ ЛАМИНАЦИЯ']]
                    : [['МАТОВАЯ ЛАМИНАЦИЯ', 'Пакетная'], ['ГЛЯНЦЕВАЯ ЛАМИНАЦИЯ', 'Рулонная'],
                        ['МАТОВАЯ ЛАМИНАЦИЯ', 'Рулонная'], ['СПЕЦИАЛИЗИРОВАННАЯ ЛАМИНАЦИЯ'],
                        ['МАТОВАЯ ЛАМИНАЦИЯ', 'Рулонная']];
                assert.deepEqual(rows.map(row => row.cells[0].textContent), films.map(([name]) => name));
                assert.deepEqual(rows.map(row => row.headings.map(html => html.match(/>([^<>]+)<\/th>/)[1])),
                    expected);
                for (const row of rows) {
                    for (const heading of row.headings) {
                        const spans = [...heading.matchAll(/<th(?: colspan="(\d+)")?>/g)];
                        assert.equal(spans.reduce((total, span) => total + Number(span[1] ?? 1), 0), columns);
                    }
                }
            }
        }
    }
});
