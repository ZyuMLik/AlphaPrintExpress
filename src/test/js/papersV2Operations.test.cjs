const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');
const loadRequestFeedback = require('./requestFeedbackHarness.cjs');

const script = readFileSync(path.join(__dirname, '../../main/resources/static/js/papers-v2/operations.js'), 'utf8');

class Element extends EventTarget {
    children = [];
    replaceChildren() { this.children = []; }
    append(...children) { this.children.push(...children); }
    get childElementCount() { return this.children.length; }
}

function setup(reply, storage, actor = '1', token = 'synthetic-old', contextAccount = actor) {
    const field = {value: '', type: 'text'};
    const sheets = {value: '1', type: 'number'};
    const untracked = Object.assign(new Element(), {type: 'checkbox', checked: false});
    const fields = [field, sheets, untracked];
    const submit = new Element();
    const confirmChecked = new Element();
    const discard = new Element();
    const errors = new Element();
    const form = Object.assign(new Element(), {
        action: 'http://localhost/ape/savePaper?catalogueAction=create',
        elements: {namedItem: key => ({name: field, sheets})[key]},
        querySelector: key => ({
            '[type="submit"]': submit, '[data-untracked]': untracked, '[data-field-errors]': errors,
            '[data-create-confirm-checked]': confirmChecked, '[data-create-discard]': discard
        })[key],
        querySelectorAll: key => key === '[aria-invalid]' ? [] : fields,
        reset() { field.value = ''; sheets.value = '1'; untracked.checked = false; }
    });
    const message = new Element();
    const actions = new Element();
    const dialog = Object.assign(new Element(), {
        dataset: {actor},
        querySelector: key => ({form, '[data-operation-message]': message, '[data-request-actions]': actions})[key],
        querySelectorAll: () => [],
        showModal() { this.open = true; },
        close() { this.open = false; this.dispatchEvent(new Event('close')); }
    });
    const link = new Element();
    const requests = [];
    let reloads = 0;
    const context = loadRequestFeedback({
        document: {
            currentScript: {dataset: {loginUrl: '/ape/login', sessionUrl: '/ape/api/session-context'}},
            getElementById: key => ({paperCreate: dialog, paperOperationStatus: new Element()})[key],
            querySelector: key => key === '[data-paper-create]' ? link : null,
            createElement: () => new Element()
        },
        URLSearchParams,
        FormData: function () { return [['name', field.value], ['sheets', sheets.value], ['_csrf', token]]; },
        fetch(url, options) {
            requests.push({url, options});
            if (new URL(url).pathname === '/ape/api/session-context') {
                return Response.json({accountId: contextAccount, paperAdmin: contextAccount !== null,
                    csrfHeader: 'X-CSRF-TOKEN', csrfToken: token});
            }
            return reply();
        },
        sessionStorage: storage,
        location: {origin: 'http://localhost', reload: () => { reloads++; }}
    });
    vm.runInContext(script, context);
    return {field, sheets, untracked, submit, confirmChecked, message, actions, dialog, requests,
        storage: context.sessionStorage, reloads: () => reloads,
        open: async () => {
            link.dispatchEvent(Object.assign(new Event('click', {cancelable: true}), {button: 0}));
            await new Promise(resolve => setImmediate(resolve));
        },
        send: async () => {
            form.dispatchEvent(new Event('submit', {cancelable: true}));
            await new Promise(resolve => setImmediate(resolve));
        }};
}

test('creating paper with stale CSRF preserves the draft on reload only for the original account', async () => {
    const page = setup(() => new Response(null, {status: 403, headers: {'X-APE-Request-Error': 'csrf'}}),
        undefined, '1', 'synthetic-old', null);
    await page.open();
    page.field.value = 'Черновик бумаги';
    page.untracked.checked = true;
    await page.send();
    assert.match(page.message.textContent, /войдите снова/);
    assert.equal(page.field.value, 'Черновик бумаги');
    assert.equal(page.dialog.open, true);
    assert.equal(page.requests.length, 2);
    page.actions.children[2].dispatchEvent(new Event('click'));
    assert.equal(page.reloads(), 1);
    assert.equal(page.requests.length, 2);

    const other = setup(() => assert.fail('Unexpected write'), page.storage, '2');
    await other.open();
    assert.equal(other.field.value, '');
    const renewed = setup(() => new Response(null, {status: 403}), page.storage, '1', 'synthetic-new');
    await renewed.open();
    assert.equal(renewed.field.value, 'Черновик бумаги');
    assert.equal(renewed.untracked.checked, true);
    assert.equal(renewed.requests.length, 1);
    await renewed.send();
    assert.equal(renewed.requests[1].options.headers['X-CSRF-TOKEN'], 'synthetic-new');
});

test('a lost creation response preserves the fields and prevents submission until explicit review', async () => {
    const page = setup(() => { throw new TypeError('offline'); });
    await page.open();
    page.field.value = 'Черновик бумаги';
    await page.send();
    assert.match(page.message.textContent, /Не удалось связаться.*не подтверждён/);
    assert.equal(page.submit.disabled, true);
    await page.send();
    assert.equal(page.requests.length, 1);
    page.dialog.close();
    await page.open();
    assert.equal(page.field.value, 'Черновик бумаги');
    assert.equal(page.submit.disabled, true);
    page.confirmChecked.dispatchEvent(new Event('click'));
    assert.equal(page.requests.length, 2);
    assert.equal(page.submit.disabled, false);
    assert.equal(page.field.value, 'Черновик бумаги');
});
