const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");
const loadRequestFeedback = require("./requestFeedbackHarness.cjs");

// The DOM double only supports operations used by these scripts. HTML sinks are forbidden.
class Element {
    constructor(tag) {
        this.tag = tag;
        this.children = [];
        this.events = new Map();
        this.dataset = {};
        this.className = "";
        this.value = "";
        this.validity = {badInput: false};
        this.classList = {
            contains: name => this.className.split(" ").includes(name),
            add: name => {
                if (!this.classList.contains(name)) this.className = (this.className + " " + name).trim();
            },
            remove: name => {
                this.className = this.className.split(" ").filter(value => value !== name).join(" ");
            }
        };
    }

    append(...children) {
        for (const child of children) {
            if (child instanceof Element) child.parent = this;
            this.children.push(child);
        }
    }

    replaceChildren(...children) {
        this.children = [];
        this.append(...children);
    }

    set textContent(value) {
        this.replaceChildren(String(value));
    }
    get textContent() { return this.children.join(''); }

    after(element) {
        element.parent = this.parent;
        this.parent.children.splice(this.parent.children.indexOf(this) + 1, 0, element);
    }

    remove() {
        this.parent.children.splice(this.parent.children.indexOf(this), 1);
        this.parent = undefined;
    }

    querySelector(tag) {
        return this.children.find(child => child.tag === tag) ?? null;
    }

    addEventListener(name, handler) {
        this.events.set(name, handler);
    }

    dispatch(name) {
        return this.events.get(name)();
    }

    setCustomValidity(message) {
        this.validationMessage = message;
    }

    reportValidity() {
        this.reportedError = this.validationMessage;
    }

    set innerHTML(value) { assert.fail("innerHTML used"); }
    set outerHTML(value) { assert.fail("outerHTML used"); }
    insertAdjacentHTML() { assert.fail("insertAdjacentHTML used"); }
}

function runScript(file, nodes, fetch, browser = {}) {
    const errors = [];
    const source = fs.readFileSync(path.join(__dirname, "../../main/resources/static/js", file), "utf8");
    vm.runInContext(source, loadRequestFeedback({
        document: {
            querySelector: selector => nodes[selector] ?? null,
            getElementById: id => nodes[id],
            createElement: tag => new Element(tag)
        },
        navigator: {local: "ru-RU"},
        setInterval: () => {},
        fetch,
        ...browser,
        console: {error: error => errors.push(error)}
    }), {filename: file});
    return errors;
}

function response(data) {
    return new Response(JSON.stringify(data), {headers: {'Content-Type': 'application/json'}});
}

async function weatherWith(fetch) {
    const weather = new Element("div");
    const time = new Element("div");
    runScript("blocks.js", {".time": time, ".weather": weather}, fetch);
    await new Promise(resolve => setImmediate(resolve));
    assert.match(time.children[0], /^Сегодня:/);
    return weather;
}

const normalWeather = {
    temperature_2m: -3.5, relative_humidity_2m: 82, wind_speed_10m: 0, cloud_cover: 91
};
const html = '<img src=x onerror="alert(1)">';
const attributePayload = '1" autofocus onfocus="alert(1)';

test("weather keeps the text, line breaks, classes and hover behavior", async () => {
    const weather = await weatherWith(async () => response({current: normalWeather}));
    const [temperature, modal] = weather.children;
    assert.equal(temperature, ", -3.5°C");
    assert.equal(modal.tag, "div");
    assert.equal(modal.className, "modal-weather hidden position-absolute top-5 start-30");
    assert.deepEqual(modal.children.map(child => child.tag ?? child), [
        "Влажность: 82%", "br", "Ветер: 0 м/с", "br", "Облачность: 91%"
    ]);
    weather.dispatch("mouseover");
    assert.equal(modal.classList.contains("hidden"), false);
    weather.dispatch("mouseleave");
    assert.equal(modal.classList.contains("hidden"), true);
});

test("weather puts API strings in text nodes and uses placeholders for invalid fields", async () => {
    const weather = await weatherWith(async () => response({current: {
        temperature_2m: html, relative_humidity_2m: html, wind_speed_10m: {}, cloud_cover: null
    }}));
    assert.equal(weather.children[0], ", " + html + "°C");
    assert.deepEqual(weather.children[1].children.map(child => child.tag ?? child), [
        "Влажность: " + html + "%", "br", "Ветер: -- м/с", "br", "Облачность: --%"
    ]);
});

test("weather falls back on HTTP, network, JSON and response errors without disturbing the clock", async () => {
    for (const fetch of [
        async () => ({ok: false, status: 503}),
        async () => { throw new Error("network"); },
        async () => ({ok: true, json: async () => { throw new SyntaxError("JSON"); }}),
        async () => response({current: null})
    ]) {
        assert.deepEqual((await weatherWith(fetch)).children, [", погода недоступна"]);
    }
});

const plotterRow = {
    id: 42, diameter: 100, selfAdhesivePaper320x450ToSubstrate: 6,
    selfAdhesivePaper324x470ToSubstrate: -1, selfAdhesivePaper324x487ToSubstrate: 8,
    selfAdhesiveUPM320x450ToSubstrate: 0, paper320x450: 7, paper324x470: 8, paper324x487: 9
};

function plotter({admin = false, replies}) {
    const table = new Element("table");
    table.className = "table hidden";
    table.append(new Element("thead"));
    const diameter = new Element("input");
    diameter.value = "100";
    const calculate = new Element("button");
    const add = admin ? new Element("button") : null;
    const status = new Element("p");
    const actions = new Element("div");
    const requests = [];
    let reloads = 0;
    const persisted = [];
    const errors = runScript("calculator/plotterCircles.js", {
        ".result .table": table, ".diameter": diameter, ".calculate": calculate, ".add": add,
        plotterRequestStatus: status, plotterRequestActions: actions,
        'meta[name="_csrf"]': {content: "synthetic-test-token"},
        'meta[name="_csrf_header"]': {content: "X-CSRF-TOKEN"}
    }, async (url, options) => {
        requests.push({url, options});
        const reply = replies[requests.length - 1];
        if (reply instanceof Error) throw reply;
        return reply;
    }, {
        location: {reload() { reloads++; }},
        sessionStorage: {getItem: () => null, removeItem() {},
            setItem: (key, value) => persisted.push([key, JSON.parse(value)])}
    });
    return {table, diameter, calculate, add, requests, errors, status, actions, persisted, reloads: () => reloads};
}

function cellTexts(row) {
    return row.children.map(cell => cell.children[0]);
}

test("a calculation refusal after a save refusal retains the plotter edit draft on reload", async () => {
    const forbidden = () => new Response(null, {status: 403});
    const page = plotter({admin: true, replies: [
        response({before: null, result: plotterRow, after: null}), forbidden(), forbidden()
    ]});
    await page.add.dispatch("click");
    const editor = page.table.querySelector("tbody");
    editor.children[0].children[5].children[0].value = "12";
    await editor.children[1].children[0].children[0].dispatch("click");
    await page.calculate.dispatch("click");
    await page.actions.children[2].dispatch("click");
    assert.equal(page.reloads(), 1);
    const [[key, draft]] = page.persisted;
    assert.match(key, /^ape\.plotter\.edit:/);
    assert.equal(draft.diameter, "100");
    assert.equal(draft.values.paper320x450, "12");
    assert.equal(page.requests.filter(({options}) => options.method === "PUT").length, 1);
});

test("public plotter shows neighbours, exact-result classes and missing values without an admin button", async () => {
    const page = plotter({replies: [response({
        before: {...plotterRow, diameter: 90}, result: plotterRow, after: null
    })]});
    await page.calculate.dispatch("click");
    const [before, exact, after] = page.table.querySelector("tbody").children;
    assert.equal(page.add, null);
    assert.equal(page.table.classList.contains("hidden"), false);
    assert.equal(before.children[0].scope, "row");
    assert.deepEqual(cellTexts(before), ["90", "6", "--", "8", "0", "7", "8", "9"]);
    assert.deepEqual(cellTexts(exact), ["100", "6", "--", "8", "0", "7", "8", "9"]);
    assert.deepEqual(cellTexts(after), Array(8).fill("--"));
    assert.deepEqual(exact.children.map(cell => cell.className), [
        "bg-primary-subtle", "bg-info-subtle", "bg-info-subtle", "bg-info-subtle",
        "bg-warning-subtle", "bg-success-subtle", "bg-success-subtle", "bg-success-subtle"
    ]);
    const [{url, options}] = page.requests;
    assert.equal(url, "/api/plotterCirclesDiameter");
    assert.equal(options.method, "POST");
    assert.equal(options.headers["X-CSRF-TOKEN"], "synthetic-test-token");
    assert.equal(JSON.parse(options.body), "100");
    assert.deepEqual(page.errors, []);
});

test("plotter renders HTML-like API fields as text and rejects them in the editor", async () => {
    const data = {before: null, result: {...plotterRow, diameter: html, paper320x450: attributePayload}, after: null};
    const page = plotter({admin: true, replies: [response(data), response(data)]});
    await page.calculate.dispatch("click");
    const results = page.table.querySelector("tbody");
    const exact = results.children[1];
    assert.deepEqual(exact.children[0].children, [html]);
    assert.deepEqual(exact.children[5].children, [attributePayload]);
    await page.add.dispatch("click");
    assert.equal(page.table.querySelector("tbody"), results);
    assert.match(page.status.textContent, /Не удалось обработать данные плоттера/);
    assert.equal(page.requests.length, 2);
});

test("plotter rejects invalid input without a request and keeps results on HTTP or payload errors", async () => {
    const page = plotter({replies: [
        response({before: null, result: plotterRow, after: null}), new Response(null, {status: 503}),
        response({result: []})
    ]});
    page.diameter.value = attributePayload;
    await page.calculate.dispatch("click");
    assert.equal(page.requests.length, 0);
    assert.ok(page.diameter.reportedError);
    page.diameter.value = "100";
    await page.calculate.dispatch("click");
    const results = page.table.querySelector("tbody");
    await page.calculate.dispatch("click");
    assert.match(page.status.textContent, /Сервер не смог/);
    await page.calculate.dispatch("click");
    assert.equal(page.table.querySelector("tbody"), results);
    assert.match(page.status.textContent, /Не удалось обработать/);
});

for (const existing of [plotterRow, null]) {
    test("plotter editor saves " + (existing ? "an existing" : "a new") + " row and keeps blank values as -1", async () => {
        const page = plotter({admin: true, replies: [
            response({before: null, result: existing, after: null}), new Response(null, {status: 403}), response({})
        ]});
        await page.add.dispatch("click");
        const body = page.table.querySelector("tbody");
        const [row, actions] = body.children;
        const [diameter, first, blank] = row.children.map(cell => cell.children[0]);
        const save = actions.children[0].children[0];
        assert.equal(diameter.value, "100");
        assert.equal(diameter.disabled, true);
        assert.equal(first.value, existing ? "6" : "");
        assert.equal(blank.value, "");
        first.value = "11";
        await save.dispatch("click");
        assert.equal(page.table.querySelector("tbody"), body);
        assert.equal(save.disabled, false);
        assert.equal(first.value, "11");
        assert.equal(page.requests.length, 2);
        assert.match(page.status.textContent, /недостаточно прав/);
        await save.dispatch("click");
        const {url, options} = page.requests[2];
        const update = JSON.parse(options.body);
        assert.equal(url, "/api/plotterCircles");
        assert.equal(options.method, "PUT");
        assert.equal(options.headers["X-CSRF-TOKEN"], "synthetic-test-token");
        assert.equal(update.id, existing?.id);
        assert.equal(update.diameter, "100");
        assert.equal(update.selfAdhesivePaper320x450ToSubstrate, "11");
        assert.equal(update.selfAdhesivePaper324x470ToSubstrate, -1);
        assert.equal(page.table.querySelector("tbody"), null);
        assert.equal(page.table.classList.contains("hidden"), true);
    });
}

test("an ambiguous plotter save preserves input and requires a fresh editor load before a new write", async () => {
    const data = {before: null, result: plotterRow, after: null};
    const page = plotter({admin: true, replies: [response(data), new TypeError('offline'), response(data)]});
    await page.add.dispatch("click");
    const editor = page.table.querySelector("tbody");
    const first = editor.children[0].children[1].children[0];
    const save = editor.children[1].children[0].children[0];
    first.value = '11';
    await save.dispatch("click");
    await save.dispatch("click");
    assert.equal(page.requests.length, 2);
    assert.equal(first.value, '11');
    assert.equal(save.disabled, true);
    assert.match(page.status.textContent, /Результат сохранения неизвестен/);
    await page.add.dispatch("click");
    const restored = page.table.querySelector("tbody");
    assert.equal(restored.children[0].children[1].children[0].value, '11');
    assert.match(page.status.textContent, /Черновик восстановлен/);
    assert.deepEqual(page.requests.map(request => request.url),
        ["/api/plotterCirclesDiameter", "/api/plotterCircles", "/api/plotterCirclesDiameter"]);
});
