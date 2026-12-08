import {test} from 'node:test';
import assert from 'node:assert/strict';
import {defaultPaperChoice, reconcilePaperSelection} from '../../main/resources/static/js/calculator/v2/paper-picker.mjs';
import {createCommandTracker, detectProductFormat, evaluateStandardOrder, MAX_COUNT, productFormats,
    readCount, readDimension, standardDefaults} from '../../main/resources/static/js/calculator/v2/standard-order.mjs';

const paper = {positionKey: 'paper_prices:81', expectedName: 'Titan, мел. TITAN', expectedDensityGsm: 300};
const group = {densityGsm: 300, ambiguous: false, requiresPriceListReview: false, positions: [{positionKey: paper.positionKey}]};
const material = {name: paper.expectedName, densities: [group]};
const chroma = ['4+0', '4+4', '4+1', '1+0', '1+1', '0+0'];
const binaryOps = ['CUTTING', 'ROUND_CORNERS', 'BADGE_HOLE'];
const countOps = ['CREASING', 'FOLDING', 'PERFORATION', 'DRILLING'];
const technology = {
    modes: [{mode: 'STANDARD'}, {mode: 'PRO'}], priceLists: ['STANDARD', 'AGENCY'],
    chromaOptions: chroma.map(code => ({code})),
    finishingOperations: [...binaryOps.map(operation => ({operation, quantityKind: 'BINARY'})),
        ...countOps.map(operation => ({operation, quantityKind: 'NON_NEGATIVE_INTEGER'}))]
};

const ordinary = {
    kind: 'ROLL', status: 'CONFIRMED', material: {special: false},
    row: {surface: 'MATTE', thicknessMicrons: 125}
};
const special = {
    kind: 'ROLL', status: 'CONFIRMED', material: {special: true},
    row: {materialKey: 'silk-feel', thicknessMicrons: 28, physicalWidthMm: '330'}
};
function order(overrides = {}) {
    return {
        width: productFormats[standardDefaults.format][0], height: productFormats[standardDefaults.format][1],
        quantity: standardDefaults.quantity, paper, chroma: standardDefaults.chroma,
        lamination: {kind: 'NONE', status: 'CONFIRMED'},
        operations: Object.fromEntries([...binaryOps.map(code => [code, {binary: true, value: code === 'CUTTING'}]),
            ...countOps.map(code => [code, {binary: false, value: '0'}])]),
        priceList: standardDefaults.priceList, mode: standardDefaults.mode, ...overrides
    };
}
const evaluate = (input, config = technology, paperStatus = 'ready') => evaluateStandardOrder(input, config, paperStatus);

test('the initial Standard command uses A4, two copies, confirmed paper and cutting only', () => {
    const expected = {
        productMm: {width: '210', height: '297'}, quantity: 2, paper, chroma: '4+0',
        lamination: {kind: 'NONE'}, operations: {CUTTING: 1}, priceList: 'STANDARD', mode: 'STANDARD',
        priceBasis: 'PRODUCTION'
    };
    assert.deepEqual(evaluate(order()), {issues: {}, ready: true, command: expected});
});

test('default paper resolves only a unique exact tariff row at 300 g/m²', () => {
    assert.deepEqual(defaultPaperChoice([material]), {name: paper.expectedName, density: 300, key: paper.positionKey});
    for (const invalid of [[], [material, material], [{...material, name: 'Меловка TITAN'}],
        [{...material, densities: [{...group, densityGsm: 250}]}],
        [{...material, densities: [{...group, requiresPriceListReview: true}]}],
        [{...material, densities: [{...group, ambiguous: true, positions: [
            {positionKey: 'paper_prices:81', historicalFormatLabel: 'A4'},
            {positionKey: 'paper_prices:82', historicalFormatLabel: 'SRA3'}
        ]}]}]]) assert.equal(defaultPaperChoice(invalid), null);
});

test('catalog reconciliation keeps an exact deliberate choice and invalidates a disappeared row', () => {
    const alternate = {name: 'Офсетная', densities: [{...group, positions: [{positionKey: 'paper_prices:999'}]}]};
    const selection = {name: alternate.name, density: 300, key: 'paper_prices:999'};
    assert.deepEqual(reconcilePaperSelection([alternate], [material, alternate], selection),
        {choice: selection, changed: false});
    assert.deepEqual(reconcilePaperSelection([alternate], [material], selection),
        {choice: {name: null, density: null, key: null}, changed: true});
});

test('all prescribed formats and numeric aliases retain the input orientation', () => {
    assert.deepEqual(productFormats, {cards: ['90', '50'], A6: ['105', '148'], A5: ['148', '210'],
        A4: ['210', '297'], A3: ['297', '420']});
    for (const [format, [width, height]] of Object.entries(productFormats)) {
        assert.equal(detectProductFormat(width + ',00', '00' + height + '.0'), format);
    }
    assert.equal(detectProductFormat('2.10e2', '297.00'), 'A4');
    assert.equal(detectProductFormat('297', '210'), 'other');
    assert.equal(detectProductFormat('210.000000000000000001', '297'), 'other');
});

test('decimals preserve precision and enforce mapper limits', () => {
    assert.equal(readDimension('000210,000000000000000001').value, '210.000000000000000001');
    assert.equal(readDimension(',125').value, '0.125');
    assert.equal(readDimension('9'.repeat(64)).state, 'valid');
    assert.equal(readDimension('9'.repeat(65)).state, 'invalid');
    for (const valid of ['1e64', '1e-64', '0.' + '0'.repeat(63) + '1']) {
        assert.equal(readDimension(valid).state, 'valid', valid);
    }
    for (const invalid of ['1e65', '1e-65', '11e64', '1e9999', '-1', '0', 'NaN', 'Infinity', '1,2.3', '1 2']) {
        assert.equal(readDimension(invalid).state, 'invalid', invalid);
    }
    for (const incomplete of ['', ' ', '12,', '1e-']) assert.equal(readDimension(incomplete).state, 'incomplete');
});

test('integer fields enforce the exact HTTP bounds and keep empty fields incomplete', () => {
    assert.equal(readCount('0002', 1).value, 2);
    assert.equal(readCount('2147483647', 0).value, MAX_COUNT);
    assert.equal(readCount('0', 0).value, 0);
    assert.equal(readCount('0', 1).state, 'invalid');
    for (const invalid of ['2147483648', '9007199254740993', '-1', '1.0', '1,5', '2e1', 'NaN', 'Infinity']) {
        assert.equal(readCount(invalid, 0).state, 'invalid', invalid);
    }
    assert.equal(readCount('', 0).state, 'incomplete');
    for (const [field, input] of [['width', ''], ['height', '-1'], ['quantity', '1.2']]) {
        assert.ok(evaluate(order({[field]: input})).issues[field]);
    }
});

test('six chroma codes and both price lists retain other selections, including no printing', () => {
    for (const code of chroma) {
        for (const priceList of technology.priceLists) {
            const response = evaluate(order({chroma: code, priceList, lamination: ordinary}));
            assert.equal(response.command.chroma, code);
            assert.equal(response.command.priceList, priceList);
            assert.deepEqual(response.command.paper, paper);
            assert.deepEqual(response.command.lamination, {kind: 'ORDINARY', surface: 'MATTE', thicknessMicrons: 125});
            assert.deepEqual(response.command.operations, {CUTTING: 1});
        }
    }
});

test('missing permission, stale paper or missing reference blocks the entire command', () => {
    const agency = order({priceList: 'AGENCY'});
    const denied = {...technology, priceLists: ['STANDARD'], modes: [{mode: 'PRO'}], chromaOptions: []};
    const invalid = evaluate(agency, denied);
    assert.deepEqual(Object.keys(invalid.issues), ['mode', 'priceList', 'chroma']);
    assert.equal(invalid.command, null);
    assert.equal(agency.priceList, 'AGENCY');
    assert.equal(evaluate(order({mode: 'PRO'}), {...technology, modes: [{mode: 'STANDARD'}]}).ready, false);
    assert.equal(evaluate(order(), null).ready, false);
    for (const status of ['loading', 'refreshing', 'empty', 'error']) {
        assert.equal(evaluate(order({paper: null}), technology, status).ready, false);
    }
});

test('each of the seven finishing operations is encoded using its actual quantity kind', () => {
    const operations = Object.fromEntries([...binaryOps.map(code => [code, {binary: true, value: true}]),
        ...countOps.map(code => [code, {binary: false, value: '2147483647'}])]);
    assert.deepEqual(evaluate(order({operations})).command.operations, {
        CUTTING: 1, ROUND_CORNERS: 1, BADGE_HOLE: 1, CREASING: MAX_COUNT,
        FOLDING: MAX_COUNT, PERFORATION: MAX_COUNT, DRILLING: MAX_COUNT
    });
    const restricted = {...technology, finishingOperations: technology.finishingOperations.filter(row => row.operation !== 'CUTTING')};
    assert.ok(evaluate(order(), restricted).issues['operation-CUTTING']);
    assert.equal(evaluate(order({operations: {CUTTING: {binary: true, value: false}}}), restricted).ready, true);
    assert.ok(evaluate(order({operations: {CREASING: {binary: false, value: ''}}})).issues['operation-CREASING']);
});

test('the command encodes only confirmed ordinary or special film without widths or overrides', () => {
    assert.deepEqual(evaluate(order({lamination: special})).command.lamination,
        {kind: 'SPECIAL', materialKey: 'silk-feel', thicknessMicrons: 28});
    const pending = evaluate(order({lamination: {...special, status: 'UNCONFIRMED'}}));
    assert.ok(pending.issues.lamination);
    assert.equal(pending.command, null);
    const command = evaluate(order({
        width: '210,0000000000000000001', height: '297.00', lamination: ordinary
    })).command;
    assert.deepEqual(command.productMm, {width: '210.0000000000000000001', height: '297.00'});
    for (const key of ['sheetMm', 'intervalMm', 'overrides', 'principal', 'price']) assert.ok(!(key in command));
});

test('each material order change invalidates a prior command revision and reset can force invalidation', () => {
    const tracker = createCommandTracker();
    const first = evaluate(order()).command;
    const original = tracker.update(first);
    assert.equal(tracker.update({...first}), original);
    for (const change of [{width: '211'}, {quantity: '3'}, {chroma: '0+0'}, {priceList: 'AGENCY'},
        {paper: {...paper, positionKey: 'paper_prices:82'}}, {lamination: ordinary},
        {operations: {CUTTING: {binary: true, value: false}}}]) {
        const previous = tracker.update(first);
        tracker.update(evaluate(order(change)).command);
        assert.equal(tracker.isCurrent(previous), false);
    }
    const beforeReset = tracker.update(first);
    assert.ok(tracker.update(first, true) > beforeReset);
    const beforeRevoke = tracker.update(first);
    tracker.update(null);
    assert.equal(tracker.isCurrent(beforeRevoke), false);
});

test('special film keys follow the reader limit in UTF-16 code units without changing the selection', () => {
    for (const key of ['a'.repeat(256), '😀'.repeat(128), 'a'.repeat(257), '😀'.repeat(128) + 'a']) {
        const lamination = {...special, row: {...special.row, materialKey: key}};
        const response = evaluate(order({lamination}));
        assert.equal(response.ready, key.length === 256);
        assert.equal(lamination.row.materialKey, key);
        assert.equal(lamination.kind, 'ROLL');
        if (key.length === 256) assert.equal(response.command.lamination.materialKey, key);
        else {
            assert.equal(response.command, null);
            assert.match(response.issues.lamination.message, /слишком длинный/);
        }
    }
});
