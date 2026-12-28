const ORDINARY_LIMIT = 25;
const LEGACY_ORDINARY_LIMIT = 100;
const STATE_VERSION = 2;
const DATABASE_VERSION = 2; // A still-open version 1 client must not overwrite the migrated state.
const RESERVATION_MS = 30_000;
const KINDS = ['ordinary', 'special'];
const STORE = 'rotation';
const STATE_KEY = 'state';
const dateFormatter = new Intl.DateTimeFormat('en', {
    timeZone: 'Asia/Novosibirsk', year: 'numeric', month: '2-digit', day: '2-digit'
});
const idPatterns = {ordinary: /^SHK-\d{3,}$/, special: /^SHK-SP-\d{3,}$/};

const fallback = Object.freeze({
    id: 'SHK-042',
    category: 'Мир животных',
    text: 'Во внутреннем уголке кошачьего глаза есть третье веко — тонкая мигательная перепонка. Она защищает глаз от царапин и помогает сохранять его поверхность влажной.',
    source_url: 'https://www.vet.cornell.edu/departments-centers-and-institutes/cornell-feline-health-center/health-information/feline-health-topics/feline-vision-problems-host-possible-causes',
    reviewed_on: '2026-11-23'
});

export function dayKey(now) {
    const parts = Object.fromEntries(dateFormatter.formatToParts(now).map(({type, value}) => [type, value]));
    return `${parts.year}-${parts.month}-${parts.day}`;
}

function hasText(value) {
    return typeof value === 'string' && value.trim().length > 0;
}

function validDate(value) {
    if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) {
        return false;
    }
    const date = new Date(value);
    return Number.isFinite(date.getTime()) && date.toISOString().startsWith(value + 'T');
}

function readCollection(document, kind) {
    const revision = document?.revision === undefined ? 1 : document.revision;
    if (document?.schema_version !== 1 || !Number.isSafeInteger(revision) || revision < 1 ||
        !Array.isArray(document.facts)) {
        throw new Error('Invalid fact collection');
    }
    const facts = new Map();
    for (const entry of document.facts) {
        const {id, category, text, source_url, reviewed_on, shakti_comment} = entry ?? {};
        if (!hasText(id) || !idPatterns[kind].test(id) || facts.has(id) ||
            !hasText(category) || !hasText(text) || !hasText(source_url) || !validDate(reviewed_on) ||
            (kind === 'special' && !hasText(shakti_comment))) {
            throw new Error('Invalid fact record');
        }
        const source = new URL(source_url);
        if (source.protocol !== 'https:' || source.username || source.password) {
            throw new Error('Invalid fact source URL');
        }
        const fact = {id, category, text, source_url, reviewed_on};
        if (kind === 'special') {
            fact.shakti_comment = shakti_comment;
        }
        facts.set(id, Object.freeze(fact));
    }
    return {revision, facts};
}

async function loadCollection(url, kind, fetchResource) {
    try {
        const response = await fetchResource(url, {mode: 'same-origin', cache: 'no-store'});
        return response.ok ? readCollection(await response.json(), kind) : null;
    } catch {
        return null;
    }
}

function emptyDeck() {
    return {revision: 0, ids: [], retired: [], seen: [], last: null};
}

function freshState() {
    return {
        version: STATE_VERSION, ordinaryCount: 0, daily: null,
        ordinary: emptyDeck(), special: emptyDeck(),
        pending: null, confirmedToken: null
    };
}

function validId(id, kind) {
    return typeof id === 'string' && idPatterns[kind].test(id);
}

function validIds(ids, kind) {
    return Array.isArray(ids) && [...ids].every(id => validId(id, kind)) && new Set(ids).size === ids.length;
}

function validateDeck(deck, kind) {
    if (!deck || !Number.isSafeInteger(deck.revision) || deck.revision < 0 ||
        !validIds(deck.ids, kind) || !validIds(deck.retired, kind) || !validIds(deck.seen, kind)) {
        throw new Error('Invalid saved fact deck');
    }
    const active = new Set(deck.ids);
    if (deck.retired.some(id => active.has(id)) || deck.seen.some(id => !active.has(id)) ||
        (deck.last !== null && !active.has(deck.last))) {
        throw new Error('Invalid saved fact history');
    }
    return deck;
}

function migrateDeck(deck, kind) {
    return validateDeck({revision: 0, ids: deck?.known, retired: [],
        seen: deck?.seen, last: deck?.last}, kind);
}

function validDaily(daily) {
    return daily && KINDS.includes(daily.kind) && validId(daily.id, daily.kind) && validDate(daily.day);
}

function validPending(pending) {
    return pending && hasText(pending.token) && KINDS.includes(pending.kind) &&
        validId(pending.id, pending.kind) && Number.isSafeInteger(pending.revision) &&
        typeof pending.signature === 'string' && typeof pending.startsCycle === 'boolean' &&
        Number.isFinite(pending.issuedAt) && pending.expiresAt === pending.issuedAt + RESERVATION_MS &&
        (pending.day === null || validDate(pending.day));
}

function restoreState(state) {
    if (state === undefined) {
        return freshState();
    }
    if ((state?.version !== 1 && state?.version !== STATE_VERSION) ||
        !Number.isInteger(state.ordinaryCount) || state.ordinaryCount < 0 ||
        state.ordinaryCount > LEGACY_ORDINARY_LIMIT) {
        throw new Error('Unsupported or invalid fact state');
    }
    // Carry forward one earned special, without turning the old count into a backlog.
    const ordinaryCount = Math.min(state.ordinaryCount, ORDINARY_LIMIT);
    if (state.version === 1) {
        return {...freshState(), ordinaryCount,
            ordinary: migrateDeck(state.ordinary, 'ordinary'), special: migrateDeck(state.special, 'special'),
            daily: validDaily(state.daily) ? state.daily : null};
    }
    validateDeck(state.ordinary, 'ordinary');
    validateDeck(state.special, 'special');
    if ((state.daily !== null && !validDaily(state.daily)) ||
        (state.pending !== null && !validPending(state.pending)) ||
        (state.confirmedToken !== null && !hasText(state.confirmedToken))) {
        throw new Error('Invalid saved fact selection');
    }
    return ordinaryCount === state.ordinaryCount ? state : {...state, ordinaryCount};
}

function usableCollection(deck, collection) {
    if (!collection || collection.revision < deck.revision ||
        deck.retired.some(id => collection.facts.has(id))) {
        return null;
    }
    if (collection.revision === deck.revision &&
        (deck.ids.length !== collection.facts.size || deck.ids.some(id => !collection.facts.has(id)))) {
        return null;
    }
    return collection;
}

function advanceDeck(deck, collection) {
    const ids = [...collection.facts.keys()];
    return {
        revision: collection.revision, ids,
        retired: [...deck.retired, ...deck.ids.filter(id => !collection.facts.has(id))],
        seen: deck.seen.filter(id => collection.facts.has(id)),
        last: collection.facts.has(deck.last) ? deck.last : null
    };
}

function expired(pending, at, day) {
    return at < pending.issuedAt || at >= pending.expiresAt || (pending.day !== null && pending.day !== day);
}

function prepare(previous, loaded, at, day) {
    let state = previous;
    const available = {};
    for (const kind of KINDS) {
        const deck = state[kind];
        const collection = usableCollection(deck, loaded[kind]);
        available[kind] = collection;
        if (collection && collection.revision > deck.revision) {
            state = {...state, [kind]: advanceDeck(deck, collection)};
        }
    }
    if (state.daily?.day > day) {
        // An incorrect future date must not suppress today's automatic selection.
        state = {...state, daily: null};
    }

    let invalidated;
    if (state.pending) {
        const {pending} = state;
        if (expired(pending, at, day)) {
            invalidated = 'expired';
        } else if (state[pending.kind].revision !== pending.revision) {
            invalidated = 'superseded';
        }
        if (invalidated) {
            state = {...state, pending: null};
        }
    }
    return {state, available, invalidated};
}

function draw(collection, deck, random) {
    const seen = new Set(deck.seen);
    let eligible = [...collection.facts.keys()].filter(id => !seen.has(id));
    const startsCycle = eligible.length === 0;
    if (startsCycle) {
        eligible = [...collection.facts.keys()].filter(id => collection.facts.size === 1 || id !== deck.last);
    }
    return {fact: collection.facts.get(eligible[Math.floor(random() * eligible.length)]), startsCycle};
}

function fallbackResult(reason, state) {
    if (state?.ordinary.retired.includes(fallback.id)) {
        return {status: 'unavailable', reason: 'fallback-retired'};
    }
    return {status: 'fallback', kind: 'fallback', fact: fallback, reason};
}

function reserve(previous, loaded, time, daily, random, manualView) {
    const at = time.getTime();
    const day = dayKey(time);
    const {state, available} = prepare(previous, loaded, at, day);
    if (!available.ordinary?.facts.size) {
        return {state, result: fallbackResult('ordinary-unavailable', state)};
    }
    if (daily && state.daily?.day === day) {
        if (manualView?.day === day && KINDS.includes(manualView.kind) &&
            state[manualView.kind].seen.includes(manualView.id)) {
            const fact = available[manualView.kind]?.facts.get(manualView.id);
            if (fact) {
                return {state, result: {status: 'replay', kind: manualView.kind, fact}};
            }
        }
        const {kind, id} = state.daily;
        const fact = available[kind]?.facts.get(id);
        // The day has already been counted, even when its pinned fact is withdrawn.
        return {state, result: fact ? {status: 'replay', kind, fact} : fallbackResult('daily-unavailable', state)};
    }
    if (state.pending) {
        return {state, result: {status: 'busy', retryAt: state.pending.expiresAt}};
    }

    const kind = state.ordinaryCount === ORDINARY_LIMIT && available.special?.facts.size ? 'special' : 'ordinary';
    const {fact, startsCycle} = draw(available[kind], state[kind], random);
    const pending = {
        token: globalThis.crypto.randomUUID(), kind, id: fact.id, revision: available[kind].revision,
        day: daily ? day : null, issuedAt: at, expiresAt: at + RESERVATION_MS,
        signature: JSON.stringify(fact), startsCycle
    };
    return {
        state: {...state, pending},
        result: {status: 'reserved', token: pending.token, expiresAt: pending.expiresAt, kind, fact}
    };
}

function confirm(previous, loaded, time, token) {
    const {state, available, invalidated} = prepare(previous, loaded, time.getTime(), dayKey(time));
    if (token === state.confirmedToken) {
        return {state, result: {status: 'already-confirmed'}};
    }
    if (token !== previous.pending?.token) {
        return {state, result: {status: 'inactive'}};
    }
    if (invalidated) {
        return {state, result: {status: invalidated}};
    }

    const {pending} = state;
    const {kind, id} = pending;
    if (!available.ordinary?.facts.size || !available[kind]) {
        // Keep the reservation until the caller retries, cancels, or it expires.
        return {state, result: fallbackResult('collection-unavailable', state)};
    }
    const fact = available[kind].facts.get(id);
    if (!fact || JSON.stringify(fact) !== pending.signature) {
        return {state: {...state, pending: null}, result: {status: 'superseded'}};
    }

    const seen = pending.startsCycle ? [id] : [...state[kind].seen, id];
    const updated = {
        ...state,
        [kind]: {...state[kind], seen, last: id},
        ordinaryCount: kind === 'special' ? 0 : Math.min(state.ordinaryCount + 1, ORDINARY_LIMIT),
        pending: null, confirmedToken: token
    };
    if (pending.day) {
        updated.daily = {day: pending.day, kind, id};
    }
    return {state: updated, result: {status: 'confirmed'}};
}

function cancel(state, time, token) {
    const {pending} = state;
    if (token !== pending?.token) {
        return {state, result: {status: 'inactive'}};
    }
    return {state: {...state, pending: null},
        result: {status: expired(pending, time.getTime(), dayKey(time)) ? 'expired' : 'cancelled'}};
}

function openDatabase(getFactory, name) {
    return new Promise((resolve, reject) => {
        const request = getFactory().open(name, DATABASE_VERSION);
        let blocked = false;
        request.onupgradeneeded = () => {
            if (blocked) {
                request.transaction.abort();
            } else if (!request.result.objectStoreNames.contains(STORE)) {
                request.result.createObjectStore(STORE);
            }
        };
        request.onerror = () => reject(request.error);
        request.onblocked = () => {
            blocked = true;
            reject(new Error('Fact storage is blocked'));
        };
        request.onsuccess = () => {
            const database = request.result;
            database.onversionchange = () => database.close();
            if (blocked) {
                database.close();
            } else {
                resolve(database);
            }
        };
    });
}

function updateDatabase(database, choose) {
    return new Promise((resolve, reject) => {
        const transaction = database.transaction(STORE, 'readwrite');
        const store = transaction.objectStore(STORE);
        const read = store.get(STATE_KEY);
        let result;
        let error;
        transaction.oncomplete = () => resolve(result);
        transaction.onabort = () => reject(error ?? transaction.error ?? new Error('Fact state not saved'));
        read.onsuccess = () => {
            try {
                const saved = read.result;
                const previous = restoreState(saved);
                const selection = choose(previous);
                if (selection.state !== previous || (saved !== undefined && previous !== saved)) {
                    store.put(selection.state, STATE_KEY);
                }
                result = selection.result;
            } catch (failure) {
                error = failure;
                transaction.abort();
            }
        };
    });
}

function stateStorage(getFactory, name) {
    let connection;
    let queue = Promise.resolve();

    async function commit(choose) {
        try {
            connection ??= await openDatabase(getFactory, name);
            return await updateDatabase(connection, choose);
        } catch {
            connection?.close();
            connection = undefined;
            return fallbackResult('storage-unavailable');
        }
    }

    return choose => {
        const operation = queue.then(() => commit(choose));
        queue = operation.catch(() => {});
        return operation;
    };
}

/**
 * Supply both same-origin URLs. load() validates without opening IndexedDB.
 * Render a reserved fact before confirm(token), or cancel(token) if it was not shown.
 * A busy result means another unexpired reservation must finish first. Replays and
 * fallbacks have no token and are never counted. Every new action checks the collections.
 * The first approved collections are revision 2. Any published change must raise
 * its integer revision; a withdrawn ID may not be reassigned.
 */
export function createShaktiFacts(options) {
    const {
        ordinaryUrl,
        specialUrl,
        fetchResource = (...args) => globalThis.fetch(...args),
        databaseName = 'ape-shakti-facts',
        now = () => new Date(),
        random = Math.random
    } = options;
    const update = stateStorage(() => options.indexedDB === undefined ? globalThis.indexedDB : options.indexedDB,
        databaseName);

    async function load() {
        const [ordinary, special] = await Promise.all([
            loadCollection(ordinaryUrl, 'ordinary', fetchResource),
            loadCollection(specialUrl, 'special', fetchResource)
        ]);
        return {ordinary, special};
    }

    async function reserveFact(daily, manualView) {
        const loaded = await load();
        return update(state => reserve(state, loaded, now(), daily, random, manualView));
    }

    return {
        load,
        reserveDaily: manualView => reserveFact(true, manualView),
        reserveNext: () => reserveFact(false),
        async confirm(token) {
            if (!hasText(token)) {
                return {status: 'inactive'};
            }
            const loaded = await load();
            return update(state => confirm(state, loaded, now(), token));
        },
        cancel(token) {
            return hasText(token) ? update(state => cancel(state, now(), token)) :
                Promise.resolve({status: 'inactive'});
        }
    };
}
