import test from 'node:test';
import assert from 'node:assert/strict';
import {createCalculation} from '../../main/resources/static/js/calculator/v2/calculation.mjs';
import {createCalculationClient} from '../../main/resources/static/js/calculator/v2/calculation-client.mjs';
import {attachCalculationResult, formatMass, money} from '../../main/resources/static/js/calculator/v2/calculation-result.mjs';

const dimensions = {width: '210', height: '297'};
const command = {productMm: dimensions, quantity: 2, chroma: '0+0', priceBasis: 'PRODUCTION', mode: 'STANDARD'};
const layout = {
    columns: 100000001, rows: 100000001, requiredSheets: 1, capacity: '10000000200000001',
    coordinates: 'PHYSICAL_SHEET', productOrientation: 'ROTATED_90', feedOrientation: 'AS_GIVEN',
    firstProductXMm: '0', firstProductYMm: '0', columnStepMm: '0.000001', rowStepMm: '0.000001'
};
const notice = {code: 'MISSING_RATE', message: '<img src=x onerror=alert(1)>', level: 'ERROR', parameters: {}};
const productionPrice = {status: 'AVAILABLE', diagnostics: [], details: {
    longSheetMultiplier: '1', paperRubles: '0', printingRubles: '0', laminationRubles: '0',
    finishingRubles: {CUTTING: '0'}, rawTotalRubles: '0.00', pricePerProductRubles: '0', totalRubles: '0'
}};
const unpriced = {status: 'UNAVAILABLE', diagnostics: [notice]};
const fixture = {
    order: {status: 'CALCULATED', currency: 'RUB', massUnit: 'G', lengthUnit: 'MM', quantity: 2, chroma: '0+0',
        productMm: dimensions, sheetMm: {width: '324', height: '487'}, intervalMm: '3', sheetSource: 'AUTOMATIC', intervalSource: 'AUTOMATIC'},
    production: {basis: 'PRODUCTION', status: 'PLANNED', layout, price: productionPrice, diagnostics: []},
    commercial: {basis: 'COMMERCIAL', status: 'NOT_APPLICABLE', price: {status: 'UNAVAILABLE', diagnostics: []}, diagnostics: []},
    selection: {requestedBasis: 'PRODUCTION', productionSelectable: true, commercialSelectable: false, selectedTotalRubles: '0'},
    mass: {paper: {status: 'CONFIRMED', grams: '37.422', reasons: []}, laminate: {status: 'NOT_APPLICABLE', reasons: []},
        total: {status: 'CONFIRMED', grams: '37.422', reasons: []}, diagnostics: []},
    diagnostics: []
};
const json = (value, status = 200) =>
    new Response(JSON.stringify(value), {status, headers: {'Content-Type': 'application/json'}});
const signal = () => new AbortController().signal;
const context = {accountId: null, csrfHeader: 'X-CSRF-TOKEN', csrfToken: 'session-value'};
const client = fetchResponse => createCalculationClient({
    url: '/api/calculator/v2/calculate', sessionUrl: '/api/session-context',
    csrfHeader: 'X-CSRF-TOKEN', csrfToken: 'initial-value', fetchResponse
});
const deferred = () => Promise.withResolvers();

function lifecycle(fetchResponse) {
    const states = [];
    let reloads = 0;
    const calculation = createCalculation(client(fetchResponse), state => states.push(state), () => reloads++);
    return {calculation, states, current: () => states.at(-1), reloads: () => reloads};
}
const submit = (calculation, revision, input = command) => calculation.update({command: input, revision});

test('the readiness cue is offered once per order and once after a result becomes stale', async () => {
    const response = deferred();
    const cue = [];
    const calculation = createCalculation(client(() => response.promise), () => {}, () => {},
        ready => cue.push(ready));
    calculation.update(null);
    assert.ok(!cue.includes(true));

    submit(calculation, 1);
    submit(calculation, 2, {...command, quantity: 3});
    assert.deepEqual(cue, [true]);
    calculation.update(null);
    assert.equal(cue.at(-1), false);
    submit(calculation, 3);
    assert.equal(cue.filter(Boolean).length, 1);

    const pending = calculation.submit();
    assert.equal(cue.at(-1), false);
    response.resolve(json(fixture));
    await pending;
    assert.equal(cue.at(-1), false);

    calculation.update(null);
    submit(calculation, 4);
    submit(calculation, 5, {...command, quantity: 4});
    assert.equal(cue.at(-1), true);
    assert.equal(cue.filter(Boolean).length, 2);
});

test('one POST for a ready revision in flight, no initialization POST or POST without a command', async () => {
    const response = deferred();
    let calls = 0;
    const {calculation, current} = lifecycle((url, options) => {
        calls++;
        assert.equal(url, '/api/calculator/v2/calculate');
        assert.equal(options.method, 'POST');
        assert.equal(options.headers['X-CSRF-TOKEN'], 'initial-value');
        assert.equal(options.headers['Content-Type'], 'application/json');
        assert.equal(options.cache, 'no-store');
        assert.deepEqual(JSON.parse(options.body), command);
        return response.promise;
    });
    await calculation.submit();
    submit(calculation, 1);
    assert.equal(calls, 0);
    const first = calculation.submit();
    await calculation.submit();
    await calculation.submit();
    assert.equal(calls, 1);
    assert.equal(current().phase, 'pending');
    response.resolve(json(fixture));
    await first;
    assert.equal(current().phase, 'result');
});

test('reset and changes to readiness invalidate responses even if a transport ignores abort', async t => {
    for (const reason of ['reset', 'paper', 'lamination', 'priceList', 'technology']) {
        await t.test(reason, async () => {
            const response = deferred();
            const {calculation, current} = lifecycle(() => response.promise);
            submit(calculation, 1);
            const first = calculation.submit();
            calculation.update(null, reason === 'reset');
            response.resolve(json(fixture));
            await first;
            assert.equal(current().phase, reason === 'reset' ? 'idle' : 'stale');
        });
    }
});

test('returning to the same parameters cannot revive an earlier result or error', async t => {
    for (const oldError of [false, true]) {
        await t.test(oldError ? 'late network error' : 'late success', async () => {
            const old = deferred();
            const next = deferred();
            let calls = 0;
            const {calculation, current} = lifecycle(() => ++calls === 1 ? old.promise : next.promise);
            submit(calculation, 1);
            const first = calculation.submit();
            submit(calculation, 2, {...command, quantity: 3});
            submit(calculation, 3);
            const second = calculation.submit();
            const fresh = {...fixture, diagnostics: [notice]};
            next.resolve(json(fresh));
            await second;
            if (oldError) old.reject(new TypeError());
            else old.resolve(json(fixture));
            await first;
            assert.deepEqual(current(), {phase: 'result', response: fresh});
            submit(calculation, 4, {...command, quantity: 4});
            assert.deepEqual(current(), {phase: 'stale'});
        });
    }
});

test('CSRF marker refreshes session once and revalidates capabilities, then waits for user retry', async () => {
    const calls = [];
    const {calculation, current, reloads} = lifecycle((url, options) => {
        calls.push([url, options]);
        if (calls.length === 1) return new Response(null, {status: 403, headers: {'X-APE-Request-Error': 'csrf'}});
        if (calls.length === 2) return json(context);
        return json(fixture);
    });
    submit(calculation, 1);
    await calculation.submit();
    assert.equal(current().phase, 'session');
    assert.equal(reloads(), 1);
    assert.equal(calls.length, 2);
    assert.equal(calls[1][0], '/api/session-context');
    assert.equal(calls[1][1].method, undefined);
    assert.equal(calls[1][1].headers['X-CSRF-TOKEN'], undefined);
    calculation.update(null);
    await calculation.submit();
    assert.equal(calls.length, 2);
    submit(calculation, 2);
    await calculation.submit();
    assert.equal(current().phase, 'result');
    assert.equal(calls[2][1].headers['X-CSRF-TOKEN'], 'session-value');
    assert.deepEqual(JSON.parse(calls[2][1].body), command);
});

test('failed CSRF recovery and a revoked session do not use a stale request to reload capabilities', async () => {
    const csrf = () => new Response(null, {status: 403, headers: {'X-APE-Request-Error': 'csrf'}});
    const problem = lifecycle(url => url.endsWith('session-context') ? json({}) : csrf());
    submit(problem.calculation, 1);
    await problem.calculation.submit();
    assert.equal(problem.current().error.kind, 'session');
    assert.equal(problem.reloads(), 0);

    const waiting = deferred();
    const refreshing = deferred();
    const invalidated = lifecycle(url => {
        if (!url.endsWith('session-context')) return csrf();
        refreshing.resolve();
        return waiting.promise;
    });
    submit(invalidated.calculation, 1);
    const first = invalidated.calculation.submit();
    await refreshing.promise;
    invalidated.calculation.update(null, true);
    waiting.resolve(json(context));
    await first;
    assert.equal(invalidated.current().phase, 'idle');
    assert.equal(invalidated.reloads(), 0);
});

test('application ACCESS_DENIED stays distinct and a network failure can be retried', async () => {
    let calls = 0;
    const {calculation, current, reloads} = lifecycle(() => {
        calls++;
        if (calls === 1) return json({code: 'ACCESS_DENIED', status: 403, diagnostics: [notice]}, 403);
        if (calls === 2) throw new TypeError('network');
        return json(fixture);
    });
    submit(calculation, 1);
    await calculation.submit();
    assert.equal(current().error.kind, 'access');
    assert.equal(reloads(), 0);
    assert.equal(calls, 1);
    await calculation.submit();
    assert.equal(current().error.kind, 'network');
    await calculation.submit();
    assert.equal(current().phase, 'result');
});

test('reject invalid response shapes, numbers in place of exact strings, HTML and damaged JSON', async () => {
    for (const body of [null, {}, {...fixture, production: {...fixture.production, layout: {...layout, capacity: 27}}},
        {...fixture, selection: {...fixture.selection, selectedTotalRubles: 0}},
        {...fixture, commercial: {...fixture.commercial, price: productionPrice}},
        {...fixture, order: {...fixture.order, quantity: 3}}]) {
        await assert.rejects(client(() => json(body)).calculate(command, signal()), {kind: 'response'});
    }
    for (const response of [new Response('<html>'), new Response('{', {headers: {'Content-Type': 'application/json'}})]) {
        await assert.rejects(client(() => response).calculate(command, signal()), {kind: 'response'});
    }
    for (const status of [400, 413, 415, 422, 429, 500, 503]) {
        await assert.rejects(client(() => json({status, code: 'ERROR', diagnostics: [notice]}, status))
            .calculate(command, signal()), {kind: 'http', status});
    }
});

test('compare exact product dimensions in plain and exponent notation', async () => {
    const pairs = [
        ['210', '210.00'],
        ['2.10e+2', '210'],
        ['0.0000000000000000000000000000000000000000000000000000000000000001', '0.' + '0'.repeat(63) + '10'],
        ['1e64', '1' + '0'.repeat(64)],
        ['210.0000000000000000001', '210.00000000000000000010']
    ];
    for (const [sent, received] of pairs) {
        const input = {...command, productMm: {width: sent, height: '2.97e2'}};
        const response = {...fixture, order: {...fixture.order, productMm: {width: received, height: '297.00'}}};
        assert.deepEqual(await client(() => json(response)).calculate(input, signal()), response);
    }
});

test('reject either mismatched axis, sheet dimensions, rotated product dimensions and sub-Number differences', async () => {
    for (const productMm of [{width: '211', height: '297'}, {width: '210', height: '298'},
        fixture.order.sheetMm, {width: '297', height: '210'}, {width: '210.0000000000000000001', height: '297'},
        {width: '-210', height: '297'}]) {
        const response = {...fixture, order: {...fixture.order, productMm}};
        await assert.rejects(client(() => json(response)).calculate(command, signal()), {kind: 'response'});
    }
});

test('a size mismatch publishes an error and retry sends the same unmodified order', async () => {
    const commands = [];
    const wrong = {...fixture, order: {...fixture.order, productMm: {...dimensions, width: '211'}}};
    const {calculation, current} = lifecycle((url, options) => {
        commands.push(JSON.parse(options.body));
        return json(commands.length === 1 ? wrong : fixture);
    });
    submit(calculation, 1);
    await calculation.submit();
    assert.equal(current().phase, 'error');
    assert.equal(current().error.kind, 'response');
    assert.equal(current().response, undefined);
    await calculation.submit();
    assert.deepEqual(current(), {phase: 'result', response: fixture});
    assert.deepEqual(commands, [command, command]);
});

class Element {
    constructor(tag, ownerDocument) {
        this.tagName = tag;
        this.ownerDocument = ownerDocument;
        this.attributes = new Map();
        this.children = [];
        this.parentElement = {hidden: false};
        this.classList = {toggle() {}};
    }
    set innerHTML(_) { throw Error('unsafe HTML'); }
    setAttribute(name, value) { this.attributes.set(name, String(value)); }
    addEventListener(name, callback) {
        this.listeners ??= new Map();
        this.listeners.set(name, callback);
    }
    click() {
        if (!this.disabled) this.listeners?.get('click')?.();
    }
    toggleAttribute(name, active) {
        if (active) this.setAttribute(name, '');
        else this.attributes.delete(name);
    }
    append(...children) { this.children.push(...children); }
    replaceChildren(...children) { this.children = children; }
    querySelector(selector) {
        this.elements ??= new Map();
        if (!this.elements.has(selector)) this.elements.set(selector, new Element(selector, this.ownerDocument));
        return this.elements.get(selector);
    }
}

test('render exact zero, precision, estimated and partial mass without inserting server HTML', async () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root);
    render({phase: 'result', response: fixture});
    assert.equal(byId('total').textContent, '0,00 ₽');
    assert.equal(byId('spec-capacity').textContent, '10\u00a0000\u00a0000\u00a0200\u00a0000\u00a0001');
    assert.equal(byId('mass').textContent, '37,42\u00a0г');
    const partial = {...fixture, production: {...fixture.production, price: unpriced},
        selection: {...fixture.selection, productionSelectable: false, selectedTotalRubles: null},
        mass: {...fixture.mass, total: {status: 'ESTIMATED', grams: '37.422', reasons: []}}};
    const verified = await client(() => json(partial)).calculate(command, signal());
    render({phase: 'result', response: verified});
    assert.equal(byId('result-status').textContent, 'Частичный результат. Тираж 2 шт.');
    assert.equal(byId('total').textContent, '—');
    assert.equal(byId('spec-capacity').textContent, '10\u00a0000\u00a0000\u00a0200\u00a0000\u00a0001');
    assert.equal(byId('mass').textContent, '37,42\u00a0г (оценка)');
    assert.deepEqual(byId('result-diagnostics').children.map(node => node.textContent), [notice.message]);
    render({phase: 'stale'});
    assert.equal(byId('spec-capacity').textContent, '—');
    assert.equal(byId('total').textContent, '—');
});

test('Standard and Pro share response validation and mode changes or reset retire pending responses', async () => {
    const stale = deferred();
    const reset = deferred();
    const responses = [stale.promise, json(fixture), reset.promise];
    const calls = [];
    const {calculation, current} = lifecycle((url, options) => {
        calls.push({command: JSON.parse(options.body), signal: options.signal});
        return responses.shift();
    });
    const pro = {...command, mode: 'PRO', sheetMm: {width: '320', height: '450'}, intervalMm: '0'};
    submit(calculation, 1, pro);
    const old = calculation.submit();
    submit(calculation, 2, command);
    assert.ok(calls[0].signal.aborted);
    await calculation.submit();
    stale.resolve(json({...fixture, diagnostics: [notice]}));
    await old;
    assert.deepEqual(current(), {phase: 'result', response: fixture});

    submit(calculation, 3, pro);
    const pending = calculation.submit();
    calculation.update(null, true);
    assert.ok(calls[2].signal.aborted);
    reset.resolve(json(fixture));
    await pending;
    assert.equal(current().phase, 'idle');
    assert.deepEqual(calls.map(call => call.command), [pro, command, pro]);

    const mismatched = {...fixture, order: {...fixture.order, productMm: {width: '210.000000000000001', height: '297'}}};
    await assert.rejects(client(() => json(mismatched)).calculate(pro, signal()), {kind: 'response'});
});

test('validate Pro sheet and interval sources and compare manual values exactly', async t => {
    const pro = {...command, mode: 'PRO'};
    const sheetMm = {width: '324.00', height: '6.50e2'};
    const manual = {...pro, sheetMm, intervalMm: '0.00'};
    const order = {...fixture.order, sheetMm: {width: '324', height: '650.000'}, intervalMm: '0',
        sheetSource: 'MANUAL', intervalSource: 'MANUAL'};
    const calculate = (input, responseOrder) =>
        client(() => json({...fixture, order: responseOrder})).calculate(input, signal());

    await t.test('equivalent manual values, including zero, and automatic Standard and Pro are accepted', async () => {
        for (const [input, acceptedOrder] of [[manual, order], [pro, fixture.order], [command, fixture.order],
            [{...manual, intervalMm: '2.500000000000000001'}, {...order, intervalMm: '2.5000000000000000010'}]]) {
            assert.deepEqual((await calculate(input, acceptedOrder)).order, acceptedOrder);
        }
    });
    for (const [name, input, returned] of [
        ['manual sheet replaced by automatic 324×487', manual,
            {...order, sheetSource: 'AUTOMATIC', sheetMm: fixture.order.sheetMm}],
        ['manual sheet reported as automatic despite matching values', manual, {...order, sheetSource: 'AUTOMATIC'}],
        ['automatic sheet reported as manual', pro, {...fixture.order, sheetSource: 'MANUAL'}],
        ['automatic Standard sheet reported as manual', command, {...fixture.order, sheetSource: 'MANUAL'}],
        ['manual sheet axes swapped', manual, {...order, sheetMm: {width: '650', height: '324'}}],
        ['manual sheet height changed below Number precision', manual,
            {...order, sheetMm: {...order.sheetMm, height: '650.000000000000000001'}}],
        ['zero interval replaced by 3 mm', manual, {...order, intervalMm: '3'}],
        ['manual interval reported as automatic', manual, {...order, intervalSource: 'AUTOMATIC'}],
        ['automatic interval reported as manual', pro, {...fixture.order, intervalSource: 'MANUAL'}],
        ['manual interval changed below Number precision', {...manual, intervalMm: '2.500000000000000001'},
            {...order, intervalMm: '2.500000000000000002'}]
    ]) {
        await t.test(name, async () => {
            await assert.rejects(calculate(input, returned), {kind: 'technologyMismatch'});
        });
    }
});

test('check manual orientation and roll width in the applicable planned branches and accept partial Pro results', async () => {
    const input = {...command, mode: 'PRO',
        lamination: {kind: 'ORDINARY', surface: 'MATTE', thicknessMicrons: 125},
        overrides: {productOrientation: 'ROTATED_90', rollWidthMm: '330.00', longSheetMultiplier: '1.75'}};
    const roll = width => ({rollWidthMm: width, feedOrientation: 'AS_GIVEN',
        coverageBand: width === '330.0' ? {axis: 'X', startMm: '0', widthMm: '324'}
            : {axis: 'X', startMm: '9.5', widthMm: '305'}});
    const assumption = {code: 'COMMERCIAL_ASSUMPTION', message: 'Условный рулон', level: 'WARNING',
        parameters: {ASSUMED_WIDTH_MM: '330.0', ACTUAL_WIDTH_MM: '305'}};
    const full = {...fixture, production: {...fixture.production, lamination: roll('305')},
        commercial: {...fixture.production, basis: 'COMMERCIAL', lamination: roll('330.0')},
        diagnostics: [assumption]};
    const noPlan = {status: 'NO_PLAN', price: unpriced, diagnostics: []};
    const unselected = {...full.selection, productionSelectable: false, selectedTotalRubles: null};
    const calculate = (response, cmd = input) => client(() => json(response)).calculate(cmd, signal());

    // A short sheet can legitimately report an applied coefficient of 1 after a request for 1.75.
    assert.deepEqual(await calculate(full), full);

    const physicalOnly = {...full, commercial: fixture.commercial, diagnostics: []};
    assert.deepEqual(await calculate(physicalOnly, {...input, overrides: {...input.overrides, rollWidthMm: '305.00'}}),
        physicalOnly);
    await assert.rejects(calculate(physicalOnly), {kind: 'technologyMismatch'});
    await assert.rejects(calculate({...physicalOnly, diagnostics: [assumption]}), {kind: 'technologyMismatch'});
    for (const branch of ['production', 'commercial']) {
        await assert.rejects(calculate({...full, [branch]: {...full[branch],
            layout: {...layout, productOrientation: 'AS_GIVEN'}}}), {kind: 'technologyMismatch'});
    }
    await assert.rejects(calculate({...full, commercial: {...full.commercial, lamination: roll('305')}}),
        {kind: 'technologyMismatch'});

    const partial = {...full, production: {...full.production, price: unpriced},
        commercial: {...noPlan, basis: 'COMMERCIAL'}, selection: unselected};
    assert.deepEqual(await calculate(partial), partial);
    await assert.rejects(calculate({...partial, diagnostics: [{...assumption, parameters: {ASSUMED_WIDTH_MM: '305'}}]}),
        {kind: 'technologyMismatch'});
    const withoutPlans = {...partial, production: {...noPlan, basis: 'PRODUCTION'}, diagnostics: []};
    assert.deepEqual(await calculate(withoutPlans), withoutPlans);
});

test('a Pro technology mismatch clears price, keeps the command and allows an explicit retry', async () => {
    const pro = {...command, mode: 'PRO', sheetMm: {width: '324', height: '650'}, intervalMm: '0'};
    const correct = {...fixture, order: {...fixture.order, sheetMm: pro.sheetMm, intervalMm: '0',
        sheetSource: 'MANUAL', intervalSource: 'MANUAL'}};
    const commands = [];
    const {calculation, current} = lifecycle((url, options) => {
        commands.push(JSON.parse(options.body));
        return json(commands.length === 2 ? fixture : correct);
    });
    submit(calculation, 1, pro);
    await calculation.submit();
    assert.equal(current().phase, 'result');
    await calculation.submit();
    assert.equal(current().phase, 'error');
    assert.equal(current().error.kind, 'technologyMismatch');
    assert.equal(calculation.currentResponse(), undefined);
    assert.deepEqual(commands, [pro, pro]);
    await calculation.submit();
    assert.deepEqual(current(), {phase: 'result', response: correct});
    assert.deepEqual(commands, [pro, pro, pro]);
});

const ordinaryRoll = {kind: 'ORDINARY', surface: 'MATTE', thicknessMicrons: 125};
const rollCommand = {...command, lamination: ordinaryRoll};
const rollQuote = {
    ...fixture,
    production: {...fixture.production, lamination: {feedOrientation: 'AS_GIVEN', rollWidthMm: '305',
        coverageBand: {axis: 'X', startMm: '9.5', widthMm: '305'}}},
    commercial: {...fixture.production, basis: 'COMMERCIAL', lamination: {feedOrientation: 'AS_GIVEN', rollWidthMm: '330',
        coverageBand: {axis: 'X', startMm: '0', widthMm: '324'}}},
    diagnostics: [{code: 'COMMERCIAL_ASSUMPTION', message: 'Условный рулон', level: 'WARNING',
        parameters: {ASSUMED_WIDTH_MM: '330', ACTUAL_WIDTH_MM: '305'}}],
    mass: {...fixture.mass, laminate: {status: 'ESTIMATED', grams: '14.85', reasons: []}}
};

test('reconcile both roll widths and the physical coverage band in Standard and Pro', async t => {
    const autoPro = {...rollCommand, mode: 'PRO'};
    const manualPro = {...autoPro, overrides: {rollWidthMm: '330.00'}};
    const check = (input, response) => client(() => json(response)).calculate(input, signal());
    for (const input of [rollCommand, autoPro, manualPro]) {
        assert.deepEqual(await check(input, rollQuote), rollQuote);
    }

    const equivalent = structuredClone(rollQuote);
    equivalent.production.lamination.rollWidthMm = '305.00';
    equivalent.production.lamination.coverageBand = {axis: 'X', startMm: '9.500', widthMm: '305.000'};
    equivalent.commercial.lamination.rollWidthMm = '330.0';
    equivalent.diagnostics[0].parameters.ASSUMED_WIDTH_MM = '330.00';
    assert.deepEqual(await check(manualPro, equivalent), equivalent);

    const rotated = structuredClone(rollQuote);
    rotated.production.lamination = {feedOrientation: 'ROTATED_90', rollWidthMm: '305',
        coverageBand: {axis: 'Y', startMm: '91', widthMm: '305'}};
    assert.deepEqual(await check(rollCommand, rotated), rotated);

    for (const [label, change] of [
        ['changed actual roll with otherwise valid band', response => {
            response.production.lamination.rollWidthMm = '304';
            response.production.lamination.coverageBand = {axis: 'X', startMm: '10', widthMm: '304'};
        }],
        ['changed commercial roll with otherwise valid band', response => { response.commercial.lamination.rollWidthMm = '331'; }],
        ['wrong actual diagnostic width', response => { response.diagnostics[0].parameters.ACTUAL_WIDTH_MM = '330'; }],
        ['wrong assumed diagnostic width below Number precision', response => {
            response.diagnostics[0].parameters.ASSUMED_WIDTH_MM = '330.000000000000000001';
        }],
        ['missing production lamination', response => { delete response.production.lamination; }],
        ['missing commercial lamination', response => { response.commercial.lamination = null; }],
        ['wrong band axis', response => { response.commercial.lamination.coverageBand.axis = 'Y'; }],
        ['offset difference below Number precision', response => {
            response.production.lamination.coverageBand.startMm = '9.500000000000000001';
        }],
        ['band incorrectly uses overhanging film width', response => {
            response.commercial.lamination.coverageBand.widthMm = '330';
        }],
        ['later inconsistent width diagnostic', response => {
            response.diagnostics.push({...response.diagnostics[0], parameters: {ACTUAL_WIDTH_MM: '304'}});
        }]
    ]) {
        await t.test(label, async () => {
            const response = structuredClone(rollQuote);
            change(response);
            for (const input of [rollCommand, autoPro, manualPro]) {
                await assert.rejects(check(input, response), {kind: 'technologyMismatch'});
            }
        });
    }
});

test('accept special rolls, partial roll results and orders without lamination', async () => {
    const check = (input, response) => client(() => json(response)).calculate(input, signal());
    const noRoll = {...command, lamination: {kind: 'NONE'}};
    assert.deepEqual(await check(noRoll, fixture), fixture);
    await assert.rejects(check(noRoll, {...rollQuote, diagnostics: []}), {kind: 'technologyMismatch'});

    const special = {...command, lamination: {kind: 'SPECIAL', materialKey: 'silk-feel', thicknessMicrons: 28}};
    const specialResponse = {...rollQuote,
        production: {...rollQuote.production, lamination: rollQuote.commercial.lamination, price: unpriced},
        commercial: fixture.commercial, selection: {...fixture.selection, productionSelectable: false, selectedTotalRubles: null},
        diagnostics: []};
    for (const input of [special, {...special, mode: 'PRO', overrides: {rollWidthMm: '330.000'}}]) {
        assert.deepEqual(await check(input, specialResponse), specialResponse);
        await assert.rejects(check(input, {...specialResponse, production: {...specialResponse.production, lamination: null}}),
            {kind: 'technologyMismatch'});
    }

    for (const basis of ['production', 'commercial']) {
        const partial = structuredClone(rollQuote);
        partial[basis] = {...fixture.commercial, basis: basis.toUpperCase(), status: 'NO_PLAN'};
        if (basis === 'production') partial.selection = specialResponse.selection;
        assert.deepEqual(await check(rollCommand, partial), partial);
        partial.diagnostics[0].parameters[basis === 'production' ? 'ACTUAL_WIDTH_MM' : 'ASSUMED_WIDTH_MM'] = '0';
        await assert.rejects(check(rollCommand, partial), {kind: 'technologyMismatch'});
        partial.diagnostics[0].parameters = {};
        assert.deepEqual(await check(rollCommand, partial), partial);
    }
});

test('rejected roll results never publish a price and retry keeps the original roll command', async () => {
    const calls = [];
    const altered = structuredClone(rollQuote);
    altered.diagnostics[0].parameters.ACTUAL_WIDTH_MM = '330';
    const {calculation, current} = lifecycle((_url, options) => {
        calls.push(JSON.parse(options.body));
        return json(calls.length === 1 ? altered : rollQuote);
    });
    submit(calculation, 1, rollCommand);
    await calculation.submit();
    assert.equal(current().error.kind, 'technologyMismatch');
    assert.equal(calculation.currentResponse(), undefined);
    assert.deepEqual(calls, [rollCommand]);
    await calculation.submit();
    assert.deepEqual(current(), {phase: 'result', response: rollQuote});
    assert.deepEqual(calls, [rollCommand, rollCommand]);
});

test('draw the current confirmed layout and clear it across request states', () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const render = attachCalculationResult(root);
    const figure = root.querySelector('#cv2-sheet-diagram');
    const svg = figure.querySelector('svg');
    const specs = key => root.querySelector('#cv2-spec-' + key).textContent;
    const elements = name => svg.children.filter(element => element.attributes.get('class') === name);
    const cardsLayout = {...layout, columns: 3, rows: 9, capacity: '27', requiredSheets: 38,
        firstProductXMm: '24.5', firstProductYMm: '8.5', columnStepMm: '92.5', rowStepMm: '52.5'};
    const order = {...rollQuote.order, quantity: 1000, productMm: {width: '50', height: '90'}, intervalMm: '2.5'};
    const commercialLayout = {...cardsLayout, productOrientation: 'AS_GIVEN', columns: 6, rows: 5, capacity: '30',
        firstProductXMm: '5.75', firstProductYMm: '13.5', columnStepMm: '52.5', rowStepMm: '92.5', requiredSheets: 34};
    const result = {...rollQuote, order, production: {...rollQuote.production, layout: cardsLayout},
        commercial: {...rollQuote.commercial, layout: commercialLayout}};
    render({phase: 'idle'});
    assert.equal(svg.attributes.has('hidden'), true);

    render({phase: 'result', response: result});
    assert.equal(svg.attributes.has('hidden'), false);
    assert.deepEqual(svg.children.filter(node => node.tagName === 'text').map(node => node.textContent), ['487 мм', '324 мм']);
    assert.equal(elements('cv2-sheet-piece').length, 27);
    assert.equal(elements('cv2-sheet-film').length, 1);
    assert.equal(specs('product'), '90 × 50 мм');
    assert.equal(specs('capacity'), '27');
    assert.equal(specs('interval'), '2,5 мм (автовыбор)');
    const piece = elements('cv2-sheet-piece')[0].attributes;
    const sheet = elements('cv2-sheet-outline')[0].attributes;
    assert.ok(Math.abs(piece.get('width') / piece.get('height') - 50 / 90) < 1e-10);
    assert.ok(Math.abs(sheet.get('width') / sheet.get('height') - 487 / 324) < 1e-10);
    assert.equal(svg.attributes.has('data-visual-rotation'), true);
    const film = elements('cv2-sheet-film')[0].attributes;
    assert.equal(film.get('width'), sheet.get('width'));
    assert.ok(Math.abs(film.get('height') / sheet.get('height') - 305 / 324) < 1e-10);

    render({phase: 'result', response: result}, 'COMMERCIAL');
    assert.equal(elements('cv2-sheet-piece').length, 30);
    assert.equal(specs('product'), '50 × 90 мм');
    assert.equal(String(specs('sheets')), '34');
    assert.match(figure.querySelector('figcaption').textContent, /Коммерческий вариант с условным рулоном/);

    const production = {...result.production, price: unpriced};
    const selection = {...result.selection, productionSelectable: false, selectedTotalRubles: null};
    render({phase: 'result', response: {...result, production, selection}});
    assert.equal(elements('cv2-sheet-piece').length, 27);
    assert.equal(root.querySelector('#cv2-total').textContent, '—');
    render({phase: 'result', response: {...result, selection, production: {...production, status: 'NO_PLAN',
        layout: null, lamination: null}}});
    assert.equal(svg.children.length, 0);
    assert.match(figure.querySelector('figcaption').textContent, /выбранного варианта/);

    for (const phase of ['pending', 'stale', 'idle', 'error']) {
        render({phase: 'result', response: result});
        render({phase});
        assert.equal(svg.attributes.has('hidden'), true, phase);
        assert.equal(svg.children.length, 0, phase);
        assert.equal(specs('capacity'), '—', phase);
    }
});

test('draw an extreme grid with a bounded SVG while retaining exact text', () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const render = attachCalculationResult(root);
    const figure = root.querySelector('#cv2-sheet-diagram');
    const svg = figure.querySelector('svg');
    const extreme = {...fixture,
        order: {...fixture.order, productMm: {width: '0.000001', height: '0.000001'},
            sheetMm: {width: '107.500001', height: '107.500001'}, intervalMm: '0.00', intervalSource: 'MANUAL'},
        production: {...fixture.production, layout: {...layout, firstProductXMm: '3.75', firstProductYMm: '3.75'}}};
    render({phase: 'result', response: extreme});
    assert.ok(svg.children.length < 10);
    assert.equal(svg.children.filter(node => node.attributes.get('class') === 'cv2-sheet-grid-area').length, 1);
    assert.equal(root.querySelector('#cv2-spec-capacity').textContent, '10\u00a0000\u00a0000\u00a0200\u00a0000\u00a0001');
    assert.equal(root.querySelector('#cv2-spec-interval').textContent, '0 мм (вручную)');
    assert.match(figure.querySelector('figcaption').textContent, /Упрощённая схема/);
    const offSheet = {...extreme.production.layout, firstProductXMm: '108'};
    for (const bad of [offSheet, {...offSheet, firstProductXMm: '9'.repeat(350)}, {...offSheet, rowStepMm: '-1'}]) {
        render({phase: 'result', response: {...extreme, production: {...extreme.production, layout: bad}}});
        assert.equal(svg.children.length, 0);
        assert.match(figure.querySelector('figcaption').textContent, /нельзя отобразить/);
    }
});

test('switch accepted variants together without network calls and reset the choice on new results', async () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root, basis => calculation.selectBasis(basis));
    const input = {...rollCommand, quantity: 300, productMm: {width: '49.5', height: '500'}};
    const price = (multiplier, total, unit) => ({...productionPrice, details: {...productionPrice.details,
        longSheetMultiplier: multiplier, totalRubles: total, pricePerProductRubles: unit}});
    const placed = (branch, left, count, sheets, branchPrice) => ({...branch, price: branchPrice,
        layout: {...layout, productOrientation: 'AS_GIVEN', columns: count, rows: 1, capacity: String(count),
            requiredSheets: sheets, firstProductXMm: left, firstProductYMm: '75', columnStepMm: '52.5', rowStepMm: '503'}});
    const result = {...rollQuote, order: {...rollQuote.order, quantity: input.quantity, productMm: input.productMm,
        sheetMm: {width: '324', height: '650'}},
        production: placed(rollQuote.production, '32.25', 5, 60, price('1.5', '720.00', '2.40')),
        commercial: placed(rollQuote.commercial, '6', 6, 50, price('2', '750.000', '2.5')),
        selection: {...fixture.selection, commercialSelectable: true, selectedTotalRubles: '720.00'}};
    const requests = [];
    const calculation = createCalculation(client((url, options) => {
        requests.push({url, command: JSON.parse(options.body)});
        return json(result);
    }), render, () => assert.fail('Unexpected reload'));
    const snapshot = () => ({
        capacity: byId('spec-capacity').textContent, sheets: String(byId('spec-sheets').textContent),
        multiplier: byId('spec-multiplier').textContent, total: byId('total').textContent,
        unit: byId('unit-price').textContent, basis: byId('breakdown-table').attributes.get('data-basis')
    });
    submit(calculation, 1, input);
    await calculation.submit();
    assert.deepEqual(snapshot(), {capacity: '5', sheets: '60', multiplier: '×1,5',
        total: '720,00 ₽', unit: '2,40 ₽/шт.', basis: 'PRODUCTION'});
    const warning = byId('roll-warning').textContent;
    const mass = byId('mass').textContent;
    byId('commercial').click();
    assert.deepEqual(snapshot(), {capacity: '6', sheets: '50', multiplier: '×2',
        total: '750,000 ₽', unit: '2,50 ₽/шт.', basis: 'COMMERCIAL'});
    const svg = byId('sheet-diagram').querySelector('svg');
    assert.equal(svg.children.filter(node => node.attributes.get('class') === 'cv2-sheet-piece').length, 6);
    assert.equal(byId('commercial').attributes.get('aria-pressed'), 'true');
    assert.equal(byId('production').attributes.get('aria-pressed'), 'false');
    assert.equal(byId('commercial').querySelector('[data-coefficient]').textContent, 'Коэффициент листа ×2');
    assert.equal(byId('production').querySelector('[data-coefficient]').textContent, 'Коэффициент листа ×1,5');
    assert.equal(byId('roll-warning').textContent, warning);
    assert.equal(byId('mass').textContent, mass);
    byId('production').click();
    assert.equal(snapshot().capacity, '5');
    byId('commercial').click();
    assert.equal(requests.length, 1);
    assert.deepEqual(requests[0].command, input);

    submit(calculation, 2, {...input, mode: 'PRO'});
    assert.equal(svg.children.length, 0);
    assert.equal(byId('commercial').attributes.get('aria-pressed'), 'false');
    byId('commercial').click();
    await calculation.submit();
    assert.equal(snapshot().basis, 'PRODUCTION');
    calculation.update(null, true);
    assert.equal(byId('total').textContent, '—');
    assert.equal(svg.children.length, 0);
    assert.equal(byId('production').attributes.get('aria-pressed'), 'false');
});

test('allow read-only inspection of geometry and expose missing branches without a fallback price', () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root, () => assert.fail('Unexpected click'));
    const first = {...layout, columns: 1, rows: 1, capacity: '1', firstProductXMm: '9.5', firstProductYMm: '3'};
    const base = {...rollQuote, production: {...rollQuote.production, layout: first},
        commercial: {...rollQuote.commercial, layout: first}};
    const missing = basis => ({basis, status: 'NO_PLAN', price: unpriced, diagnostics: []});
    const selection = {...base.selection, productionSelectable: false, selectedTotalRubles: null};
    const partial = {...base, production: missing('PRODUCTION'), selection};
    const svg = byId('sheet-diagram').querySelector('svg');
    render({phase: 'result', response: partial});
    assert.equal(svg.children.length, 0);
    assert.equal(byId('total').textContent, '—');
    assert.equal(byId('commercial').disabled, false);
    render({phase: 'result', response: partial}, 'COMMERCIAL');
    assert.ok(svg.children.length > 0);
    assert.match(byId('layout-basis').textContent, /справочно/);
    assert.equal(byId('total').textContent, '—');
    assert.equal(byId('commercial').querySelector('.cv2-basis-amount').textContent, '0,00 ₽ · 0,00 ₽/шт.');
    assert.equal(byId('commercial').querySelector('[data-reference]').textContent, 'Справочный вариант');

    const geoOnly = {...partial, commercial: {...base.commercial, price: unpriced}};
    render({phase: 'result', response: geoOnly}, 'COMMERCIAL');
    assert.ok(svg.children.length > 0);
    assert.equal(byId('commercial').querySelector('[data-coefficient]').textContent, '');
    const neither = {...partial, commercial: missing('COMMERCIAL')};
    render({phase: 'result', response: neither}, 'COMMERCIAL');
    assert.equal(svg.children.length, 0);
    assert.equal(byId('spec-capacity').textContent, '—');
    assert.equal(byId('total').textContent, '—');

    render({phase: 'result', response: fixture});
    assert.equal(byId('commercial').disabled, true);
    assert.equal(byId('production').attributes.get('aria-pressed'), 'true');
});

test('commercial selection requires a production plan but can survive an unavailable production price', async () => {
    const noPlan = {basis: 'PRODUCTION', status: 'NO_PLAN', price: unpriced, diagnostics: []};
    const reference = {...rollQuote, production: noPlan,
        selection: {...fixture.selection, productionSelectable: false, selectedTotalRubles: null}};
    const synthetic = {...reference, selection: {...reference.selection, commercialSelectable: true}};
    const responses = [synthetic, reference];
    const cmds = [];
    const {calculation, current} = lifecycle((_url, options) => {
        cmds.push(JSON.parse(options.body));
        return json(responses.shift());
    });
    submit(calculation, 1, rollCommand);
    await calculation.submit();
    assert.equal(current().error.kind, 'response');
    assert.equal(calculation.currentResponse(), undefined);
    await calculation.submit();
    assert.deepEqual(current(), {phase: 'result', response: reference});
    assert.deepEqual(cmds, [rollCommand, rollCommand]);
    const independentlyPriced = {...synthetic, production: {...rollQuote.production, price: unpriced}};
    const check = response => client(() => json(response)).calculate(rollCommand, signal());
    assert.deepEqual(await check(independentlyPriced), independentlyPriced);
    const zero = {...rollQuote, selection: {...fixture.selection, commercialSelectable: true}};
    assert.deepEqual(await check(zero), zero);
    for (const invalid of [
        {...zero, production: {...zero.production, price: unpriced}},
        {...zero, commercial: {...zero.commercial, price: unpriced}},
        {...zero, selection: {...zero.selection, selectedTotalRubles: null}},
        {...reference, selection: {...reference.selection, selectedTotalRubles: '0'}}
    ]) {
        await assert.rejects(check(invalid), {kind: 'response'});
    }
});

test('explain cost inversion exactly in either view and clear it for normal, partial or retired results', async () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root, basis => calculation.selectBasis(basis));
    const note = byId('price-inversion');
    const text = () => ['difference', 'commercial', 'production'].map(id => byId('price-inversion-' + id).textContent);
    const quote = (commercialTotal = '2310.00', productionTotal = '2100.0', productionMultiplier = '1.50') => {
        const result = structuredClone(rollQuote);
        result.commercial.layout = {...result.commercial.layout, requiredSheets: 50};
        result.production.layout = {...result.production.layout, requiredSheets: 60};
        result.commercial.price = {...result.commercial.price, details: {...result.commercial.price.details,
            totalRubles: commercialTotal, longSheetMultiplier: '2.0'}};
        result.production.price = {...result.production.price, details: {...result.production.price.details,
            totalRubles: productionTotal, longSheetMultiplier: productionMultiplier}};
        result.selection = {...fixture.selection, commercialSelectable: true, selectedTotalRubles: productionTotal};
        return result;
    };
    let calls = 0;
    const calculation = createCalculation(client(() => { calls++; return json(quote()); }), render, () => {});
    const expected = ['Производственный вариант дешевле коммерческого на 210 ₽.',
        'Коммерческий — 50 печ. лист., коэффициент ×2', 'Производственный — 60 печ. лист., коэффициент ×1,5'];
    for (const [revision, mode] of [[1, 'STANDARD'], [2, 'PRO']]) {
        submit(calculation, revision, {...rollCommand, mode});
        assert.equal(note.hidden, true);
        await calculation.submit();
        assert.equal(note.hidden, false);
        assert.deepEqual(text(), expected);
        byId('commercial').click();
        assert.deepEqual(text(), expected);
        assert.equal(note.hidden, false);
        assert.equal(calls, revision);
    }
    calculation.update(null, true);
    assert.deepEqual(text(), ['', '', '']);
    assert.equal(note.hidden, true);

    const exact = quote('9007199254740993.000000000000000002', '9007199254740993.000000000000000001', '2.00');
    render({phase: 'result', response: exact});
    assert.equal(note.hidden, false);
    assert.deepEqual(text(), ['Производственный вариант дешевле коммерческого на 0,000000000000000001 ₽.',
        'Коммерческий — 50 печ. лист.', 'Производственный — 60 печ. лист.']);
    const noMass = quote();
    noMass.mass.total = {status: 'DATA_UNAVAILABLE', reasons: ['MISSING_AREAL_DENSITY']};
    render({phase: 'result', response: noMass});
    assert.equal(note.hidden, false);
    assert.deepEqual(text(), expected);
    const equalSheets = quote();
    equalSheets.production.layout.requiredSheets = 50;
    const partial = quote();
    partial.production.price = unpriced;
    partial.selection = {...partial.selection, productionSelectable: false, selectedTotalRubles: null};
    const reference = {...partial, production: {basis: 'PRODUCTION', status: 'NO_PLAN', price: unpriced, diagnostics: []},
        selection: {...partial.selection, commercialSelectable: false}};
    for (const result of [quote('102', '120'), quote('120.00', '120'), equalSheets, partial, reference]) {
        render({phase: 'result', response: result});
        assert.equal(note.hidden, true);
        assert.deepEqual(text(), ['', '', '']);
    }
    for (const phase of ['pending', 'error', 'stale', 'idle']) {
        render({phase: 'result', response: quote()});
        render({phase});
        assert.equal(note.hidden, true, phase);
        assert.deepEqual(text(), ['', '', '']);
    }
});

test('only an inapplicable commercial variant is collapsed and compatibility notes stay in details', () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root, () => {});
    const compatibility = {code: 'COMPATIBILITY_LAYOUT', level: 'WARNING', message: 'Профиль совместимости'};
    const important = {code: 'SRA3_SHEET_OVERRIDE', level: 'WARNING', message: 'Проверьте размер листа'};
    const result = {...fixture, diagnostics: [compatibility, important]};
    render({phase: 'result', response: result});
    assert.equal(byId('bases').hidden, true);
    assert.equal(byId('single-plan').hidden, false);
    assert.equal(byId('breakdown-commercial').hidden, true);
    assert.ok(byId('breakdown').children.every(row => row.children.length === 2));
    assert.deepEqual(byId('result-diagnostics').children.map(row => row.textContent), [important.message]);
    assert.deepEqual(byId('compatibility-diagnostics').children.map(row => row.textContent), [compatibility.message]);

    const commercial = {...result.commercial, status: 'NO_PLAN'};
    render({phase: 'result', response: {...result, commercial}});
    assert.equal(byId('bases').hidden, false);
    assert.equal(byId('single-plan').hidden, true);
    assert.equal(byId('breakdown-commercial').hidden, false);
    assert.ok(byId('breakdown').children.every(row => row.children.length === 3));
});

test('group exact money and preserve the decimal digits, zero and unavailable prices', () => {
    const groups = ['987', ...Array(110).fill('123')];
    for (const [value, expected] of [
        ['999.9', '999,90 ₽'], ['1000', '1\u00a0000,00 ₽'], ['56700.00', '56\u00a0700,00 ₽'],
        ['125000.00', '125\u00a0000,00 ₽'], ['1234567.80', '1\u00a0234\u00a0567,80 ₽'],
        ['9007199254740993.0002', '9\u00a0007\u00a0199\u00a0254\u00a0740\u00a0993,0002 ₽'],
        [groups.join('') + '.01', groups.join('\u00a0') + ',01 ₽'],
        ['0', '0,00 ₽'], [null, '—']
    ]) assert.equal(money(value), expected);
});

test('group the quote, both cards, breakdown, price note and counts without changing server values', () => {
    const result = structuredClone(rollQuote);
    result.order.quantity = 56700;
    result.production.layout = {...result.production.layout, requiredSheets: 2100};
    result.commercial.layout = {...result.commercial.layout, requiredSheets: 1890};
    result.commercial.price = {...result.commercial.price, details: {...result.commercial.price.details,
        totalRubles: '1234567.80', pricePerProductRubles: '1249.5', paperRubles: '54321.125'}};
    result.production.price = {...result.production.price, details: {...result.production.price.details,
        totalRubles: '125000.00', pricePerProductRubles: '1000'}};
    Object.assign(result.selection, {commercialSelectable: true, selectedTotalRubles: '125000.00'});
    const original = structuredClone(result);
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root);
    const state = {phase: 'result', response: result};
    render(state, 'PRODUCTION');
    assert.equal(byId('total').textContent, '125\u00a0000,00 ₽');
    assert.equal(byId('unit-price').textContent, '1\u00a0000,00 ₽/шт.');
    assert.equal(byId('spec-sheets').textContent, '2\u00a0100');
    assert.match(byId('result-status').textContent, /Тираж 56\u00a0700 шт\./);
    assert.equal(byId('production').querySelector('.cv2-basis-amount').textContent,
        '125\u00a0000,00 ₽ · 1\u00a0000,00 ₽/шт.');
    assert.equal(byId('commercial').querySelector('.cv2-basis-amount').textContent,
        '1\u00a0234\u00a0567,80 ₽ · 1\u00a0249,50 ₽/шт.');
    assert.equal(byId('breakdown').children[0].children[1].textContent, '54\u00a0321,125 ₽');
    assert.match(byId('price-inversion-difference').textContent, /на 1\u00a0109\u00a0567,8 ₽\./);
    assert.match(byId('price-inversion-commercial').textContent, /1\u00a0890 печ\. лист\./);
    render(state, 'COMMERCIAL');
    assert.equal(byId('total').textContent, '1\u00a0234\u00a0567,80 ₽');
    assert.equal(byId('spec-sheets').textContent, '1\u00a0890');
    assert.deepEqual(result, original);
});

test('choose the mass unit before decimal rounding, including values beyond Number precision', () => {
    const groups = ['987', ...Array(110).fill('123')];
    for (const [grams, localized] of [
        ['0', '0 г'], ['0.0000', '0 г'], ['0.00499', '< 0,01 г'], ['0.005', '0,01 г'],
        ['24.997896', '25 г'], ['37.422', '37,42 г'], ['155.25', '155,25 г'], ['999.25', '999,25 г'],
        ['999.994', '999,99 г'], ['999.999', '1 000 г'], ['999.9999999999999999999', '1 000 г'],
        ['1000', '1 кг'], ['1000.0000000000000000001', '1 кг'], ['1001', '1 кг'],
        ['1004.9999999999999999999', '1 кг'], ['1005', '1,01 кг'],
        ['1550', '1,55 кг'], ['24750', '24,75 кг'], ['125000', '125 кг'], ['1234567', '1 234,57 кг'],
        [groups.join('') + '005', groups.join(' ') + ',01 кг']
    ]) assert.equal(formatMass(grams), localized.replaceAll(' ', '\u00a0'), grams);
});

test('display independently rounded mass components and distinguish tiny, zero, and unavailable measurements', () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root);
    const result = structuredClone(fixture);
    const measure = (grams, status = 'CONFIRMED') => ({grams, status, reasons: []});
    for (const [paper, laminate, total] of [
        [[measure('24.997896'), '25\u00a0г'], [measure('81'), '81\u00a0г'],
            [measure('105.997896', 'ESTIMATED'), '106\u00a0г (оценка)']],
        [[measure('999.999'), '1\u00a0000\u00a0г'], [measure('1005.001', 'ESTIMATED'), '1,01\u00a0кг (оценка)'],
            [measure('2005', 'ESTIMATED'), '2,01\u00a0кг (оценка)']],
        [[measure('0.00000000000000000001'), '<\u00a00,01\u00a0г'], [measure('0.0000'), '0\u00a0г'],
            [measure('0.00000000000000000001', 'ESTIMATED'), '<\u00a00,01\u00a0г (оценка)']],
        [[measure('1005'), '1,01\u00a0кг'], [{status: 'DATA_UNAVAILABLE', reasons: ['MISSING_AREAL_DENSITY']},
            'Недоступна (поверхностная плотность плёнки неизвестна)'],
            [{status: 'DATA_UNAVAILABLE', reasons: []}, 'Недоступна']]
    ]) {
        Object.assign(result.mass, {paper: paper[0], laminate: laminate[0], total: total[0]});
        const original = structuredClone(result.mass);
        render({phase: 'result', response: result});
        assert.deepEqual(['paper-mass', 'laminate-mass', 'mass'].map(id => byId(id).textContent),
            [paper[1], laminate[1], total[1]]);
        assert.deepEqual(result.mass, original);
    }
    assert.equal(byId('mass').attributes.get('aria-label'), 'Масса тиража');
});

test('collapse only equivalent complete variants and share exact totals when their plans or breakdowns differ', () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root, () => {});
    const base = structuredClone(fixture);
    base.production.price.details.printingMinimumSheets = {COLOR: 5};
    base.production.price.details.laminationMinimumSheets = null;
    base.commercial = {...structuredClone(base.production), basis: 'COMMERCIAL'};
    base.commercial.layout.columnStepMm += '0';
    base.commercial.price.details.totalRubles = '0.00';
    base.commercial.price.details.pricePerProductRubles = '0.0';
    base.commercial.diagnostics = [{code: 'COMPATIBILITY_LAYOUT', level: 'WARNING', message: 'Совместимость'}];
    base.selection.commercialSelectable = true;
    const displayed = (result, basis) => {
        render({phase: 'result', response: result}, basis);
        return {
            cards: !byId('bases').hidden,
            shared: byId('price-label').textContent === 'Стоимость вариантов совпадает',
            amounts: ['production', 'commercial'].map(name => !byId(name).querySelector('.cv2-basis-amount').hidden),
            comparison: !byId('breakdown-commercial').hidden
        };
    };
    assert.deepEqual(displayed(base), {cards: false, shared: false, amounts: [true, true], comparison: false});
    assert.equal(byId('total').textContent, '0,00 ₽');

    for (const change of [
        result => { result.commercial.layout.requiredSheets = 2; },
        result => { result.commercial.price.details.paperRubles = '0.01'; },
        result => { result.commercial.price.details.printingMinimumSheets.COLOR = 10; },
        result => { delete result.commercial.price.details.laminationMinimumSheets; },
        result => { result.commercial.diagnostics.push({code: 'SRA3_SHEET_OVERRIDE', level: 'WARNING', message: 'Формат'}); }
    ]) {
        const alternative = structuredClone(base);
        change(alternative);
        assert.deepEqual(displayed(alternative), {cards: true, shared: true, amounts: [false, false], comparison: true});
        assert.deepEqual(displayed(alternative, 'COMMERCIAL'),
            {cards: true, shared: true, amounts: [false, false], comparison: true});
        assert.equal(byId('total').textContent, '0,00 ₽');
        assert.equal(byId('breakdown-table').attributes.get('data-basis'), 'COMMERCIAL');
    }

    for (const change of [
        result => { result.commercial.price.details.totalRubles = '0.000000000000000001'; },
        result => { result.commercial.price.details.pricePerProductRubles = '0.000000000000000001'; },
        result => { result.selection.commercialSelectable = false; },
        result => { result.mass.total = {status: 'DATA_UNAVAILABLE', reasons: ['MISSING_AREAL_DENSITY']}; }
    ]) {
        const separate = structuredClone(base);
        change(separate);
        assert.deepEqual(displayed(separate), {cards: true, shared: false, amounts: [true, true], comparison: true});
    }
});

function yieldQuote(ordered, capacity, sheets, full, withCommercial = false) {
    const response = structuredClone(fixture);
    response.order.quantity = ordered;
    response.production.layout = {...layout, columns: 3, rows: capacity / 3, capacity: String(capacity),
        requiredSheets: sheets};
    if (full > ordered) {
        response.production.fullYield = {
            status: 'CALCULATED', quantity: full, additionalQuantity: full - ordered,
            price: { ...productionPrice, details: {...productionPrice.details, pricePerProductRubles: '1.7',
                totalRubles: '183.6', rawTotalRubles: '188', finishingRubles: {CUTTING: '108'}} },
            mass: {...response.mass, total: {status: 'ESTIMATED', grams: '279.45', reasons: []}},
            diagnostics: []
        };
    }
    if (withCommercial) {
        response.commercial = {...response.production, basis: 'COMMERCIAL',
            layout: {...response.production.layout, rows: 10, capacity: '30',
                requiredSheets: Math.ceil(ordered / 30)}};
        delete response.commercial.fullYield;
        response.selection.commercialSelectable = true;
    }
    return response;
}

test('Full Yield belongs to production, has exact quantities and is additive to the old response', async t => {
    for (const [ordered, capacity, sheets, full, withCommercial] of [
        [300, 24, 13, 312, false], [100, 27, 4, 108, true], [90, 27, 4, 108, true],
        [120, 27, 5, 135, true], [135, 27, 5, 135, true]
    ]) {
        await t.test(String(ordered), async () => {
            const response = yieldQuote(ordered, capacity, sheets, full, withCommercial);
            const input = {...command, quantity: ordered, mode: withCommercial ? 'PRO' : 'STANDARD',
                priceList: withCommercial ? 'AGENCY' : 'STANDARD'};
            assert.deepEqual(await client(() => json(response)).calculate(input, signal()), response);
            assert.equal(response.production.fullYield?.quantity, full === ordered ? undefined : full);
            if (full === ordered) return;
            for (const corrupt of [
                value => { value.production.fullYield.additionalQuantity++; },
                value => { value.production.fullYield.quantity++; value.production.fullYield.additionalQuantity++; },
                value => { value.commercial.fullYield = value.production.fullYield; },
                value => { value.production.layout.capacity = '10000000200000001'; }
            ]) {
                const malformed = structuredClone(response);
                corrupt(malformed);
                await assert.rejects(client(() => json(malformed)).calculate(input, signal()), {kind: 'response'});
            }
        });
    }
});

test('Full Yield cards share a result and switch all displayed values without changing the order or submitting', async () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root, basis => calculation.selectBasis(basis));
    let calls = 0;
    const response = yieldQuote(100, 27, 4, 108, true);
    const original = {...command, quantity: 100};
    const calculation = createCalculation(client((url, options) => {
        calls++;
        assert.deepEqual(JSON.parse(options.body), original);
        return json(response);
    }), render, () => {});

    submit(calculation, 1, original);
    await calculation.submit();
    assert.equal(byId('production').attributes.get('aria-pressed'), 'true');
    assert.equal(byId('bases').attributes.has('data-three-variants'), true);
    byId('full-yield').click();
    assert.equal(byId('full-yield').attributes.get('aria-pressed'), 'true');
    assert.equal(byId('total').textContent, '183,60 ₽');
    assert.equal(byId('unit-price').textContent, '1,70 ₽/шт.');
    assert.equal(byId('mass').textContent, '279,45\u00a0г (оценка)');
    assert.equal(byId('mass-accuracy').hidden, false);
    assert.equal(byId('spec-sheets').textContent, '4');
    assert.equal(byId('spec-capacity').textContent, '27');
    assert.equal(byId('breakdown-production').textContent, 'Полный тираж');
    assert.equal(byId('breakdown-commercial').hidden, true);
    assert.ok(byId('breakdown').children.some(row => row.children.at(-1).textContent === '108,00 ₽'));
    assert.match(byId('result-status').textContent, /Тираж 108 шт\./);
    assert.match(byId('full-yield-note').textContent, /108 изделий вместо 100/);
    byId('commercial').click();
    assert.equal(byId('commercial').attributes.get('aria-pressed'), 'true');
    assert.equal(byId('mass').textContent, '37,42\u00a0г');
    byId('production').click();
    assert.equal(byId('production').attributes.get('aria-pressed'), 'true');
    assert.equal(byId('total').textContent, '0,00 ₽');
    assert.equal(calculation.currentResponse().order.quantity, 100);
    assert.equal(calls, 1);
    byId('full-yield').click();
    await calculation.submit();
    assert.equal(byId('production').attributes.get('aria-pressed'), 'true');
    submit(calculation, 2, {...original, quantity: 101});
    calculation.selectBasis('FULL_YIELD');
    assert.equal(byId('full-yield').hidden, true);
    assert.equal(byId('full-yield-note').hidden, true);
    assert.equal(byId('mass-accuracy').hidden, true);
    assert.equal(calls, 2);
});

test('Single production plan shows two quantities and full-yield failures remain distinct', async () => {
    const root = new Element();
    root.ownerDocument = {createElement: tag => new Element(tag), createElementNS: (_, tag) => new Element(tag)};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root, () => {});
    const response = yieldQuote(300, 24, 13, 312);
    const input = {...command, quantity: 300};
    const full = response.production.fullYield;
    full.price = unpriced;
    render({phase: 'result', response: await client(() => json(response)).calculate(input, signal())}, 'FULL_YIELD');
    assert.equal(byId('commercial').hidden, true);
    assert.equal(byId('production').querySelector('strong').textContent, 'Заказанный тираж');
    assert.equal(byId('full-yield').querySelector('strong').textContent, 'Полный тираж');
    assert.equal(byId('total').textContent, '—');
    assert.equal(byId('mass').textContent, '279,45\u00a0г (оценка)');
    full.price = productionPrice;
    full.mass.total = {status: 'DATA_UNAVAILABLE', reasons: []};
    render({phase: 'result', response: await client(() => json(response)).calculate(input, signal())}, 'FULL_YIELD');
    assert.equal(byId('total').textContent, '0,00 ₽');
    assert.equal(byId('mass-accuracy').hidden, true);

    const limit = {...notice, code: 'FULL_YIELD_QUANTITY_LIMIT_EXCEEDED', level: 'WARNING',
        message: 'Полный тираж превышает предел.'};
    response.production.fullYield = {status: 'UNAVAILABLE', diagnostics: [limit]};
    render({phase: 'result', response: await client(() => json(response)).calculate(input, signal())});
    assert.equal(byId('bases').hidden, true);
    assert.equal(byId('full-yield').hidden, true);
    assert.equal(byId('total').textContent, '0,00 ₽');
    assert.equal(byId('result-diagnostics').children[0].textContent, limit.message);

    response.production = {...response.production, status: 'NO_PLAN', layout: null, price: unpriced};
    response.selection = {...response.selection, productionSelectable: false, selectedTotalRubles: null};
    await assert.rejects(client(() => json(response)).calculate(input, signal()), {kind: 'response'});
    delete response.production.fullYield;
    render({phase: 'result', response: await client(() => json(response)).calculate(input, signal())});
    assert.equal(byId('full-yield').hidden, true);
});
