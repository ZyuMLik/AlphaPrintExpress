const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');
const loadRequestFeedback = require('./requestFeedbackHarness.cjs');

const source = readFileSync(path.join(__dirname, '../../main/resources/static/js/papers-v2/catalogue-sync.js'), 'utf8');
const paper = {id: 21, cell: 'Б-01', name: 'Мелованная', density: 300, width: 660, height: 960,
    sheets: 19, dateOfChanges: '2025-01-01T00:00:00Z', officePaper: {id: 2, office: 'Маркса'}};

class Element extends EventTarget {
    attributes = new Map();
    hidden = true;
    textContent = '';
    setAttribute(key, value) { this.attributes.set(key, value); }
    removeAttribute(key) { this.attributes.delete(key); }
    replaceChildren() { this.children = []; }
    append(...nodes) { this.children.push(...nodes); }
}

function setup(interval) {
    let clock = Date.parse('2026-01-01T10:00:00Z');
    class FakeDate extends Date {
        constructor() { super(clock); }
        static now() { return clock; }
    }
    let counter = 0;
    const timers = new Map();
    const window = new EventTarget();
    const document = Object.assign(new EventTarget(), {hidden: false, createElement: () => new Element()});
    const stock = new EventTarget();
    const button = new Element();
    const updated = new Element();
    const message = new Element();
    const actions = new Element();
    const panel = new Element();
    panel.dataset = {catalogueUrl: '/api/papers', catalogueInterval: interval};
    const elements = {'[data-catalogue-refresh]': button, '[data-catalogue-updated]': updated,
        '[data-catalogue-progress]': {textContent: 'Обновляем каталог…'}};
    panel.querySelector = key => elements[key];
    panel.closest = key => key === '.pv2-tablebox' ? {
        querySelector: selector => selector === '[data-catalogue-message]' ? message : actions
    } : null;
    const requests = [];
    const applied = [];
    vm.runInContext(source, loadRequestFeedback({
        window, document, Date: FakeDate, AbortController,
        setTimeout(callback, delay) {
            const id = ++counter;
            timers.set(id, {callback, due: clock + delay});
            return id;
        },
        clearTimeout: id => timers.delete(id),
        fetch(url, options) {
            assert.equal(url, '/api/papers');
            assert.equal(options.method, 'GET');
            assert.equal(options.cache, 'no-store');
            assert.equal(options.credentials, 'same-origin');
            return new Promise((resolve, reject) => requests.push({options, resolve, reject}));
        }
    }));
    window.startPapersCatalogueSync(panel, stock, rows => applied.push(rows));
    return {window, document, stock, button, updated, message, requests, applied,
        click: () => button.dispatchEvent(new Event('click')),
        hide(hidden) {
            document.hidden = hidden;
            document.dispatchEvent(new Event('visibilitychange'));
        },
        advance(milliseconds) {
            const target = clock + milliseconds;
            let next;
            while ((next = [...timers.entries()].sort((a, b) => a[1].due - b[1].due)[0]) && next[1].due <= target) {
                const [id, timer] = next;
                timers.delete(id);
                clock = timer.due;
                timer.callback();
            }
            clock = target;
        }
    };
}

const settle = () => new Promise(resolve => setImmediate(resolve));
function respond(request, body, status = 200, type = 'application/json') {
    request.resolve(new Response(JSON.stringify(body), {status, headers: {'Content-Type': type}}));
}

test('default interval is five minutes and the first applied result sets the timestamp', async () => {
    const sync = setup();
    sync.advance(299999);
    assert.equal(sync.requests.length, 0);
    assert.equal(sync.updated.hidden, true);
    sync.advance(1);
    assert.equal(sync.requests.length, 1);
    assert.equal(sync.button.attributes.get('aria-disabled'), 'true');
    respond(sync.requests[0], [paper]);
    await settle();
    assert.equal(sync.applied[0][0].sheets, 19);
    assert.equal(sync.updated.dateTime, '2026-01-01T10:05:00.000Z');
    assert.equal(sync.updated.hidden, false);
});

test('serializes manual and timer GETs and discards an earlier result after the editor publishes a save', async () => {
    const sync = setup(100);
    sync.click();
    sync.advance(100);
    sync.click();
    assert.equal(sync.requests.length, 1);
    sync.stock.dispatchEvent(new Event('papers:updated'));
    respond(sync.requests[0], [paper]);
    await settle();
    assert.equal(sync.applied.length, 0);
    assert.equal(sync.updated.hidden, true);
    sync.advance(0);
    assert.equal(sync.requests.length, 2);
    respond(sync.requests[1], [{...paper, sheets: 25}]);
    await settle();
    assert.equal(sync.applied[0][0].sheets, 25);
    sync.click();
    respond(sync.requests[2], []);
    await settle();
    assert.deepEqual(sync.applied.map(rows => rows.length), [1, 0]);
});

test('suspends periodic requests in hidden tabs and refreshes once on return when overdue', async () => {
    const sync = setup(100);
    sync.hide(true);
    sync.advance(1000);
    assert.equal(sync.requests.length, 0);
    sync.hide(false);
    sync.advance(0);
    sync.advance(300);
    assert.equal(sync.requests.length, 1);
    respond(sync.requests[0], [paper]);
    await settle();
    assert.equal(sync.applied.length, 1);
});

test('after a failure, visibility and connectivity changes do not retry until the user asks', async () => {
    const sync = setup(100);
    sync.advance(100);
    respond(sync.requests[0], {}, 500);
    await settle();
    sync.hide(true);
    sync.advance(10);
    sync.hide(false);
    sync.window.dispatchEvent(new Event('online'));
    sync.advance(1000);
    assert.equal(sync.requests.length, 1);
    sync.click();
    sync.advance(0);
    assert.equal(sync.requests.length, 2);
});

test('abort on pagehide does not let an old page request apply after pageshow', async () => {
    const sync = setup(100);
    sync.click();
    sync.window.dispatchEvent(new Event('pagehide'));
    assert.equal(sync.requests[0].options.signal.aborted, true);
    sync.window.dispatchEvent(new Event('pageshow'));
    sync.advance(0);
    assert.equal(sync.requests.length, 1);
    respond(sync.requests[0], [paper]);
    await settle();
    assert.equal(sync.applied.length, 0);
    sync.advance(0);
    respond(sync.requests[1], [{...paper, sheets: 30}]);
    await settle();
    assert.equal(sync.applied[0][0].sheets, 30);
});

test('network, HTTP, HTML and malformed responses preserve the last catalogue and success time', async () => {
    const sync = setup();
    sync.click();
    respond(sync.requests[0], [paper]);
    await settle();
    const time = sync.updated.dateTime;
    const failures = [
        [request => request.reject(new TypeError('offline')), /Не удалось/],
        [request => respond(request, {}, 500), /не смог/],
        [request => respond(request, {}, 401), /войдите снова/],
        [request => respond(request, {}, 403), /недостаточно прав/],
        [request => respond(request, '<html>Login</html>', 200, 'text/html'), /HTML-страницу/],
        [request => request.resolve({type: 'opaqueredirect', headers: new Headers()}), /войдите снова/],
        [request => respond(request, [paper, {...paper}]), /Не удалось/],
        [request => respond(request, [paper, {...paper, id: 22, sheets: '19'}]), /Не удалось/]
    ];
    for (const [fail, expected] of failures) {
        sync.advance(1);
        sync.click();
        fail(sync.requests.at(-1));
        await settle();
        assert.equal(sync.applied.length, 1);
        assert.equal(sync.updated.dateTime, time);
        assert.match(sync.message.textContent, expected);
    }
    sync.window.dispatchEvent(new Event('online'));
    sync.advance(0);
    sync.click();
    respond(sync.requests.at(-1), [{...paper, sheets: 20}]);
    await settle();
    assert.equal(sync.applied.at(-1)[0].sheets, 20);
    assert.notEqual(sync.updated.dateTime, time);
    assert.equal(sync.message.textContent, '');
});
