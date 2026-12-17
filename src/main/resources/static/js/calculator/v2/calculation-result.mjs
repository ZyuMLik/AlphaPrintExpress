import {decimal} from './calculation-client.mjs';
import {canViewBasis, selectedFullYield} from './calculation.mjs';
import {attachSheetDiagram} from './sheet-diagram.mjs';

const dash = '—';
export function local(value) {
    const [whole, fraction = ''] = value.split('.');
    const significant = fraction.replace(/0+$/, '');
    return significant ? whole + ',' + significant : whole;
}
export function groupInteger(value) {
    const digits = String(value);
    const sign = digits.startsWith('-') ? 1 : 0;
    const first = sign + ((digits.length - sign) % 3 || 3);
    return digits.slice(0, first) + digits.slice(first).replace(/\d{3}/g, '\u00a0$&');
}

export function money(value) {
    if (value == null) return dash;
    const [whole, fraction = ''] = value.split('.');
    return groupInteger(whole) + ',' + fraction.padEnd(2, '0') + ' ₽';
}

export function formatMass(value) {
    const negative = value.startsWith('-');
    const [grams, fractionalGrams = ''] = (negative ? value.slice(1) : value).split('.');
    // Choose the unit before rounding. For kilograms, move the decimal point three places left.
    const kilograms = grams.length > 3;
    const whole = kilograms ? grams.slice(0, -3) : grams;
    const fraction = kilograms ? grams.slice(-3) + fractionalGrams : fractionalGrams;
    const hundredths = BigInt(whole + fraction.slice(0, 2).padEnd(2, '0'))
        + ((fraction[2] ?? '0') >= '5' ? 1n : 0n);
    if (!negative && hundredths === 0n && /[1-9]/.test(fraction)) return '<\u00a00,01\u00a0г';
    const digits = hundredths.toString().padStart(3, '0');
    const amount = local(digits.slice(0, -2) + '.' + digits.slice(-2)).replace(/^\d+/, groupInteger);
    return (negative && hundredths !== 0n ? '-' : '') + amount + '\u00a0' + (kilograms ? 'кг' : 'г');
}

function positivePriceDifference(commercial, production) {
    const parts = [commercial, production].map(value => value.split('.'));
    const scale = Math.max(...parts.map(([, fraction = '']) => fraction.length));
    const [estimate, actual] = parts.map(([whole, fraction = '']) => BigInt(whole + fraction.padEnd(scale, '0')));
    const difference = estimate - actual;
    if (difference <= 0n) return null;
    const digits = difference.toString().padStart(scale + 1, '0');
    const amount = scale === 0 ? digits : local(digits.slice(0, -scale) + '.' + digits.slice(-scale));
    return amount.replace(/^\d+/, groupInteger);
}

const variantNames = {PRODUCTION: 'Производственный', COMMERCIAL: 'Коммерческий'};
const parameterSources = {AUTOMATIC: 'автовыбор', MANUAL: 'вручную'};
export const orientations = {AS_GIVEN: 'исходная', ROTATED_90: 'поворот 90°'};
export const operations = {
    CUTTING: 'Резка', ROUND_CORNERS: 'Скругление углов', BADGE_HOLE: 'Отверстие под бейдж',
    CREASING: 'Биговка', FOLDING: 'Фальцовка', PERFORATION: 'Перфорация', DRILLING: 'Сверление'
};
const massReasons = {
    MISSING_PAPER_DENSITY: 'плотность бумаги неизвестна',
    MISSING_AREAL_DENSITY: 'поверхностная плотность плёнки неизвестна',
    POUCH_MASS_UNSUPPORTED: 'масса пакета пока не рассчитывается',
    MISSING_LAMINATE_SPECIFICATION: 'нет спецификации плёнки',
    ROLL_COVERAGE_UNCONFIRMED: 'покрытие изделий плёнкой не подтверждено'
};
const statusText = {
    idle: 'Заказ ещё не рассчитан.',
    stale: 'Параметры изменились. Выполните расчёт снова.',
    pending: 'Выполняется расчёт…',
    session: 'Защита сессии обновлена. Проверьте доступность прайса и повторите расчёт.'
};
const httpText = {
    400: 'Сервер отклонил команду расчёта.',
    403: 'Расчёт недоступен с текущими правами.',
    413: 'Команда расчёта превышает допустимый размер.',
    415: 'Сервер не поддерживает формат команды.',
    422: 'Проверьте параметры заказа.',
    429: 'Слишком много запросов. Повторите попытку позже.',
    500: 'Сервер не смог выполнить расчёт.',
    503: 'Обязательные данные для расчёта временно недоступны.'
};
const errorText = {
    access: httpText[403],
    session: 'Не удалось восстановить сессию. Проверьте вход и повторите попытку.',
    response: 'Сервер вернул ответ в неожиданном формате.',
    technologyMismatch: 'Ответ сервера не соответствует технологическим параметрам заказа. Повторите расчёт.',
    network: 'Не удалось связаться с сервером. Проверьте подключение и повторите попытку.',
    cancelled: 'Расчёт прерван. Можно повторить попытку.',
    timeout: 'Сервер не ответил вовремя. Можно повторить попытку.'
};

function massText(measurement) {
    if (measurement == null) return 'Нет данных';
    switch (measurement.status) {
        case 'CONFIRMED': return formatMass(measurement.grams);
        case 'ESTIMATED': return formatMass(measurement.grams) + ' (оценка)';
        case 'NOT_APPLICABLE': return 'Не применяется';
        default: {
            const reasons = measurement.reasons.map(reason => massReasons[reason]).filter(Boolean);
            const status = measurement.status === 'INVALID_INPUT' ? 'Некорректные данные' : 'Недоступна';
            return reasons.length ? status + ' (' + reasons.join(', ') + ')' : status;
        }
    }
}

function collectDiagnostics(result, measurements = result?.mass) {
    if (!result) return [];
    return [result.diagnostics.filter(item => item.code !== 'COMMERCIAL_ASSUMPTION'),
        result.production.diagnostics, result.production.price.diagnostics,
        result.commercial.diagnostics, result.commercial.price.diagnostics, measurements.diagnostics].flat();
}

function decimalKey(value) {
    const key = value.includes('.') ? value.replace(/0+$/, '').replace(/\.$/, '') : value;
    return key === '-0' ? '0' : key;
}

function sameDecimal(left, right) {
    return decimal(left) && decimal(right) && decimalKey(left) === decimalKey(right);
}

function sameProjection(left, right) {
    if (left === right || sameDecimal(left, right)) return true;
    if (!left || !right || typeof left !== 'object' || typeof right !== 'object'
        || Array.isArray(left) !== Array.isArray(right)) return false;
    const keys = Object.keys(left);
    return keys.length === Object.keys(right).length && keys.every(key =>
        Object.hasOwn(right, key) && sameProjection(left[key], right[key]));
}

const isCompatibility = item => item.code === 'COMPATIBILITY_LAYOUT' && item.level === 'WARNING';

function pricePresentation(result, partial) {
    if (!result || result.commercial.status === 'NOT_APPLICABLE') return 'single';
    const {commercial, production, selection, diagnostics} = result;
    if (partial || !selection.productionSelectable || !selection.commercialSelectable
        || production.status !== 'PLANNED' || commercial.status !== 'PLANNED'
        || !production.layout || !commercial.layout) return 'separate';
    const actual = production.price.details;
    const alternate = commercial.price.details;
    if (!sameDecimal(actual?.totalRubles, alternate?.totalRubles)
        || !sameDecimal(actual?.pricePerProductRubles, alternate?.pricePerProductRubles)) return 'separate';

    // Both branches share order dimensions and interval. Compare their complete projections and rate tiers.
    const tiersPresent = [actual, alternate].every(details =>
        Object.hasOwn(details, 'printingMinimumSheets') && Object.hasOwn(details, 'laminationMinimumSheets'));
    return tiersPresent && !diagnostics.some(issue => issue.code === 'COMMERCIAL_ASSUMPTION')
        && sameProjection(production.layout, commercial.layout)
        && sameProjection(production.lamination ?? null, commercial.lamination ?? null)
        && sameProjection(production.price, commercial.price)
        && sameProjection(production.diagnostics.filter(item => !isCompatibility(item)),
            commercial.diagnostics.filter(item => !isCompatibility(item))) ? 'single' : 'shared';
}

export function attachCalculationResult(root, selectBasis) {
    const byId = id => root.querySelector('#cv2-' + id);
    const status = byId('result-status');
    const warning = byId('roll-warning');
    const priceNote = byId('price-inversion');
    const mass = byId('mass');
    mass.setAttribute('aria-label', 'Масса тиража');
    const list = byId('result-diagnostics');
    const breakdown = byId('breakdown');
    const breakdownTable = byId('breakdown-table');
    const section = root.querySelector('.cv2-price-line');
    const element = tag => root.ownerDocument.createElement(tag);
    const renderDiagram = attachSheetDiagram(byId('sheet-diagram'), local);
    const cards = {COMMERCIAL: byId('commercial'), PRODUCTION: byId('production'), FULL_YIELD: byId('full-yield')};
    for (const [basis, card] of Object.entries(cards)) {
        card.addEventListener('click', () => selectBasis(basis));
    }

    function renderBranch(result, basis, selectedBasis, reference, sharedPrice, full) {
        const card = cards[basis];
        const branch = basis === 'FULL_YIELD' ? full && {...result.production, price: full.price}
            : result?.[basis.toLowerCase()];
        card.disabled = !canViewBasis(result, basis);
        card.setAttribute('aria-pressed', String(Boolean(result && selectedBasis === basis)));
        const price = branch?.price.details;
        const layout = branch?.layout;
        const amount = card.querySelector('.cv2-basis-amount');
        amount.hidden = sharedPrice;
        amount.textContent = sharedPrice ? '' : price
            ? money(price.totalRubles) + ' · ' + money(price.pricePerProductRubles) + '/шт.'
            : branch?.status === 'NOT_APPLICABLE' ? 'Не применяется' : branch ? 'Цена недоступна' : dash;
        card.querySelector('[data-plan]').textContent = layout
            ? groupInteger(layout.requiredSheets) + ' лист. · ' + groupInteger(layout.capacity) + ' шт./лист'
            : branch?.status === 'NO_PLAN' ? 'План недоступен' : '';
        const width = branch?.lamination?.rollWidthMm;
        card.querySelector('[data-roll]').textContent = width == null ? '' :
            (basis === 'COMMERCIAL' ? 'Условный рулон ' : 'Фактический рулон ') + local(width) + ' мм';
        card.querySelector('[data-coefficient]').textContent = price ? 'Коэффициент листа ×' + local(price.longSheetMultiplier) : '';
        card.querySelector('[data-reference]').textContent = reference ? 'Справочный вариант' : '';
    }

    function renderBreakdown(commercial, production, hasCommercial) {
        byId('breakdown-commercial').hidden = !hasCommercial;
        const keys = Object.keys(operations).filter(key =>
            commercial?.finishingRubles[key] != null || production?.finishingRubles[key] != null);
        const lines = [
            ['Бумага', commercial?.paperRubles, production?.paperRubles],
            ['Печать', commercial?.printingRubles, production?.printingRubles],
            ['Ламинация', commercial?.laminationRubles, production?.laminationRubles],
            ...keys.map(key => [operations[key], commercial?.finishingRubles[key], production?.finishingRubles[key]]),
            ['До округления', commercial?.rawTotalRubles, production?.rawTotalRubles],
            ['Итого', commercial?.totalRubles, production?.totalRubles]
        ];
        breakdown.replaceChildren(...lines.map(([label, ...values]) => {
            const row = element('tr');
            const title = element('th');
            title.scope = 'row';
            title.textContent = label;
            row.append(title, ...(hasCommercial ? values : values.slice(1)).map(value => {
                const cell = element('td');
                cell.textContent = money(value);
                return cell;
            }));
            return row;
        }));
    }

    function renderPriceNote(result) {
        const {commercial, production, selection} = result ?? {};
        const commercialSheets = commercial?.layout?.requiredSheets;
        const productionSheets = production?.layout?.requiredSheets;
        const commercialPrice = commercial?.price.details;
        const productionPrice = production?.price.details;
        const difference = selection?.commercialSelectable && selection.productionSelectable
            && productionSheets > commercialSheets && commercialPrice && productionPrice
            ? positivePriceDifference(commercialPrice.totalRubles, productionPrice.totalRubles) : null;
        priceNote.hidden = difference == null;
        byId('price-inversion-difference').textContent = difference == null ? ''
            : 'Производственный вариант дешевле коммерческого на ' + difference + ' ₽.';
        const commercialMultiplier = commercialPrice?.longSheetMultiplier;
        const productionMultiplier = productionPrice?.longSheetMultiplier;
        const compareMultipliers = commercialMultiplier != null && productionMultiplier != null
            && local(commercialMultiplier) !== local(productionMultiplier);
        const listLine = (id, label, sheets, multiplier) => {
            byId(id).textContent = difference == null ? '' : label + ' — ' + groupInteger(sheets)
                + ' печ. лист.' + (compareMultipliers ? ', коэффициент ×' + local(multiplier) : '');
        };
        listLine('price-inversion-commercial', 'Коммерческий', commercialSheets, commercialMultiplier);
        listLine('price-inversion-production', 'Производственный', productionSheets, productionMultiplier);
    }

    function renderPlan(order, plan) {
        const layout = plan?.layout;
        const {coverageBand: band, feedOrientation: laminationFeed} = plan?.lamination ?? {};
        const coefficient = plan?.price.details?.longSheetMultiplier;
        const set = (id, value) => { byId('spec-' + id).textContent = value ?? dash; };
        const optional = (id, value) => {
            const field = byId('spec-' + id);
            field.parentElement.hidden = value == null;
            field.textContent = value ?? '';
        };

        set('sheet', order ? local(order.sheetMm.width) + ' × ' + local(order.sheetMm.height)
            + ' мм (' + parameterSources[order.sheetSource] + ')' : null);
        set('interval', order ? local(order.intervalMm) + ' мм (' + parameterSources[order.intervalSource] + ')' : null);
        set('capacity', layout ? groupInteger(layout.capacity) : null);
        set('sheets', layout ? groupInteger(layout.requiredSheets) : null);
        set('grid', layout ? groupInteger(layout.columns) + ' × ' + groupInteger(layout.rows) : null);
        const product = order?.productMm;
        const rotated = layout?.productOrientation === 'ROTATED_90';
        optional('product', layout ? local(rotated ? product.height : product.width)
            + ' × ' + local(rotated ? product.width : product.height) + ' мм' : null);
        optional('product-orientation', orientations[layout?.productOrientation]);
        optional('feed-orientation', orientations[layout?.feedOrientation]);
        optional('lamination-feed', laminationFeed !== layout?.feedOrientation ? orientations[laminationFeed] : null);
        optional('band', band ? band.axis + ': от ' + local(band.startMm) + ' мм, ширина ' + local(band.widthMm) + ' мм' : null);
        optional('multiplier', coefficient == null ? null : '×' + local(coefficient));
    }

    return ({phase, response: result, error}, basis = 'PRODUCTION') => {
        section.setAttribute('aria-busy', String(phase === 'pending'));
        const full = selectedFullYield(result, 'FULL_YIELD');
        const selected = selectedFullYield(result, basis);
        const order = selected ? {...result.order, quantity: selected.quantity} : result?.order;
        const measurements = selected?.mass ?? result?.mass;
        const labels = collectDiagnostics(result, measurements).concat(error?.problem?.diagnostics ?? [],
            result?.production.fullYield?.diagnostics ?? [], selected?.price.diagnostics ?? []);
        const partial = result && (!result.selection.productionSelectable
            || result.commercial.status === 'NO_PLAN'
            || (result.commercial.status === 'PLANNED' && !result.selection.commercialSelectable)
            || selected?.price.status === 'UNAVAILABLE'
            || ['DATA_UNAVAILABLE', 'INVALID_INPUT'].includes(measurements.total.status)
            || labels.some(item => item.level === 'ERROR'));
        status.textContent = result ? (partial ? 'Частичный результат.' : 'Расчёт выполнен.')
            + ' Тираж ' + groupInteger(order.quantity) + ' шт.'
            : error ? errorText[error.kind] ?? httpText[error.status] ?? 'Не удалось выполнить расчёт.' : statusText[phase];
        const commercial = basis === 'COMMERCIAL';
        const reference = result?.commercial.status === 'PLANNED' && !result.selection.commercialSelectable;
        const plan = selected ? {...result.production, price: selected.price}
            : commercial ? result?.commercial : result?.production;
        const selectable = selected ? selected.price.status === 'AVAILABLE'
            : commercial ? result?.selection.commercialSelectable : result?.selection.productionSelectable;
        const price = selectable ? plan.price.details : null;
        const referenceSelected = commercial && reference;
        const presentation = pricePresentation(result, partial);
        const sharedPrice = presentation === 'shared' && !full;
        const shownPrice = sharedPrice ? result.production.price.details : price;
        byId('price-label').textContent = sharedPrice ? 'Стоимость вариантов совпадает'
            : referenceSelected ? 'Справочный вариант' : 'Выбранная стоимость';
        byId('total').textContent = money(shownPrice?.totalRubles);
        byId('unit-price').textContent = shownPrice ? money(shownPrice.pricePerProductRubles) + '/шт.' : dash;
        renderBranch(result, 'COMMERCIAL', basis, reference, sharedPrice);
        renderBranch(result, 'PRODUCTION', basis, false, sharedPrice);
        const hasCommercial = presentation !== 'single';
        cards.COMMERCIAL.hidden = !hasCommercial;
        cards.PRODUCTION.querySelector('strong').textContent = full && !hasCommercial
            ? 'Заказанный тираж' : 'Производственный';
        cards.PRODUCTION.querySelector('[data-quantity]').textContent = full ? groupInteger(result.order.quantity) + ' шт.' : '';
        cards.COMMERCIAL.querySelector('[data-quantity]').textContent = full && hasCommercial
            ? groupInteger(result.order.quantity) + ' шт.' : '';
        cards.FULL_YIELD.hidden = !full;
        cards.FULL_YIELD.querySelector('strong').textContent = hasCommercial ? 'Полный производственный тираж' : 'Полный тираж';
        cards.FULL_YIELD.querySelector('[data-quantity]').textContent = full
            ? groupInteger(full.quantity) + ' шт. · +' + groupInteger(full.additionalQuantity) + ' изделий' : '';
        renderBranch(result, 'FULL_YIELD', basis, false, false, full);
        const bases = byId('bases');
        bases.hidden = !hasCommercial && !full;
        bases.toggleAttribute('data-three-variants', Boolean(full && hasCommercial));
        const fullNote = byId('full-yield-note');
        fullNote.hidden = !full;
        fullNote.textContent = full ? 'На рассчитанных производственных листах можно изготовить '
            + groupInteger(full.quantity) + ' изделий вместо ' + groupInteger(result.order.quantity)
            + ' без увеличения количества листов.' : '';
        const single = byId('single-plan');
        single.hidden = !result || hasCommercial || Boolean(full);
        const productionLayout = result?.production.layout;
        const actualWidth = result?.production.lamination?.rollWidthMm;
        single.textContent = productionLayout ? groupInteger(productionLayout.requiredSheets) + ' лист. · '
            + groupInteger(productionLayout.capacity) + ' шт./лист'
            + (actualWidth == null ? '' : ' · рулон ' + local(actualWidth) + ' мм')
            : 'Производственный план недоступен.';
        renderPriceNote(selected ? undefined : result);

        const difference = result?.diagnostics.find(item => item.code === 'COMMERCIAL_ASSUMPTION');
        warning.hidden = !difference;
        const widths = difference?.parameters;
        warning.textContent = difference ? difference.message + (decimal(widths.ASSUMED_WIDTH_MM) && decimal(widths.ACTUAL_WIDTH_MM)
            ? ' ' + local(widths.ASSUMED_WIDTH_MM) + ' / ' + local(widths.ACTUAL_WIDTH_MM) + ' мм.' : '') : '';
        function diagnosticRows(items) {
            const messages = new Set(items.map(item => (Object.hasOwn(variantNames, item.priceBasis)
                ? variantNames[item.priceBasis] + ' вариант. ' : '') + item.message));
            return [...messages].map(message => {
                const row = element('li');
                row.textContent = message;
                return row;
            });
        }
        const mainRows = diagnosticRows(labels.filter(item => !isCompatibility(item)));
        const technicalRows = diagnosticRows(labels.filter(isCompatibility));
        list.hidden = !mainRows.length;
        list.replaceChildren(...mainRows);
        const technical = byId('compatibility-diagnostics');
        technical.hidden = !technicalRows.length;
        technical.replaceChildren(...technicalRows);
        const planDetails = byId('plan-details');
        planDetails.hidden = !plan?.layout && !technicalRows.length;
        if (!result) planDetails.open = false;
        const basisLabel = byId('layout-basis');
        basisLabel.hidden = !result;
        basisLabel.textContent = selected ? cards.FULL_YIELD.querySelector('strong').textContent
            : result ? variantNames[basis] + (referenceSelected ? ' · справочно' : '') : '';
        renderPlan(order, plan);
        renderDiagram(phase, order, plan);
        mass.textContent = measurements ? massText(measurements.total) : dash;
        byId('mass-components').hidden = !measurements;
        byId('paper-mass').textContent = measurements ? massText(measurements.paper) : '';
        byId('laminate-mass').textContent = measurements ? massText(measurements.laminate) : '';
        byId('mass-accuracy').hidden = !['CONFIRMED', 'ESTIMATED'].includes(measurements?.total.status);
        breakdownTable.setAttribute('data-basis', result ? (selected ? 'PRODUCTION' : basis) : '');
        byId('breakdown-production').textContent = selected ? 'Полный тираж' : 'Произв.';
        renderBreakdown(result?.commercial.price.details,
            selected ? selected.price.details : result?.production.price.details, hasCommercial && !selected);
    };
}
