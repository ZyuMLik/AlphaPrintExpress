const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");
const loadRequestFeedback = require("./requestFeedbackHarness.cjs");

const script = fs.readFileSync(
    path.join(__dirname, "../../main/resources/static/js/calculator/calculatorPrices.js"), "utf8"
);

// Only the DOM operations used by the result renderer. HTML sinks fail the test.
class Element {
    constructor(tag) {
        this.tag = tag;
        this.children = [];
    }
    append(...children) {
        this.children.push(...children);
    }
    replaceChildren(...children) {
        this.children = children;
    }
    set innerHTML(value) {
        assert.fail("Result rendering used innerHTML");
    }
}

async function calculate(form, response, selectedOptions = {}, statusCode = 200, formIsValid = true) {
    const price = new Element("div");
    const summary = new Element("div");
    const message = new Element("p");
    const actions = new Element("div");
    const fields = Object.fromEntries(Object.entries(form).map(([name, value]) => [name, {value}]));
    for (const name of ["cutting", "roundingCorners", "Cutting a hole on the badge"]) {
        fields[name] = {checked: Object.hasOwn(selectedOptions, name), value: selectedOptions[name]};
    }
    let click;
    fields.result = {
        form: {
            querySelectorAll: () => [],
            checkValidity: () => formIsValid,
            reportValidity: () => formIsValid
        },
        addEventListener: (event, handler) => {
            assert.equal(event, "click");
            click = handler;
        }
    };
    const errors = [];
    const requests = [];
    vm.runInContext(script, loadRequestFeedback({
        document: {
            querySelector: selector => ({
                ".price-result": price,
                ".cutting-result": summary,
                'meta[name="_csrf"]': {content: "synthetic-test-token"},
                'meta[name="_csrf_header"]': {content: "X-CSRF-TOKEN"}
            })[selector],
            getElementById: id => ({calculatorRequestStatus: message, calculatorRequestActions: actions})[id] ?? fields[id],
            createElement: tag => Object.assign(new Element(tag), tag === 'button' ? {addEventListener() {}} : {})
        },
        fetch: async (url, options) => {
            requests.push({url, options});
            return new Response(JSON.stringify(response), {status: statusCode, headers: {'Content-Type': 'application/json'}});
        },
        console: {error: error => errors.push(error)}
    }));
    let prevented = false;
    click({preventDefault: () => { prevented = true; }});
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(prevented, true);
    assert.deepEqual(errors, []);
    assert.equal(requests.length, 1);
    const [request] = requests;
    assert.equal(request.url, "api/calculatorPricesResult");
    assert.equal(request.options.method, "POST");
    assert.equal(request.options.headers["X-CSRF-TOKEN"], "synthetic-test-token");
    assert.equal(request.options.headers["Content-Type"], "application/json");
    return {price, summary, fields, message, actions, body: JSON.parse(request.options.body)};
}

const standardForm = {
    priceType: "general", widthProduct: "210", heightProduct: "297", chroma: "4+0",
    quantityOfProduct: "4", namePaper: "Мелованная бумага", density: "290", widthPaper: "324",
    heightPaper: "487", cutMarksDistance: "3", multiplicationFactorForLongSheets: "2",
    nameLamination: "Без ламинации", microns: "28", bendingQuantity: "0", foldingQuantity: "0",
    perforationQuantity: "0", drillingQuantity: "0"
};
const standardResponse = {
    cuttingResult: "2", quantityOfSheets: "2", price: "30,00", pricePerProduct: "7,50",
    density: "300", microns: "32"
};

test("renders form and response values as text, with trusted formatting elements", async () => {
    const paper = "<img src=x onerror=alert(1)>";
    const lamination = "<svg onload=alert(2)>";
    const chroma = "<b>4+0</b>";
    const finish = "<script>alert(3)</script>";
    const price = "<em>30,00</em>";
    const result = await calculate(
        {...standardForm, namePaper: paper, nameLamination: lamination, chroma, bendingQuantity: "2"},
        {...standardResponse, price},
        {cutting: finish, roundingCorners: "СКРУГЛЕНИЕ", "Cutting a hole on the badge": "ВЫРУБКА"}
    );

    assert.deepEqual(result.price.children.map(node => node.tag), ["p"]);
    assert.deepEqual(result.price.children[0].children, [
        "На листе 324х487 мм помещается 2 шт", new Element("br"),
        "Листов на тираж потребуется - 2 л", new Element("br"),
        "Стоимость тиража - " + price + " руб", new Element("br"),
        "Стоимость одного изделия - 7,50 руб"
    ]);
    assert.deepEqual(result.summary.children.map(node => node.tag), ["b"]);
    assert.deepEqual(result.summary.children[0].children, [
        `210х297 мм, ${chroma}, ${paper} 300 г,`, new Element("br"),
        `ламинация ${lamination} 32мкн,`, new Element("br"),
        "2 биг.,", new Element("br"), "скругление, вырубка, " + finish
    ]);
    assert.equal(result.body.namePaper, paper);
    assert.equal(result.body.nameLamination, lamination);
    assert.deepEqual(result.body.postPrintingProcessing, [finish, "СКРУГЛЕНИЕ", "ВЫРУБКА"]);
    assert.equal(result.fields.density.value, "300");
    assert.equal(result.fields.microns.value, "32");
});

test("leaves the usual summary without lamination or finishing lines", async () => {
    const {summary, body} = await calculate(standardForm, standardResponse);
    assert.deepEqual(summary.children[0].children, [
        "210х297 мм, 4+0, Мелованная бумага 300 г,", new Element("br")
    ]);
    assert.deepEqual(body.postPrintingProcessing, []);
});

test("403 preserves the price form, offers recovery and does not repeat the calculation", async () => {
    const {price, fields, message, actions} = await calculate(standardForm, {}, {}, 403);
    assert.equal(fields.density.value, standardForm.density);
    assert.equal(fields.namePaper.value, standardForm.namePaper);
    assert.equal(fields.result.disabled, false);
    assert.deepEqual(price.children, []);
    assert.match(message.textContent, /недостаточно прав.*токен/);
    assert.equal(actions.children[0].target, '_blank');
});

test("price click sends out-of-range and fractional values despite an invalid form", async () => {
    const invalidFields = {
        widthProduct: "0", heightProduct: "", widthPaper: "325",
        quantityOfProduct: "-2.5", bendingQuantity: "-1"
    };
    const {body} = await calculate({...standardForm, ...invalidFields}, standardResponse, {}, 200, false);

    for (const [name, value] of Object.entries(invalidFields)) {
        assert.equal(body[name], value);
    }
});
