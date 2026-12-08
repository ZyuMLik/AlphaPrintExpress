import test from 'node:test';
import assert from 'node:assert/strict';
import {createCalculation} from '../../main/resources/static/js/calculator/v2/calculation.mjs';
import {createCalculationClient} from '../../main/resources/static/js/calculator/v2/calculation-client.mjs';
import {attachCalculationResult} from '../../main/resources/static/js/calculator/v2/calculation-result.mjs';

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
    constructor() {
        this.children = [];
        this.parentElement = {hidden: false};
        this.classList = {toggle() {}};
    }
    set innerHTML(_) { throw Error('unsafe HTML'); }
    setAttribute() {}
    append(...children) { this.children.push(...children); }
    replaceChildren(...children) { this.children = children; }
    querySelector(selector) {
        this.elements ??= new Map();
        if (!this.elements.has(selector)) this.elements.set(selector, new Element());
        return this.elements.get(selector);
    }
}

test('render exact zero, precision, estimated and partial mass without inserting server HTML', async () => {
    const root = new Element();
    root.ownerDocument = {createElement: () => new Element()};
    const byId = id => root.querySelector('#cv2-' + id);
    const render = attachCalculationResult(root);
    render({phase: 'result', response: fixture});
    assert.equal(byId('total').textContent, '0,00 ₽');
    assert.equal(byId('spec-capacity').textContent, '10000000200000001');
    assert.equal(byId('mass').textContent, '37,422 г');
    const partial = {...fixture, production: {...fixture.production, price: unpriced},
        selection: {...fixture.selection, productionSelectable: false, selectedTotalRubles: null},
        mass: {...fixture.mass, total: {status: 'ESTIMATED', grams: '37.422', reasons: []}}};
    const verified = await client(() => json(partial)).calculate(command, signal());
    render({phase: 'result', response: verified});
    assert.equal(byId('result-status').textContent, 'Частичный результат.');
    assert.equal(byId('total').textContent, '—');
    assert.equal(byId('spec-capacity').textContent, '10000000200000001');
    assert.equal(byId('mass').textContent, '37,422 г (оценка)');
    assert.deepEqual(byId('result-diagnostics').children.map(node => node.textContent), [notice.message]);
    render({phase: 'stale'});
    assert.equal(byId('spec-capacity').textContent, '—');
    assert.equal(byId('total').textContent, '—');
});
