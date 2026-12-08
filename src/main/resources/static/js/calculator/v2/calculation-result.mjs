import {decimal} from './calculation-client.mjs';
import {attachSheetDiagram} from './sheet-diagram.mjs';

const dash = '—';
function local(value) {
    const [whole, fraction = ''] = value.split('.');
    const significant = fraction.replace(/0+$/, '');
    return significant ? whole + ',' + significant : whole;
}
function money(value) {
    if (value == null) return dash;
    const [whole, fraction = ''] = value.split('.');
    return whole + ',' + fraction.padEnd(2, '0') + ' ₽';
}

const variantNames = {PRODUCTION: 'Производственный', COMMERCIAL: 'Коммерческий'};
const parameterSources = {AUTOMATIC: 'автовыбор', MANUAL: 'вручную'};
const orientations = {AS_GIVEN: 'исходная', ROTATED_90: 'поворот 90°'};
const operations = {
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
        case 'CONFIRMED': return local(measurement.grams) + ' г';
        case 'ESTIMATED': return local(measurement.grams) + ' г (оценка)';
        case 'NOT_APPLICABLE': return 'Не применяется';
        default: {
            const reasons = measurement.reasons.map(reason => massReasons[reason]).filter(Boolean);
            const status = measurement.status === 'INVALID_INPUT' ? 'Некорректные данные' : 'Недоступна';
            return reasons.length ? status + ' (' + reasons.join(', ') + ')' : status;
        }
    }
}

function collectDiagnostics(result) {
    if (!result) return [];
    return [result.diagnostics.filter(item => item.code !== 'COMMERCIAL_ASSUMPTION'),
        result.production.diagnostics, result.production.price.diagnostics,
        result.commercial.diagnostics, result.commercial.price.diagnostics, result.mass.diagnostics].flat();
}

export function attachCalculationResult(root) {
    const byId = id => root.querySelector('#cv2-' + id);
    const status = byId('result-status');
    const warning = byId('roll-warning');
    const list = byId('result-diagnostics');
    const breakdown = byId('breakdown');
    const section = root.querySelector('.cv2-price-line');
    const element = tag => root.ownerDocument.createElement(tag);
    const renderDiagram = attachSheetDiagram(byId('sheet-diagram'), local);

    function renderBranch(id, branch, selectable) {
        const card = byId(id);
        const price = branch?.price.details;
        const layout = branch?.layout;
        card.querySelector('.cv2-basis-amount').textContent = price
            ? money(price.totalRubles) + ' · ' + money(price.pricePerProductRubles) + '/шт.'
            : branch?.status === 'NOT_APPLICABLE' ? 'Не применяется' : branch ? 'Цена недоступна' : dash;
        card.querySelector('[data-plan]').textContent = layout
            ? layout.requiredSheets + ' лист. · ' + layout.capacity + ' шт./лист'
            : branch?.status === 'NO_PLAN' ? 'План недоступен' : '';
        const width = branch?.lamination?.rollWidthMm;
        card.querySelector('[data-roll]').textContent = width == null ? '' :
            (id === 'commercial' ? 'Условный рулон ' : 'Фактический рулон ') + local(width) + ' мм';
        card.classList.toggle('cv2-reference-price', Boolean(price && !selectable));
        if (price && !selectable) card.querySelector('[data-roll]').append(' · Справочная цена');
    }

    function renderBreakdown(commercial, production) {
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
            row.append(title, ...values.map(value => {
                const cell = element('td');
                cell.textContent = money(value);
                return cell;
            }));
            return row;
        }));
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
        set('capacity', layout?.capacity);
        set('sheets', layout?.requiredSheets);
        set('grid', layout ? layout.columns + ' × ' + layout.rows : null);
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

    return ({phase, response: result, error}) => {
        section.setAttribute('aria-busy', String(phase === 'pending'));
        const labels = collectDiagnostics(result).concat(error?.problem?.diagnostics ?? []);
        const partial = result && (!result.selection.productionSelectable
            || result.commercial.status === 'NO_PLAN'
            || (result.commercial.status === 'PLANNED' && !result.selection.commercialSelectable)
            || ['DATA_UNAVAILABLE', 'INVALID_INPUT'].includes(result.mass.total.status)
            || labels.some(item => item.level === 'ERROR'));
        status.textContent = result ? (partial ? 'Частичный результат.' : 'Расчёт выполнен.')
            : error ? errorText[error.kind] ?? httpText[error.status] ?? 'Не удалось выполнить расчёт.' : statusText[phase];
        const selected = result?.selection.selectedTotalRubles;
        byId('total').textContent = money(selected);
        byId('unit-price').textContent = selected == null ? dash :
            money(result.production.price.details.pricePerProductRubles) + '/шт.';
        renderBranch('commercial', result?.commercial, result?.selection.commercialSelectable);
        renderBranch('production', result?.production, result?.selection.productionSelectable);

        const difference = result?.diagnostics.find(item => item.code === 'COMMERCIAL_ASSUMPTION');
        warning.hidden = !difference;
        const widths = difference?.parameters;
        warning.textContent = difference ? difference.message + (decimal(widths.ASSUMED_WIDTH_MM) && decimal(widths.ACTUAL_WIDTH_MM)
            ? ' ' + local(widths.ASSUMED_WIDTH_MM) + ' / ' + local(widths.ACTUAL_WIDTH_MM) + ' мм.' : '') : '';
        const messages = new Set(labels.map(item => (Object.hasOwn(variantNames, item.priceBasis)
            ? variantNames[item.priceBasis] + ' вариант. ' : '') + item.message));
        list.hidden = !messages.size;
        list.replaceChildren(...[...messages].map(message => {
            const row = element('li');
            row.textContent = message;
            return row;
        }));
        const plan = result?.selection.requestedBasis === 'COMMERCIAL' ? result.commercial : result?.production;
        renderPlan(result?.order, plan);
        renderDiagram(phase, result?.order, plan);
        byId('mass').textContent = result ? massText(result.mass.total) : dash;
        byId('mass-components').hidden = !result;
        byId('paper-mass').textContent = result ? massText(result.mass.paper) : '';
        byId('laminate-mass').textContent = result ? massText(result.mass.laminate) : '';
        renderBreakdown(result?.commercial.price.details, result?.production.price.details);
    };
}
