import test from 'node:test';
import assert from 'node:assert/strict';
import {attachOrderCopy, copyTexts} from '../../main/resources/static/js/calculator/v2/order-copy.mjs';
import {createCalculation} from '../../main/resources/static/js/calculator/v2/calculation.mjs';

const command = {mode: 'STANDARD', priceList: 'STANDARD', paper: {expectedName: 'Синтетическая бумага', expectedDensityGsm: 300},
    lamination: {kind: 'ORDINARY', surface: 'MATTE', thicknessMicrons: 125}, operations: {CUTTING: 1, CREASING: 2}};
const price = (unit, total) => ({details: {pricePerProductRubles: unit, totalRubles: total}, diagnostics: []});
const fixture = {
    order: {productMm: {width: '50', height: '90'}, sheetMm: {width: '324', height: '487'},
        quantity: 60, chroma: '4+0', intervalMm: '2.5'},
    selection: {productionSelectable: true, commercialSelectable: true},
    commercial: {status: 'PLANNED', price: price('1.7', '102'), lamination: {rollWidthMm: '330'}, diagnostics: []},
    production: {status: 'PLANNED', price: price('2', '120'), diagnostics: [],
        layout: {capacity: '27', columns: 3, rows: 9, requiredSheets: 3, productOrientation: 'ROTATED_90', feedOrientation: 'AS_GIVEN'},
        lamination: {rollWidthMm: '305', feedOrientation: 'AS_GIVEN'}},
    mass: {total: {status: 'ESTIMATED', grams: '155.25'}},
    diagnostics: [
        {level: 'WARNING', stage: 'TECHNOLOGY', code: 'SRA3_SHEET_OVERRIDE', message: 'Проверьте формат бумаги.'},
        {level: 'WARNING', stage: 'PLANNING', code: 'COMMERCIAL_ASSUMPTION', priceBasis: 'COMMERCIAL', message: 'Условный рулон 330 мм.'}
    ]
};

test('customer receives the selected exact prices, production always receives the production plan', () => {
    const actual = copyTexts(fixture, 'PRODUCTION', command);
    const estimated = copyTexts(fixture, 'COMMERCIAL', command);
    assert.match(actual.client, /Визитки · 50 × 90 мм · 60 шт./);
    assert.match(actual.client, /Синтетическая бумага, 300 г\/м²/);
    assert.match(actual.client, /Рулонная ламинация, матовая, 125 мкм, двусторонняя/);
    assert.match(actual.client, /Резка, Биговка — 2 на изделие/);
    assert.match(actual.client, /2,00 ₽\nСтоимость тиража — 120,00 ₽$/);
    assert.match(estimated.client, /1,70 ₽\nСтоимость тиража — 102,00 ₽$/);
    assert.doesNotMatch(estimated.client, /Печатных|раскладка|305|330|коэффициент|STANDARD|Предупреждение/);
    assert.equal(estimated.production, actual.production);
    for (const expected of ['колонок 3, рядов 9','27 шт./лист','Печатных листов — 3','Интервал — 2,5 мм',
        'Фактический рулон — 305 мм','155,25\u00a0г (оценка)','Проверьте формат бумаги.']) {
        assert.ok(actual.production.includes(expected), expected);
    }
    assert.doesNotMatch(actual.production, /330|₽|коэффициент/);
});

test('formats Pro, Agency, no printing, no laminate, exact capacity and zero prices', () => {
    const response = structuredClone(fixture);
    response.order.chroma = '0+0';
    response.order.intervalMm = '0.00';
    response.order.sheetMm.height = '650.000000000000000001';
    response.production.layout.capacity = '10000000200000001';
    response.production.lamination = null;
    response.production.price = price('0', '0');
    response.mass.total = {status: 'DATA_UNAVAILABLE'};
    const order = {...command, mode: 'PRO', priceList: 'AGENCY', lamination: {kind: 'NONE'}};
    const zero = copyTexts(response, 'PRODUCTION', order);
    assert.match(zero.client, /Без печати \(0\+0\)\nБез ламинации/);
    assert.match(zero.client, /Стоимость тиража — 0,00 ₽/);
    assert.doesNotMatch(zero.client, /AGENCY|Агентск/);
    assert.match(zero.production, /324 × 650,000000000000000001 мм/);
    assert.match(zero.production, /10\u00a0000\u00a0000\u00a0200\u00a0000\u00a0001 шт.\/лист/);
    assert.match(zero.production, /Интервал — 0 мм/);
    assert.doesNotMatch(zero.production, /масса/);
    response.production.price = price('9007199254740993.0001', '9007199254740993.0002');
    assert.match(copyTexts(response, 'PRODUCTION', order).client, /9\u00a0007\u00a0199\u00a0254\u00a0740\u00a0993,0002 ₽/);
});

test('copied prices, quantities and production mass use the displayed precision', () => {
    const response = structuredClone(fixture);
    response.order.quantity = 56700;
    response.production.layout.requiredSheets = 2100;
    response.production.price = price('1000', '56700000');
    response.commercial.price = price('999.9', '56694330');
    response.mass.total = {status: 'ESTIMATED', grams: '24.997896'};
    const actual = copyTexts(response, 'PRODUCTION', command);
    assert.match(actual.client, /56\u00a0700 шт\./);
    assert.match(actual.client, /Цена изделия — 1\u00a0000,00 ₽\nСтоимость тиража — 56\u00a0700\u00a0000,00 ₽$/);
    assert.match(actual.production, /Печатных листов — 2\u00a0100\n/);
    assert.match(actual.production, /Расчётная масса тиража — 25\u00a0г \(оценка\)/);
    const commercial = copyTexts(response, 'COMMERCIAL', command);
    assert.match(commercial.client, /Цена изделия — 999,90 ₽\nСтоимость тиража — 56\u00a0694\u00a0330,00 ₽$/);
    assert.equal(commercial.production, actual.production);
    response.mass.total = {status: 'CONFIRMED', grams: '0.00001'};
    assert.match(copyTexts(response, 'PRODUCTION', command).production, /<\u00a00,01\u00a0г/);
    response.mass.total = {status: 'ESTIMATED', grams: '1005'};
    assert.match(copyTexts(response, 'PRODUCTION', command).production, /1,01\u00a0кг \(оценка\)/);
    assert.equal(response.mass.total.grams, '1005');
});

test('copy availability keeps reference prices, missing price and unknown production profile separate', () => {
    const response = structuredClone(fixture);
    response.selection.productionSelectable = false;
    assert.equal(copyTexts(response, 'PRODUCTION', command).client, null);
    assert.ok(copyTexts(response, 'PRODUCTION', command).production);
    assert.ok(copyTexts(response, 'COMMERCIAL', command).client);
    response.diagnostics.push({code: 'PAPER_PROFILE_UNAVAILABLE'});
    assert.equal(copyTexts(response, 'PRODUCTION', command).production, false);
    response.production.status = 'NO_PLAN';
    response.selection.commercialSelectable = false;
    const reference = copyTexts(response, 'COMMERCIAL', command);
    assert.equal(reference.client, null);
    assert.equal(reference.production, false);
});

function copyView(clipboard) {
    const elements = new Map();
    const root = {querySelector: id => {
        if (!elements.has(id)) elements.set(id, {
            addEventListener(_type, callback) { this.click = callback; },
            focus() { this.focused = true; }, select() { this.selected = true; }
        });
        return elements.get(id);
    }};
    return {get: name => root.querySelector('#cv2-copy-' + name), render: attachOrderCopy(root, clipboard)};
}

test('clipboard success and denial use only explicit clicks and cannot revive retired feedback', async () => {
    const writes = [];
    let next;
    const {get, render} = copyView({writeText(text) {
        writes.push(text);
        return next;
    }});
    render(fixture, 'COMMERCIAL', command);
    assert.deepEqual(writes, []);
    await get('client').click();
    assert.match(writes[0], /102,00 ₽/);
    assert.equal(get('status').textContent, 'Текст скопирован.');

    const failed = Promise.withResolvers();
    next = failed.promise;
    const click = get('production').click();
    failed.reject(new Error('Denied'));
    await click;
    assert.match(get('status').textContent, /недоступен/);
    assert.equal(get('manual').value, writes[1]);
    assert.ok(get('manual').focused && get('manual').selected);

    for (const settle of ['resolve', 'reject']) {
        const obsolete = Promise.withResolvers();
        next = obsolete.promise;
        const old = get('production').click();
        render(undefined);
        obsolete[settle]();
        await old;
        assert.equal(get('manual').value, '');
        assert.equal(get('status').textContent, '');
        assert.equal(get('fallback').hidden, true);
        assert.ok(get('client').disabled && get('production').disabled);
        render(fixture, 'PRODUCTION', command);
    }
});

test('the accepted response keeps its original sent command across selection and drops it on reset', async () => {
    const deferred = Promise.withResolvers();
    let rendered;
    let sent;
    const calculation = createCalculation({calculate(command) { sent = command; return deferred.promise; }},
        (_state, basis, command) => { rendered = {basis, command}; }, () => {});
    const original = structuredClone(command);
    calculation.update({command: original, revision: 1});
    const pending = calculation.submit();
    original.paper.expectedName = 'Изменённый черновик';
    deferred.resolve(fixture);
    await pending;
    assert.equal(rendered.command, sent);
    assert.equal(sent.paper.expectedName, command.paper.expectedName);
    calculation.selectBasis('COMMERCIAL');
    assert.deepEqual(rendered, {basis: 'COMMERCIAL', command: sent});
    calculation.update(null, true);
    assert.equal(rendered.command, undefined);
});

test('stale paper in the order or either branch blocks the production text until reconfirmation', () => {
    const {get, render} = copyView({writeText() { assert.fail('Unexpected write'); }});
    const stale = {code: 'STALE_PAPER_SELECTION', level: 'ERROR', stage: 'PRICING'};
    const cases = [
        [{expectedName: 'Прежнее название'}, result => result.diagnostics],
        [{expectedDensityGsm: 299}, result => result.production.diagnostics],
        [{expectedName: 'Прежнее название', expectedDensityGsm: 299}, result => result.production.price.diagnostics],
        [{expectedDensityGsm: 299}, result => result.commercial.diagnostics],
        [{expectedName: 'Прежнее название'}, result => result.commercial.price.diagnostics]
    ];
    for (const [paper, diagnostics] of cases) {
        const response = structuredClone(fixture);
        response.selection.productionSelectable = response.selection.commercialSelectable = false;
        diagnostics(response).push(stale);
        const sent = {...command, paper: {positionKey: 'paper_prices:8', ...command.paper, ...paper}};
        const result = copyTexts(response, 'PRODUCTION', sent);
        assert.equal(result.production, false);
        assert.equal(result.client, null);
        render(response, 'COMMERCIAL', sent);
        assert.ok(get('production').disabled && get('client').disabled);
        assert.match(get('production-hint').textContent, /Обновите справочник.*подтвердите тарифную позицию/);
    }

    const noRate = structuredClone(fixture);
    noRate.production.price = {status: 'UNAVAILABLE', diagnostics: [{code: 'MISSING_RATE', field: 'chroma'}]};
    noRate.selection.productionSelectable = false;
    render(noRate, 'PRODUCTION', command);
    assert.equal(get('production').disabled, false);
    assert.equal(get('client').disabled, true);
    render(fixture, 'PRODUCTION', command);
    assert.equal(get('production').disabled, false);
    assert.equal(get('client').disabled, false);
});

test('one Clipboard write owns both buttons across card switches, order changes and reset', async t => {
    for (const [kind, settle] of [['client', 'resolve'], ['production', 'reject']]) {
        await t.test(kind, async () => {
            const writes = [];
            const first = Promise.withResolvers();
            const {get, render} = copyView({writeText(text) {
                writes.push(text);
                return writes.length === 1 ? first.promise : Promise.resolve();
            }});
            const calculation = createCalculation({calculate() { return Promise.resolve(fixture); }},
                (state, basis, sent) => render(state.response, basis, sent), () => {});
            calculation.update({command, revision: 1});
            await calculation.submit();
            const pending = get(kind).click();
            async function assertLocked() {
                assert.ok(get('client').disabled && get('production').disabled);
                await get('client').click();
                await get('production').click();
                assert.equal(writes.length, 1);
            }
            await assertLocked();
            calculation.selectBasis('COMMERCIAL');
            await assertLocked();
            calculation.update({command: {...command, mode: 'PRO'}, revision: 2});
            await assertLocked();
            calculation.update(null, true);
            await assertLocked();
            calculation.update({command, revision: 3});
            await calculation.submit();
            calculation.selectBasis('COMMERCIAL');
            await assertLocked();

            first[settle]();
            await pending;
            assert.equal(writes.length, 1);
            assert.equal(get('status').textContent, '');
            assert.equal(get('manual').value, '');
            assert.equal(get('fallback').hidden, true);
            assert.ok(!get('client').disabled && !get('production').disabled);
            await get('client').click();
            assert.equal(writes.length, 2);
            assert.match(writes[1], /102,00 ₽/);
            assert.equal(get('status').textContent, 'Текст скопирован.');
        });
    }
});

test('copy Full Yield uses its price and mass with the same physical production plan', () => {
    const response = structuredClone(fixture);
    response.production.fullYield = {status: 'CALCULATED', quantity: 81, additionalQuantity: 21,
        price: {status: 'AVAILABLE', ...price('1.7', '137.7')},
        mass: {total: {status: 'ESTIMATED', grams: '209.5875'}}, diagnostics: []};
    const full = copyTexts(response, 'FULL_YIELD', command);
    assert.match(full.client, /81 шт\./);
    assert.match(full.client, /Цена изделия — 1,70 ₽\nСтоимость тиража — 137,70 ₽$/);
    assert.doesNotMatch(full.client, /Печатный лист|Печатных листов|рулон — 305/);
    assert.match(full.production, /81 шт\./);
    assert.match(full.production, /Печатных листов — 3/);
    assert.match(full.production, /Фактический рулон — 305 мм/);
    assert.match(full.production, /209,59\sг/);
    assert.match(full.production, /Биговка — 2 на изделие/);
    assert.match(copyTexts(response, 'PRODUCTION', command).client, /60 шт\./);
    assert.match(copyTexts(response, 'COMMERCIAL', command).production, /60 шт\./);
    response.production.fullYield.price = {status: 'UNAVAILABLE', details: null, diagnostics: []};
    assert.equal(copyTexts(response, 'FULL_YIELD', command).client, null);
    assert.ok(copyTexts(response, 'FULL_YIELD', command).production);
    response.production.fullYield.mass.total = {status: 'DATA_UNAVAILABLE'};
    assert.doesNotMatch(copyTexts(response, 'FULL_YIELD', command).production, /масса/);
    response.diagnostics.push({code: 'STALE_PAPER_SELECTION'});
    assert.equal(copyTexts(response, 'FULL_YIELD', command).production, false);
    response.production.status = 'NO_PLAN';
    assert.deepEqual(copyTexts(response, 'FULL_YIELD', command), {});
});
