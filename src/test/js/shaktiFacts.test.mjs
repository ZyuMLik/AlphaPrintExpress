import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {createShaktiFacts} from '../../main/resources/static/js/papers-v2/shakti/rotation.mjs';

const resources = new URL('../resources/shakti-facts/', import.meta.url);
const ordinary = JSON.parse(readFileSync(new URL('ordinary.reviewed-draft.json', resources), 'utf8'));
const special = JSON.parse(readFileSync(new URL('special.reviewed-draft.json', resources), 'utf8'));
const published = new URL('../../main/resources/static/js/papers-v2/shakti/', import.meta.url);
const publishedOrdinary = JSON.parse(readFileSync(new URL('ordinary.v2.json', published), 'utf8'));
const publishedSpecial = JSON.parse(readFileSync(new URL('special.v2.json', published), 'utf8'));
const fallback = publishedOrdinary.facts.find(({id}) => id === 'SHK-042');
const ordinaryUrl = '/ordinary.json';
const specialUrl = '/special.json';
const midnight = Date.parse('2026-11-23T17:00:00Z');
const ordinaryIds = ordinary.facts.map(({id}) => id);
const specialIds = special.facts.map(({id}) => id);
const json = value => ({ok: true, json: async () => value});
const copy = value => structuredClone(value);

// Deterministic IndexedDB request/commit double. Actual locking is exercised in Firefox.
function storage(initial) {
    let state = copy(initial);
    const lab = {
        opens: 0, writes: 0, deny: false, failWrite: false,
        saved: () => copy(state)
    };
    lab.indexedDB = {
        open() {
            lab.opens++;
            const request = {};
            queueMicrotask(() => {
                if (lab.deny) {
                    request.error = new Error('test open failure');
                    request.onerror();
                    return;
                }
                request.result = {
                    close() {},
                    transaction() {
                        let aborted = false;
                        let staged;
                        const transaction = {
                            abort() { aborted = true; },
                            objectStore() {
                                return {
                                    get() {
                                        const read = {};
                                        queueMicrotask(() => {
                                            read.result = copy(state);
                                            read.onsuccess();
                                            if (aborted) {
                                                transaction.onabort();
                                            } else {
                                                if (staged !== undefined) {
                                                    lab.writes++;
                                                    state = staged;
                                                }
                                                transaction.oncomplete();
                                            }
                                        });
                                        return read;
                                    },
                                    put(value) {
                                        if (lab.failWrite) {
                                            throw new Error('test write failure');
                                        }
                                        staged = copy(value);
                                    }
                                };
                            }
                        };
                        return transaction;
                    }
                };
                request.onsuccess();
            });
            return request;
        }
    };
    return lab;
}

function fixture({store = storage(), ...overrides} = {}) {
    const collections = {[ordinaryUrl]: ordinary, [specialUrl]: special};
    const clock = {now: midnight};
    function create(options = {}) {
        return createShaktiFacts({
            ordinaryUrl, specialUrl, indexedDB: store.indexedDB, random: () => 0,
            now: () => new Date(clock.now),
            fetchResource: async url => collections[url] ? json(collections[url]) : {ok: false},
            ...overrides, ...options
        });
    }
    return {engine: create(), create, collections, clock, store};
}

async function show(engine, action = 'reserveNext') {
    const selected = await engine[action]();
    assert.equal(selected.status, 'reserved');
    assert.deepEqual(await engine.confirm(selected.token), {status: 'confirmed'});
    return selected;
}

async function ordinaryDisplays(engine, count) {
    const ids = [];
    for (let i = 0; i < count; i++) {
        const shown = await show(engine);
        assert.equal(shown.kind, 'ordinary');
        ids.push(shown.fact.id);
    }
    return ids;
}

function legacy({ordinaryCount = 0, seen = [], specialSeen = [], daily = null} = {}) {
    return {
        version: 1, ordinaryCount, daily,
        ordinary: {known: ordinaryIds, seen, last: seen.at(-1) ?? null},
        special: {known: specialIds, seen: specialSeen, last: specialSeen.at(-1) ?? null}
    };
}

function revise(collection, revision, facts) {
    return {...collection, revision, facts};
}

test('bundled drafts keep 175 unique IDs and all 15 original comments', () => {
    assert.equal(ordinary.status, 'draft');
    assert.equal(special.status, 'draft');
    assert.equal(ordinary.facts.length, 160);
    assert.equal(special.facts.length, 15);
    assert.equal(new Set([...ordinaryIds, ...specialIds]).size, 175);
    assert.ok(special.facts.every(fact => fact.shakti_comment.trim()));
});

test('the native loader accepts revision 3 with all original records and 299 additions', async () => {
    const {engine, collections, store} = fixture();
    collections[ordinaryUrl] = publishedOrdinary;
    collections[specialUrl] = publishedSpecial;

    const loaded = await engine.load();
    const ids = [];
    for (const [kind, document, original, count] of [
        ['ordinary', publishedOrdinary, ordinary, 417], ['special', publishedSpecial, special, 57]
    ]) {
        assert.equal(document.status, 'approved');
        assert.equal(loaded[kind]?.revision, 3);
        assert.equal(loaded[kind].facts.size, count);
        ids.push(...loaded[kind].facts.keys());
        assert.deepEqual(document.facts.slice(0, original.facts.length).map(({id}) => id),
            original.facts.map(({id}) => id));
        assert.deepEqual([...loaded[kind].facts.values()], document.facts);
    }
    assert.equal(new Set(ids).size, 474);
    assert.equal(store.opens, 0);
});

test('loading and validating both collections does not open or write IndexedDB', async () => {
    const requests = [];
    const {engine, store} = fixture({
        fetchResource: async (url, options) => {
            requests.push([url, options]);
            return json(url === ordinaryUrl ? ordinary : special);
        }
    });
    const loaded = await engine.load();
    assert.equal(loaded.ordinary.revision, 1);
    assert.equal(loaded.ordinary.facts.size, 160);
    assert.equal(loaded.special.facts.get(specialIds[0]).shakti_comment, special.facts[0].shakti_comment);
    assert.deepEqual(requests, [
        [ordinaryUrl, {mode: 'same-origin', cache: 'no-store'}],
        [specialUrl, {mode: 'same-origin', cache: 'no-store'}]
    ]);
    assert.equal(store.opens, 0);
    assert.equal(store.writes, 0);
});

test('reservation and cancellation do not count a display or pin the daily fact', async () => {
    const {engine, store} = fixture();
    const first = await engine.reserveDaily();
    assert.equal(first.status, 'reserved');
    assert.equal(store.saved().ordinaryCount, 0);
    assert.deepEqual(store.saved().ordinary.seen, []);
    assert.equal(store.saved().daily, null);
    assert.deepEqual(await engine.reserveNext(), {status: 'busy', retryAt: first.expiresAt});
    assert.deepEqual(await engine.cancel(first.token), {status: 'cancelled'});
    assert.deepEqual(await engine.confirm(first.token), {status: 'inactive'});
    const shown = await show(engine, 'reserveDaily');
    assert.equal(shown.fact.id, first.fact.id);
    assert.notEqual(shown.token, first.token);
    assert.equal(store.saved().ordinaryCount, 1);
    assert.deepEqual(await engine.reserveDaily(), {status: 'replay', kind: 'ordinary', fact: shown.fact});
});

test('a token can confirm once, even when two clients confirm concurrently', async () => {
    const {engine, create, store} = fixture();
    const second = create();
    const {token} = await engine.reserveNext();
    const results = await Promise.all([engine.confirm(token), second.confirm(token)]);
    assert.deepEqual(results.map(item => item.status).sort(), ['already-confirmed', 'confirmed']);
    assert.equal(store.saved().ordinaryCount, 1);
    assert.deepEqual(store.saved().ordinary.seen, [ordinaryIds[0]]);
});

test('an expired reservation has no effect and its token cannot confirm the replacement', async () => {
    const {engine, clock, store} = fixture();
    const first = await engine.reserveNext();
    clock.now = first.expiresAt - 1;
    assert.equal((await engine.reserveNext()).status, 'busy');
    clock.now = first.expiresAt;
    assert.deepEqual(await engine.confirm(first.token), {status: 'expired'});
    assert.equal(store.saved().ordinaryCount, 0);

    const later = await engine.reserveNext();
    clock.now = later.expiresAt;
    const replacement = await engine.reserveNext();
    assert.equal(replacement.fact.id, first.fact.id);
    assert.equal((await engine.confirm(later.token)).status, 'inactive');
    assert.equal((await engine.cancel(later.token)).status, 'inactive');
    assert.equal((await engine.confirm(replacement.token)).status, 'confirmed');
    assert.equal(store.saved().ordinaryCount, 1);
});

test('daily rotation uses Novosibirsk midnight and an earlier daily token expires there', async () => {
    const {engine, clock, store} = fixture();
    clock.now = midnight - 1_000;
    const old = await engine.reserveDaily();
    clock.now = midnight;
    assert.equal((await engine.confirm(old.token)).status, 'expired');
    const daily = await show(engine, 'reserveDaily');
    assert.equal(store.saved().daily.day, '2026-11-24');
    await show(engine);
    assert.deepEqual(await engine.reserveDaily(), {status: 'replay', kind: 'ordinary', fact: daily.fact});
    assert.equal(store.saved().ordinaryCount, 2);
});

test('only confirmed displays advance 25 ordinary to one special and keep the ordinary history', async () => {
    const {engine, store} = fixture();
    const ids = await ordinaryDisplays(engine, 24);
    const twentyFifth = await engine.reserveNext();
    assert.equal(twentyFifth.kind, 'ordinary');
    assert.equal(store.saved().ordinaryCount, 24);
    assert.equal((await engine.confirm(twentyFifth.token)).status, 'confirmed');
    const rare = await engine.reserveDaily();
    assert.equal(rare.kind, 'special');
    assert.equal(store.saved().ordinaryCount, 25);
    assert.deepEqual(rare.fact, special.facts[0]);
    assert.equal((await engine.confirm(rare.token)).status, 'confirmed');
    assert.equal(store.saved().ordinaryCount, 0);
    assert.equal(store.saved().ordinary.seen.length, 25);
    const resumed = await show(engine);
    assert.ok(![...ids, twentyFifth.fact.id].includes(resumed.fact.id));
    assert.deepEqual(await engine.reserveDaily(), {status: 'replay', kind: 'special', fact: rare.fact});
});

test('an installed revision 2 keeps its history and carries at most one special into revision 3', async () => {
    for (const oldCount of [24, 25, 26, 100]) {
        const previous = fixture();
        previous.collections[ordinaryUrl] = revise(ordinary, 2, ordinary.facts);
        previous.collections[specialUrl] = revise(special, 2, special.facts);
        const first = await show(previous.engine, 'reserveDaily');
        const saved = {...previous.store.saved(), ordinaryCount: oldCount};
        saved.special.seen = [specialIds[0]];
        saved.special.last = specialIds[0];
        const store = storage(saved);
        const {engine, collections} = fixture({store});
        collections[ordinaryUrl] = publishedOrdinary;
        collections[specialUrl] = publishedSpecial;

        assert.equal((await engine.reserveDaily()).fact.id, first.fact.id);
        assert.equal(store.saved().ordinaryCount, Math.min(oldCount, 25));
        assert.deepEqual(store.saved().ordinary.seen, [first.fact.id]);
        assert.deepEqual(store.saved().special.seen, [specialIds[0]]);
        if (oldCount === 24) assert.equal((await show(engine)).kind, 'ordinary');
        const selected = await engine.reserveNext();
        assert.equal(selected.kind, 'special');
        assert.equal(selected.fact.id, specialIds[1]);
        assert.equal((await engine.cancel(selected.token)).status, 'cancelled');
        assert.equal(store.saved().ordinaryCount, 25);
        assert.equal((await show(engine)).fact.id, selected.fact.id);
        assert.equal(store.saved().ordinaryCount, 0);
        const ordinarySeen = await ordinaryDisplays(engine, 25);
        assert.equal(new Set(ordinarySeen).size, 25);
        assert.ok(!ordinarySeen.includes(first.fact.id));
        assert.equal((await show(engine)).fact.id, specialIds[2]);
    }
});

test('ordinary cycle reset waits for a confirmation and avoids a boundary repeat', async () => {
    const {engine, collections, store} = fixture();
    collections[ordinaryUrl] = revise(ordinary, 1, ordinary.facts.slice(0, 2));
    assert.deepEqual(await ordinaryDisplays(engine, 2), ordinaryIds.slice(0, 2));
    const replay = await engine.reserveNext();
    assert.equal(replay.fact.id, ordinaryIds[0]);
    assert.deepEqual(store.saved().ordinary.seen, ordinaryIds.slice(0, 2));
    await engine.cancel(replay.token);
    await show(engine);
    assert.deepEqual(store.saved().ordinary.seen, [ordinaryIds[0]]);
});

test('the expanded decks each complete a full cycle without repeating an ID', async () => {
    const {engine, collections} = fixture();
    collections[ordinaryUrl] = publishedOrdinary;
    collections[specialUrl] = publishedSpecial;
    const remaining = {
        ordinary: new Set(publishedOrdinary.facts.map(({id}) => id)),
        special: new Set(publishedSpecial.facts.map(({id}) => id))
    };
    const last = {};
    let display = 0;
    while (remaining.special.size > 0) {
        const {kind, fact: {id}} = await show(engine);
        assert.equal(kind, ++display % 26 === 0 ? 'special' : 'ordinary');
        if (remaining[kind].size > 0) {
            assert.ok(remaining[kind].delete(id), `Repeated ${id} before the ${kind} cycle ended`);
        }
        assert.notEqual(id, last[kind]);
        last[kind] = id;
    }
    assert.equal(remaining.ordinary.size, 0);
    const previousSpecial = last.special;
    await ordinaryDisplays(engine, 25);
    const next = await show(engine);
    assert.equal(next.kind, 'special');
    assert.notEqual(next.fact.id, previousSpecial);
});

test('special cycle resets independently and skips its most recent ID at a boundary', async () => {
    const store = storage(legacy({ordinaryCount: 25, specialSeen: specialIds}));
    const {engine} = fixture({store, random: () => .999});
    const rare = await show(engine);
    assert.equal(rare.kind, 'special');
    assert.notEqual(rare.fact.id, specialIds.at(-1));
    assert.deepEqual(store.saved().special.seen, [rare.fact.id]);
    assert.deepEqual(store.saved().ordinary.seen, []);
});

test('unavailable or empty special data preserves the entitlement and can recover', async () => {
    const store = storage(legacy({ordinaryCount: 25}));
    const {engine, collections} = fixture({store});
    collections[specialUrl] = null;
    assert.equal((await show(engine)).kind, 'ordinary');
    assert.equal(store.saved().ordinaryCount, 25);
    collections[specialUrl] = revise(special, 1, []);
    assert.equal((await show(engine)).kind, 'ordinary');
    assert.equal(store.saved().ordinaryCount, 25);
    const newSpecial = {...special.facts[0], id: 'SHK-SP-099'};
    collections[specialUrl] = revise(special, 2, [newSpecial]);
    assert.equal((await show(engine)).kind, 'special');
    assert.equal(store.saved().ordinaryCount, 0);
});

test('invalid ordinary data offers SHK-042 without counting or losing the date', async () => {
    const {engine, collections, store} = fixture();
    const fact = ordinary.facts[0];
    for (const invalid of [
        null,
        {...ordinary, revision: -1},
        {...ordinary, schema_version: 2},
        {...ordinary, facts: [fact, fact]},
        {...ordinary, facts: [{...fact, id: 'SHK-SP-001'}]},
        {...ordinary, facts: [{...fact, reviewed_on: '2026-02-30'}]},
        {...ordinary, facts: [{...fact, source_url: 'javascript:void(0)'}]}
    ]) {
        collections[ordinaryUrl] = invalid;
        const selection = await engine.reserveDaily();
        assert.equal(selection.status, 'fallback');
        assert.deepEqual(selection.fact, fallback);
        assert.ok(!('token' in selection));
        assert.equal(store.saved().ordinaryCount, 0);
        assert.equal(store.saved().daily, null);
        assert.deepEqual(store.saved().ordinary.seen, []);
    }
    collections[ordinaryUrl] = ordinary;
    await show(engine, 'reserveDaily');
    assert.equal(store.saved().ordinaryCount, 1);
});

test('a bad special comment and malformed JSON are rejected', async () => {
    const {engine} = fixture({
        fetchResource: async url => url === ordinaryUrl ?
            {ok: true, json: async () => { throw new SyntaxError('bad JSON'); }} :
            json({...special, facts: [{...special.facts[0], shakti_comment: ' '}]})
    });
    assert.deepEqual(await engine.load(), {ordinary: null, special: null});
});

test('confirming a reserved ordinary fact after special recovery leaves the entitlement pending', async () => {
    const store = storage(legacy({ordinaryCount: 25}));
    const {engine, collections} = fixture({store});
    collections[specialUrl] = null;
    const lateOrdinary = await engine.reserveNext();
    assert.equal(lateOrdinary.kind, 'ordinary');
    collections[specialUrl] = special;
    assert.deepEqual(await engine.confirm(lateOrdinary.token), {status: 'confirmed'});
    assert.equal(store.saved().ordinaryCount, 25);
    assert.deepEqual(store.saved().ordinary.seen, [lateOrdinary.fact.id]);
    assert.equal((await show(engine)).kind, 'special');
});

test('failed IndexedDB open results in uncounted fallback and later reconnects', async () => {
    const {engine, store} = fixture();
    store.deny = true;
    const unavailable = await engine.reserveDaily();
    assert.equal(unavailable.reason, 'storage-unavailable');
    assert.deepEqual(unavailable.fact, fallback);
    assert.equal(store.saved(), undefined);
    store.deny = false;
    await show(engine, 'reserveDaily');
    assert.equal(store.opens, 2);
    assert.equal(store.saved().ordinaryCount, 1);
});

test('failed IndexedDB writes create no competing history and preserve a retryable reservation', async () => {
    const {engine, create, store} = fixture();
    await show(engine);
    const beforeReserve = store.saved();
    store.failWrite = true;
    const unavailable = await engine.reserveNext();
    assert.equal(unavailable.reason, 'storage-unavailable');
    assert.ok(!('token' in unavailable));
    assert.deepEqual(store.saved(), beforeReserve);

    store.failWrite = false;
    const next = await create().reserveNext();
    const beforeConfirm = store.saved();
    store.failWrite = true;
    assert.equal((await engine.confirm(next.token)).reason, 'storage-unavailable');
    assert.deepEqual(store.saved(), beforeConfirm);
    store.failWrite = false;
    assert.equal((await engine.confirm(next.token)).status, 'confirmed');
    assert.deepEqual(store.saved().ordinary.seen, ordinaryIds.slice(0, 2));
});

test('an update drops unseen IDs, invalidates outstanding choices and preserves surviving history', async () => {
    const {engine, collections, store} = fixture();
    const [a, b, c] = ordinary.facts;
    const added = {...a, id: 'SHK-999'};
    collections[ordinaryUrl] = revise(ordinary, 1, [a, b, c]);
    await show(engine);
    const toRemove = await engine.reserveNext();
    assert.equal(toRemove.fact.id, b.id);
    collections[ordinaryUrl] = revise(ordinary, 2, [a, c, added]);
    assert.equal((await engine.confirm(toRemove.token)).status, 'superseded');
    assert.deepEqual(store.saved().ordinary.seen, [a.id]);
    assert.equal(store.saved().ordinaryCount, 1);
    assert.deepEqual(await ordinaryDisplays(engine, 2), [c.id, added.id]);
});

test('a removed daily ID cannot return through a stale, conflicting or higher revision', async () => {
    const {engine, create, collections, store} = fixture();
    const [a, b, c] = ordinary.facts;
    const first = revise(ordinary, 1, [a, b, c]);
    collections[ordinaryUrl] = first;
    await show(engine, 'reserveDaily');
    collections[ordinaryUrl] = revise(ordinary, 2, [b, c]);
    const removed = await engine.reserveDaily();
    assert.equal(removed.reason, 'daily-unavailable');
    assert.equal(store.saved().ordinaryCount, 1);
    assert.equal((await show(engine)).fact.id, b.id);

    for (const stale of [first, revise(ordinary, 2, [b]), revise(ordinary, 3, [a, b, c])]) {
        const old = create({fetchResource: async url => json(url === ordinaryUrl ? stale : special)});
        assert.equal((await old.reserveNext()).reason, 'ordinary-unavailable');
    }
    assert.equal(store.saved().ordinary.revision, 2);
    assert.deepEqual(store.saved().ordinary.retired, [a.id]);
    assert.equal((await show(engine)).fact.id, c.id);
});

test('older responses in a concurrent tab cannot confirm content superseded by a newer tab', async () => {
    const {engine, create, collections, store} = fixture();
    const old = create({fetchResource: async url => json(url === ordinaryUrl ? ordinary : special)});
    const first = await old.reserveNext();
    collections[ordinaryUrl] = revise(ordinary, 2, ordinary.facts.slice(1));
    const replacement = await engine.reserveNext();
    assert.equal(replacement.fact.id, ordinaryIds[1]);
    assert.equal((await old.confirm(first.token)).status, 'inactive');
    assert.equal(store.saved().ordinaryCount, 0);
    assert.equal((await engine.confirm(replacement.token)).status, 'confirmed');
    assert.equal(store.saved().ordinaryCount, 1);
});

test('a known withdrawn SHK-042 is also suppressed as fallback while storage is available', async () => {
    const {engine, collections} = fixture({random: () => ordinaryIds.indexOf(fallback.id) / ordinaryIds.length});
    assert.equal((await show(engine, 'reserveDaily')).fact.id, fallback.id);
    collections[ordinaryUrl] = revise(ordinary, 2, ordinary.facts.filter(fact => fact.id !== fallback.id));
    assert.deepEqual(await engine.reserveDaily(), {status: 'unavailable', reason: 'fallback-retired'});
});

test('a future daily date is cleared while counters and both histories survive migration', async () => {
    const store = storage(legacy({
        ordinaryCount: 24, seen: [ordinaryIds[0]], specialSeen: [specialIds[0]],
        daily: {day: '2099-01-01', kind: 'ordinary', id: ordinaryIds[0]}
    }));
    const {engine} = fixture({store});
    const reserved = await engine.reserveDaily();
    assert.equal(reserved.fact.id, ordinaryIds[1]);
    const migrated = store.saved();
    assert.equal(migrated.version, 2);
    assert.equal(migrated.ordinaryCount, 24);
    assert.equal(migrated.daily, null);
    assert.deepEqual(migrated.ordinary.seen, [ordinaryIds[0]]);
    assert.deepEqual(migrated.special.seen, [specialIds[0]]);
    assert.equal((await engine.confirm(reserved.token)).status, 'confirmed');
    assert.equal(store.saved().daily.day, '2026-11-24');
    assert.equal((await show(engine)).fact.id, specialIds[1]);
});

test('migration keeps a valid daily pin, and an unknown state version is left intact', async () => {
    const daily = {day: '2026-11-24', kind: 'ordinary', id: ordinaryIds[0]};
    const store = storage(legacy({ordinaryCount: 1, seen: [ordinaryIds[0]], daily}));
    const {engine} = fixture({store});
    assert.equal((await engine.reserveDaily()).status, 'replay');
    assert.equal(store.saved().version, 2);
    assert.equal(store.saved().ordinaryCount, 1);
    assert.deepEqual(store.saved().daily, daily);

    const unknown = {...store.saved(), version: 80};
    const unknownStore = storage(unknown);
    assert.equal((await fixture({store: unknownStore}).engine.reserveDaily()).reason, 'storage-unavailable');
    assert.deepEqual(unknownStore.saved(), unknown);
});

test('tab navigation can replay its confirmed manual view without spending the daily fact', async () => {
    const {engine, create, collections, store} = fixture();
    const daily = await show(engine, 'reserveDaily');
    const manual = await show(engine);
    const hint = {id: manual.fact.id, kind: manual.kind, day: store.saved().daily.day};
    assert.equal((await create().reserveDaily(hint)).fact.id, manual.fact.id);
    assert.equal((await create().reserveDaily()).fact.id, daily.fact.id);
    collections[ordinaryUrl] = revise(ordinary, 2,
        ordinary.facts.filter(fact => fact.id !== manual.fact.id));
    assert.equal((await create().reserveDaily(hint)).fact.id, daily.fact.id);
    assert.equal(store.saved().ordinaryCount, 2);
});
