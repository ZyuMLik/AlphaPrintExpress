const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const source = fs.readFileSync(path.join(__dirname, '../../main/resources/static/js/papers-v2/ui.js'), 'utf8');
const route = 'http://localhost/lab/papers-v2';

class Element extends EventTarget {
    constructor(tagName = 'div') {
        super();
        this.tagName = tagName;
        this.attributes = new Map();
        this.childNodes = [];
    }

    setAttribute(name, value) { this.attributes.set(name, value); }
    getAttribute(name) { return this.attributes.get(name) ?? null; }
    removeAttribute(name) { this.attributes.delete(name); }
    get firstElementChild() { return this.childNodes[0]; }
    get parentNode() { return this.parent ?? null; }
    get nextElementSibling() {
        const siblings = this.parent?.childNodes;
        return siblings?.[siblings.indexOf(this) + 1] ?? null;
    }

    insertBefore(child, next) {
        this.append(child);
        if (next) {
            this.childNodes.pop();
            this.childNodes.splice(this.childNodes.indexOf(next), 0, child);
        }
    }

    append(...children) {
        for (const child of children) {
            if (child.parent) {
                child.parent.childNodes.splice(child.parent.childNodes.indexOf(child), 1);
            }
            this.childNodes.push(child);
            child.parent = this;
        }
    }

    replaceWith(child) {
        const parent = this.parent;
        child.parent.childNodes.splice(child.parent.childNodes.indexOf(child), 1);
        parent.childNodes.splice(parent.childNodes.indexOf(this), 1, child);
        child.parent = parent;
    }
}

const inventory = [
    [2, 'А-2', 'Мелованная глянцевая', 300, 700, 300, 100, 'Маркса', 2],
    [3, 'Б-1', 'Калька', 100, 100, 1000, -1, 'Крылова', 1],
    [1, 'А-10', 'Мёлованная матовая', 300, 1000, 200, 2, 'Крылова', 1],
    [4, 'А-1', 'Мелованная 300', 1000, 700, 90, 300, 'Маркса', 2],
    [5, 'Б-2', 'Маджестик белый', 290, 90, 200, -7, 'Крылова', 1],
    [6, 'Я-1', 'Офсетная', 90, 100, 100, 1000, 'Маркса', 2]
];
const sortKeys = ['cell', 'name', 'density', 'format', 'sheets', 'office'];

function preview(query = '', catalogueRoute = route) {
    const location = {href: catalogueRoute + query};
    const window = new EventTarget();
    const historyWrites = [];
    window.location = location;
    window.history = {
        replaceState: (_state, _title, url) => {
            location.href = url.href;
            historyWrites.push(location.href);
        }
    };
    const initialParams = new URL(location.href).searchParams;
    const branch = initialParams.get('officeId');
    const stock = new Element('tbody');
    Object.defineProperty(stock, 'rows', {get: () => stock.childNodes});
    for (const [id, cell, name, density, width, height, sheets, office, officeId] of inventory) {
        if (branch && Number(branch) !== officeId) continue;
        const row = new Element('tr');
        row.dataset = {paperId: String(id), density: String(density), width: String(width),
            height: String(height), sheets: String(sheets)};
        row.cells = [cell, name, '', '', '', office].map(textContent => ({textContent}));
        stock.append(row);
    }
    const headers = Object.fromEntries(sortKeys.map(key => {
        const header = new Element('th');
        header.dataset = {sort: key};
        header.append(new Element('span'));
        return [key, header];
    }));
    const tableScroll = new Element();
    tableScroll.querySelector = selector => selector === '#stock' ? stock : new Element('table');
    tableScroll.querySelectorAll = () => Object.values(headers);
    const empty = new Element('p');
    const form = new Element('form');
    form.dataset = {legacySearchDefault: String(new URL(catalogueRoute).pathname === '/searchPapers')};
    const nameLabel = new Element('label');
    const fallback = new Element('button');
    fallback.append(new Element('svg'));
    form.append(fallback);
    const fields = {};
    const clearButtons = {};
    let focusedField;
    for (const name of ['name', 'cell']) {
        const field = Object.assign(new Element('input'), {name, value: '', type: 'search'});
        field.focus = () => { focusedField = field; };
        fields[name] = field;
        clearButtons[name] = Object.assign(new Element('button'), {hidden: true, type: 'button'});
    }
    const formControls = {'.pv2-search-submit': fallback, '#paperSearchLabel': nameLabel,
        '[data-clear-search="name"]': clearButtons.name, '[data-clear-search="cell"]': clearButtons.cell};
    form.querySelector = selector => formControls[selector];
    form.elements = {namedItem: key => fields[key]};
    const tabs = [route + '?officeId=1', route + '?officeId=2', route].map(href => {
        const url = new URL(href);
        if (initialParams.has('sort')) url.searchParams.set('sort', initialParams.get('sort'));
        return {href: url.href};
    });
    const page = new Element();
    const dialog = new Element('dialog');
    dialog.querySelector = () => new Element('button');
    const selectors = {'#dialog': dialog, '#stockScroll': tableScroll, '[data-live-search]': form, '.pv2-empty': empty,
        '[data-catalogue-url]': null, '.pv2-fact[data-shakti-module]': null, '.pv2-filters': null};
    page.querySelector = selector => Object.hasOwn(selectors, selector) ? selectors[selector] : new Element();
    page.querySelectorAll = selector => selector === '.pv2-tab' ? tabs : [];
    vm.runInNewContext(source, {
        URL,
        window,
        document: {querySelector: () => page, createElement: tag => new Element(tag), addEventListener() {}},
        ResizeObserver: class { observe() {} },
        fetch: () => assert.fail('Filtering must not make network requests')
    });
    return {
        fields, clearButtons, form, tabs, location, empty, headers, historyWrites, nameLabel,
        focused: () => focusedField,
        clear: key => clearButtons[key].dispatchEvent(new Event('click')),
        search(name, cell = '') {
            fields.name.value = name;
            fields.cell.value = cell;
            fields.name.dispatchEvent(new Event('input'));
        },
        visible: () => stock.rows.filter(row => !row.hidden).map(row => Number(row.dataset.paperId)),
        sort: key => headers[key].firstElementChild.dispatchEvent(new Event('click')),
        openHistory(url) {
            location.href = url;
            window.dispatchEvent(new Event('popstate'));
        }
    };
}

test('old search URLs keep literal numeric tokens until a new name search', () => {
    const oldRoute = new URL('/searchPapers', route).href;
    const bookmark = oldRoute + '?name=300&sort=4';
    const view = preview('?name=300&sort=4', oldRoute);
    assert.deepEqual(view.visible(), [4]);
    assert.equal(view.nameLabel.textContent, 'Поиск по названию');
    assert.equal(new URL(view.tabs[0].href).searchParams.get('searchMode'), 'legacy');
    view.fields.cell.value = 'А-10';
    view.fields.cell.dispatchEvent(new Event('input'));
    assert.deepEqual(view.visible(), []);
    assert.equal(new URL(view.location.href).searchParams.has('searchMode'), false);
    view.search('300');
    assert.deepEqual(view.visible(), [2, 1]);
    assert.equal(new URL(view.location.href).searchParams.get('searchMode'), 'v2');
    assert.equal(new URL(view.tabs[0].href).searchParams.has('searchMode'), false);
    view.openHistory(bookmark);
    assert.deepEqual(view.visible(), [4]);
});

test('live input matches every text token and exact numeric density alongside the separate cell', () => {
    const view = preview();
    assert.deepEqual(view.visible(), [2, 3, 1, 4, 5, 6]);
    view.search('мел');
    assert.deepEqual(view.visible(), [2, 1, 4]);
    view.search('мел 300');
    assert.deepEqual(view.visible(), [2, 1]);
    view.search('300 МЁЛ', 'а-10');
    assert.deepEqual(view.visible(), [1]);
    view.search('100');
    assert.deepEqual(view.visible(), [3]);
    view.search('кал 100');
    assert.deepEqual(view.visible(), [3]);
    view.search('белый-маджестик 290');
    assert.deepEqual(view.visible(), [5]);
    view.search('мел 300', 'Б-1');
    assert.deepEqual(view.visible(), []);
    assert.equal(view.empty.hidden, false);
    view.search('');
    assert.deepEqual(view.visible(), [2, 3, 1, 4, 5, 6]);
    assert.equal(view.empty.hidden, true);
});

const orders = {
    cell: [[4, 2, 1, 3, 5, 6], [6, 5, 3, 1, 2, 4]],
    name: [[3, 5, 4, 2, 1, 6], [6, 1, 2, 4, 5, 3]],
    density: [[6, 3, 5, 2, 1, 4], [4, 2, 1, 5, 3, 6]],
    format: [[5, 6, 3, 4, 2, 1], [1, 2, 4, 3, 6, 5]],
    sheets: [[1, 2, 4, 6, 3, 5], [6, 4, 2, 1, 3, 5]],
    office: [[3, 1, 5, 2, 4, 6], [2, 4, 6, 3, 1, 5]]
};

for (const [key, [ascending, descending]] of Object.entries(orders)) {
    test(`sorts ${key} in both directions and exposes the active direction`, () => {
        const view = preview();
        const header = view.headers[key];
        assert.equal(header.firstElementChild.tagName, 'button');
        assert.equal(header.firstElementChild.type, 'button');
        view.sort(key);
        assert.deepEqual(view.visible(), ascending);
        assert.equal(header.getAttribute('aria-sort'), 'ascending');
        view.sort(key);
        assert.deepEqual(view.visible(), descending);
        assert.equal(header.getAttribute('aria-sort'), 'descending');
    });
}

test('sorting keeps the query and affects only the current results, including after editing the query', () => {
    const view = preview();
    view.search('мел 300', 'А-');
    const {href} = view.location;
    view.sort('sheets');
    assert.deepEqual(view.visible(), [1, 2]);
    assert.equal(view.location.href, href);
    assert.deepEqual([view.fields.name.value, view.fields.cell.value], ['мел 300', 'А-']);
    view.search('мел');
    assert.deepEqual(view.visible(), [1, 2, 4]);
    view.sort('density');
    assert.equal(view.headers.sheets.getAttribute('aria-sort'), null);
    assert.equal(view.headers.density.getAttribute('aria-sort'), 'ascending');
    assert.deepEqual(view.visible(), [2, 1, 4]);
});

test('restores saved filters, preserves branch and legacy sort, and updates all branch links', () => {
    const view = preview('?officeId=1&name=300+%D0%BC%D0%B5%D0%BB&sort=4');
    assert.deepEqual(view.visible(), [1]);
    assert.equal(view.fields.name.value, '300 мел');
    assert.equal(view.form.firstElementChild.tagName, 'svg');
    view.search('мел 300', 'А-10');
    const params = Object.fromEntries(new URL(view.location.href).searchParams);
    assert.deepEqual(params, {officeId: '1', sort: '4', name: 'мел 300', cell: 'А-10'});
    assert.deepEqual(view.tabs.map(tab => Object.fromEntries(new URL(tab.href).searchParams)), [
        {officeId: '1', sort: '4', name: 'мел 300', cell: 'А-10'},
        {officeId: '2', sort: '4', name: 'мел 300', cell: 'А-10'},
        {sort: '4', name: 'мел 300', cell: 'А-10'}
    ]);
    const saved = view.location.href;
    view.search('', '');
    assert.deepEqual(view.visible(), [3, 1, 5]);
    assert.equal(new URL(view.location.href).searchParams.has('cell'), false);
    view.openHistory(saved);
    assert.deepEqual(view.visible(), [1]);
    assert.equal(view.fields.cell.value, 'А-10');
    assert.equal(view.historyWrites.length, 2);
    const submit = new Event('submit', {cancelable: true});
    view.form.dispatchEvent(submit);
    assert.equal(submit.defaultPrevented, true);
});

test('clear buttons track each field independently, including when restoring history', () => {
    const view = preview('?name=%D0%BC%D0%B5%D0%BB');
    assert.equal(view.clearButtons.name.hidden, false);
    assert.equal(view.clearButtons.cell.hidden, true);
    assert.equal(view.fields.name.type, 'text');
    assert.equal(view.fields.name.getAttribute('role'), 'searchbox');
    view.search('', 'А-10');
    assert.equal(view.clearButtons.name.hidden, true);
    assert.equal(view.clearButtons.cell.hidden, false);
    view.openHistory(route);
    assert.equal(view.clearButtons.name.hidden, true);
    assert.equal(view.clearButtons.cell.hidden, true);
});

test('clearing one filter refreshes the rows and URL and returns focus without changing the other filter', () => {
    const view = preview('?officeId=2&name=%D0%BC%D0%B5%D0%BB&cell=%D0%90-2&sort=4');
    view.sort('sheets');
    view.sort('sheets');
    view.clear('name');
    assert.equal(view.focused(), view.fields.name);
    assert.equal(view.fields.name.value, '');
    assert.equal(view.fields.cell.value, 'А-2');
    assert.equal(view.clearButtons.name.hidden, true);
    assert.equal(view.clearButtons.cell.hidden, false);
    assert.deepEqual(view.visible(), [2]);
    assert.deepEqual(Object.fromEntries(new URL(view.location.href).searchParams),
        {officeId: '2', sort: '4', cell: 'А-2'});

    view.search('мел', 'А-2');
    view.clear('cell');
    assert.equal(view.focused(), view.fields.cell);
    assert.equal(view.fields.name.value, 'мел');
    assert.equal(view.fields.cell.value, '');
    assert.equal(view.clearButtons.name.hidden, false);
    assert.equal(view.clearButtons.cell.hidden, true);
    assert.equal(view.headers.sheets.getAttribute('aria-sort'), 'descending');
    assert.deepEqual(view.visible(), [4, 2]);
    assert.deepEqual(Object.fromEntries(new URL(view.location.href).searchParams),
        {officeId: '2', sort: '4', name: 'мел'});
    assert.deepEqual(view.tabs.map(tab => Object.fromEntries(new URL(tab.href).searchParams)), [
        {officeId: '1', sort: '4', name: 'мел'},
        {officeId: '2', sort: '4', name: 'мел'},
        {sort: '4', name: 'мел'}
    ]);
});
