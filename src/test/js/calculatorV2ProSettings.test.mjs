import test from 'node:test';
import assert from 'node:assert/strict';
import {createProSettings} from '../../main/resources/static/js/calculator/v2/pro-settings.mjs';
import {evaluateStandardOrder, proRollWidths} from '../../main/resources/static/js/calculator/v2/standard-order.mjs';
import {resolveRollSelection, rollChoices, selectFilmIntent} from '../../main/resources/static/js/calculator/v2/capabilities.mjs';

const manualOverrides = ['sheetMm', 'intervalMm', 'productOrientation', 'rollWidthMm', 'longSheetMultiplier'];
const tech = {
    modes: [{mode: 'STANDARD', manualOverrides: []}, {mode: 'PRO', manualOverrides}],
    priceLists: ['STANDARD', 'AGENCY'],
    chromaOptions: [{code: '0+0'}],
    defaults: {productOrientations: ['AS_GIVEN', 'ROTATED_90']},
    finishingOperations: [{operation: 'CUTTING', quantityKind: 'BINARY'}]
};
const matte125 = {surface: 'MATTE', thicknessMicrons: 125, physicalWidthsMm: ['305'],
    standardProductionWidthMm: '305', standardProductionWidthAvailable: true,
    proConditionalWidthMm: '330'};
const matte32 = {surface: 'MATTE', thicknessMicrons: 32, physicalWidthsMm: ['305', '330'],
    standardProductionWidthMm: '330', standardProductionWidthAvailable: true};
const special = {materialKey: 'silk-feel', name: 'Silk Feel', thicknessMicrons: 28, physicalWidthMm: '330'};
const choices = rollChoices({catalogStatus: 'AVAILABLE', ordinary: [matte125, matte32], special: [special]});
const matte = thicknessMicrons => ({materialKey: 'ordinary:MATTE', thicknessMicrons});
const choice = (intent, manual) => resolveRollSelection(choices, intent, manual);
const order = (fields = {}) => ({
    width: '50', height: '90', quantity: '60', paper: {positionKey: 'paper_prices:81', expectedName: 'Synthetic',
        expectedDensityGsm: 300},
    mode: 'PRO', priceList: 'AGENCY', chroma: '0+0', operations: {CUTTING: {binary: true, value: true}},
    lamination: choice(matte(125)), ...fields
});
const evaluate = (input, config = tech) => evaluateStandardOrder(input, config, 'ready');

test('Pro AUTO omits all five fields and shares the order with Standard', () => {
    const pro = evaluate(order());
    const standard = evaluate(order({mode: 'STANDARD', manual: {intervalMm: '15'}}));
    assert.deepEqual(pro.command, {...standard.command, mode: 'PRO'});
    for (const key of ['sheetMm', 'intervalMm', 'overrides']) {
        assert.equal(Object.hasOwn(pro.command, key), false);
    }
});

test('each override is independent and all five use the established HTTP representation', () => {
    const manual = {sheetMm: {width: '450,00', height: '320.000000000000000001'}, intervalMm: '0,00',
        productOrientation: 'ROTATED_90', rollWidthMm: '330', longSheetMultiplier: '1,500000000000000001'};
    const expected = {sheetMm: {width: '450.00', height: '320.000000000000000001'}, intervalMm: '0.00',
        overrides: {productOrientation: 'ROTATED_90', rollWidthMm: '330', longSheetMultiplier: '1.500000000000000001'}};
    const encoded = evaluate(order({manual, lamination: choice(matte(125), '330')})).command;
    assert.deepEqual(encoded, {...evaluate(order()).command, ...expected});
    for (const [key, value] of Object.entries(manual)) {
        const input = order({manual: {[key]: value}, lamination: choice(matte(125), '330')});
        const fields = Object.hasOwn(expected, key) ? {[key]: expected[key]} : {overrides: {[key]: expected.overrides[key]}};
        assert.deepEqual(evaluate(input).command, {...evaluate(order()).command, ...fields});
    }
});

test('revoked mode or individual manual permission blocks a retained selection', () => {
    const active = order({manual: {intervalMm: '3'}});
    const revoked = evaluate(active, {...tech, modes: [{mode: 'PRO', manualOverrides: []}]});
    assert.equal(revoked.command, null);
    assert.match(revoked.issues.intervalMm.message, /недоступна/);
    assert.equal(active.manual.intervalMm, '3');
    assert.equal(evaluate(active, {...tech, modes: tech.modes.slice(0, 1)}).command, null);
});

test('reject invalid sheet sides, negative intervals, unsupported orientations and multipliers below one', () => {
    for (const [key, value] of Object.entries({
        sheetMm: {width: '0', height: '450'}, intervalMm: '-0.1',
        productOrientation: 'ROTATED_180', longSheetMultiplier: '0.999999999999999999'
    })) {
        const result = evaluate(order({manual: {[key]: value}}));
        assert.equal(result.command, null);
        assert.ok(result.issues[key], key);
    }
});

test('physical and conditional widths track the chosen material and thickness', () => {
    assert.deepEqual(proRollWidths(choices[0], matte125), [{value: '305', conditional: false}, {value: '330', conditional: true}]);
    assert.deepEqual(proRollWidths(choices[0], matte32), [{value: '305', conditional: false}, {value: '330', conditional: false}]);
    for (const [intent, width] of [[matte(125), '330'], [matte(32), '305'],
        [{materialKey: 'special:silk-feel', thicknessMicrons: 28, physicalWidthMm: '330'}, '330']]) {
        assert.equal(evaluate(order({manual: {rollWidthMm: width}, lamination: choice(intent, width)}))
            .command.overrides.rollWidthMm, width);
    }
    const changed = choice({materialKey: 'ordinary:GLOSSY', thicknessMicrons: 75}, '305');
    assert.equal(changed.status, 'UNCONFIRMED');
    assert.equal(evaluate(order({manual: {rollWidthMm: '305'}, lamination: changed})).command, null);
    assert.equal(choice(matte(125), '320').status, 'UNCONFIRMED');
});

test('a remaining physical 305 mm thin roll can be selected in Pro even if AUTO cannot use the catalog', () => {
    const limited = rollChoices({catalogStatus: 'CONFLICTING', ordinary: [{...matte32,
        physicalWidthsMm: ['305'], standardProductionWidthAvailable: false}], special: []});
    assert.equal(resolveRollSelection(limited, matte(32)).status, 'UNCONFIRMED');
    assert.equal(resolveRollSelection(limited, matte(32), '305').status, 'CONFIRMED');
    assert.equal(resolveRollSelection(limited, matte(32), '330').status, 'UNCONFIRMED');
});

test('cancelling roll lamination omits a previous width but keeps other manual values', () => {
    const result = evaluate(order({manual: {rollWidthMm: '330', intervalMm: '3'}, lamination: choice(null)}));
    assert.equal(result.command.intervalMm, '3');
    assert.equal(result.command.overrides, undefined);
});

test('seed only from the effective current Standard response, with individual and global AUTO reset', () => {
    for (const [intervalMm, height] of [['3', '487'], ['2.5', '450']]) {
        const state = createProSettings();
        state.enter({order: {sheetMm: {width: height === '450' ? '320' : '324', height}, intervalMm},
            production: {layout: {productOrientation: 'AS_GIVEN'}, price: {details: {longSheetMultiplier: '1'}}}});
        const roll = {material: choices[0], row: matte125};
        for (const key of manualOverrides) state.activate(key, roll);
        assert.equal(state.manual().sheetMm.height, height);
        assert.equal(state.manual().intervalMm, intervalMm);
        assert.equal(state.manual().rollWidthMm, '305');
        assert.equal(state.manual().productOrientation, 'AS_GIVEN');
        assert.equal(state.manual().longSheetMultiplier, '1');
        state.automatic('intervalMm');
        assert.equal(Object.hasOwn(state.manual(), 'intervalMm'), false);
        assert.equal(state.manual().sheetMm.height, height);
        state.invalidateSeed();
        state.activate('intervalMm', roll);
        assert.equal(state.manual().intervalMm, '');
        state.reset();
        assert.deepEqual(state.manual(), {});
    }
});

test('editing one manual value invalidates the effective response as a seed for other fields', () => {
    const state = createProSettings();
    state.enter({order: {sheetMm: {width: '324', height: '487'}, intervalMm: '3'},
        production: {layout: {productOrientation: 'ROTATED_90'}}});
    const roll = {};
    state.activate('sheetMm', roll);
    state.set('sheetMm', {width: '450', height: '320'});
    state.activate('productOrientation', roll);
    assert.deepEqual(state.manual(), {sheetMm: {width: '450', height: '320'}, productOrientation: ''});
});

test('equivalent decimal roll widths stay selected and preserve the original override', () => {
    for (const [intent, equivalent, different] of [
        [matte(125), '330.00', '330.000000000000000001'],
        [matte(32), '305.0', '305.000000000000000001'],
        [{materialKey: 'special:silk-feel', thicknessMicrons: 28, physicalWidthMm: '330.00'},
            '330.0', '330.000000000000000001']
    ]) {
        const lamination = choice(intent, equivalent);
        assert.equal(lamination.status, 'CONFIRMED');
        const result = evaluate(order({manual: {rollWidthMm: equivalent}, lamination}));
        assert.equal(result.command.overrides.rollWidthMm, equivalent);
        assert.equal(choice(intent, different).status, 'UNCONFIRMED');
        assert.equal(evaluate(order({manual: {rollWidthMm: different}, lamination})).command, null);
    }
});

test('effective Pro values can seed another setting after the Standard seed is invalidated', () => {
    const state = createProSettings();
    state.enter({order: {intervalMm: '3'}});
    state.set('sheetMm', {width: '324', height: '650'});
    state.activate('intervalMm', {}, {order: {intervalMm: '2.5'}});
    assert.equal(state.manual().intervalMm, '2.5');
});

test('explicit film choices use the smallest available gauge or retain a compatible gauge', () => {
    const [matteMaterial, silk] = choices;
    assert.equal(selectFilmIntent(matteMaterial, undefined, false).thicknessMicrons, 32);
    assert.equal(selectFilmIntent(matteMaterial, matte(125), false).thicknessMicrons, 125);
    assert.equal(selectFilmIntent(silk, matte(125), false).thicknessMicrons, 28);
    assert.equal(selectFilmIntent(matteMaterial, selectFilmIntent(silk, undefined, false), false).thicknessMicrons, 32);
    const limited = {...matteMaterial, rows: [{...matte32, standardProductionWidthAvailable: false}, matte125]};
    assert.equal(selectFilmIntent(limited, undefined, false).thicknessMicrons, 125);
    assert.equal(selectFilmIntent(limited, undefined, true).thicknessMicrons, 32);
    const ambiguous = {...silk, rows: [special, {...special, physicalWidthMm: '312'}]};
    assert.equal(selectFilmIntent(ambiguous, undefined, false).thicknessMicrons, undefined);
    assert.equal(selectFilmIntent(ambiguous, selectFilmIntent(silk, undefined, false), false).physicalWidthMm, '330');
});

test('direct orientation and width overrides disappear independently on Auto', () => {
    const state = createProSettings();
    state.set('productOrientation', 'ROTATED_90');
    state.set('rollWidthMm', '330.00');
    const before = evaluate(order({manual: state.manual(), lamination: choice(matte(125), '330.00')}));
    assert.deepEqual(before.command.overrides, {productOrientation: 'ROTATED_90', rollWidthMm: '330.00'});
    state.automatic('productOrientation');
    assert.deepEqual(evaluate(order({manual: state.manual()})).command.overrides, {rollWidthMm: '330.00'});
    state.automatic('rollWidthMm');
    assert.equal(evaluate(order({manual: state.manual()})).command.overrides, undefined);
});
