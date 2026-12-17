import {formatMass, groupInteger, local, money, operations, orientations} from './calculation-result.mjs';
import {selectedFullYield} from './calculation.mjs';
import {detectProductFormat} from './standard-order.mjs';

const dimensions = ({width, height}) => local(width) + ' × ' + local(height) + ' мм';
const binaryOperations = new Set(['CUTTING', 'ROUND_CORNERS', 'BADGE_HOLE']);
const specialFilmNames = {'silk-feel': 'Silk Feel', 'silk-feel-ultra-bond': 'Silk Feel Ultra Bond',
    holographic: 'голографическая'};

function laminationText(film) {
    if (film.kind === 'NONE') return 'Без ламинации';
    const material = film.kind === 'SPECIAL' && Object.hasOwn(specialFilmNames, film.materialKey)
        ? specialFilmNames[film.materialKey]
        : {MATTE: 'матовая', GLOSSY: 'глянцевая'}[film.surface];
    return ['Рулонная ламинация', material, film.thicknessMicrons + ' мкм', 'двусторонняя'].filter(Boolean).join(', ');
}

function orderLines({productMm, quantity, chroma}, {paper, lamination, operations: selectedOperations}) {
    const format = detectProductFormat(productMm.width, productMm.height);
    const reversed = format === 'other' ? detectProductFormat(productMm.height, productMm.width) : format;
    const name = reversed === 'cards' ? 'Визитки' : reversed === 'other' ? 'Изделие' : 'Изделие ' + reversed;
    const selected = Object.entries(operations).filter(([code]) => selectedOperations[code] > 0)
        .map(([code, label]) => binaryOperations.has(code) ? label : label + ' — ' + selectedOperations[code] + ' на изделие');
    return [
        name + ' · ' + dimensions(productMm) + ' · ' + groupInteger(quantity) + ' шт.',
        'Бумага — ' + paper.expectedName + ', ' + paper.expectedDensityGsm + ' г/м²',
        chroma === '0+0' ? 'Без печати (0+0)' : 'Цветность ' + chroma,
        laminationText(lamination),
        ...(selected.length ? ['Постпечатка — ' + selected.join(', ')] : [])
    ];
}

function productionText({order, production, mass, diagnostics}, lines) {
    const {layout, lamination} = production;
    const technologyWarnings = [...diagnostics, ...production.diagnostics].filter(issue =>
        issue.level === 'WARNING' && ['TECHNOLOGY', 'PLANNING'].includes(issue.stage)
        && (issue.priceBasis == null || issue.priceBasis === 'PRODUCTION') && issue.code !== 'COMMERCIAL_ASSUMPTION');
    const warnings = [...new Set(technologyWarnings.map(issue => issue.message))];
    const total = mass.total;
    return [
        ...lines,
        'Печатный лист — ' + dimensions(order.sheetMm),
        'Ориентация изделия — ' + orientations[layout.productOrientation],
        'Сетка — колонок ' + groupInteger(layout.columns) + ', рядов ' + groupInteger(layout.rows),
        'Вместимость — ' + groupInteger(layout.capacity) + ' шт./лист',
        'Печатных листов — ' + groupInteger(layout.requiredSheets),
        'Интервал — ' + local(order.intervalMm) + ' мм',
        'Подача при раскрое — ' + orientations[layout.feedOrientation],
        ...(lamination ? ['Фактический рулон — ' + local(lamination.rollWidthMm) + ' мм',
            'Подача в ламинатор — ' + orientations[lamination.feedOrientation]] : []),
        ...(['ESTIMATED', 'CONFIRMED'].includes(total.status)
            ? ['Расчётная масса тиража — ' + formatMass(total.grams) + (total.status === 'ESTIMATED' ? ' (оценка)' : '')] : []),
        ...warnings.map(message => 'Предупреждение — ' + message)
    ].join('\n');
}

export function copyTexts(result, basis, command) {
    if (!result || !command) return {};
    const full = selectedFullYield(result, basis);
    if (basis === 'FULL_YIELD' && !full) return {};
    const commercial = basis === 'COMMERCIAL';
    const selectable = commercial ? result.selection.commercialSelectable : result.selection.productionSelectable;
    const price = full ? (full.price.status === 'AVAILABLE' ? full.price.details : null) : selectable
        ? (commercial ? result.commercial : result.production).price.details : null;
    const {production, commercial: estimate} = result;
    const paperIssues = [...result.diagnostics, ...production.diagnostics, ...production.price.diagnostics,
        ...estimate.diagnostics, ...estimate.price.diagnostics, ...(full?.price.diagnostics ?? []),
        ...(full?.diagnostics ?? [])];
    const profileUnknown = paperIssues.some(issue => issue.code === 'PAPER_PROFILE_UNAVAILABLE');
    const paperStale = paperIssues.some(issue => issue.code === 'STALE_PAPER_SELECTION');
    const order = full ? {...result.order, quantity: full.quantity} : result.order;
    const lines = orderLines(order, command);
    return {
        client: price && [...lines, 'Цена изделия — ' + money(price.pricePerProductRubles),
            'Стоимость тиража — ' + money(price.totalRubles)].join('\n'),
        production: production.status === 'PLANNED' && !profileUnknown && !paperStale && productionText({...result, order, mass: full?.mass ?? result.mass}, lines),
        profileUnknown,
        paperStale
    };
}

export function attachOrderCopy(root, clipboard = root.ownerDocument.defaultView?.navigator.clipboard) {
    const byId = id => root.querySelector('#cv2-copy-' + id);
    const status = byId('status');
    const fallback = byId('fallback');
    const manual = byId('manual');
    const buttons = {client: byId('client'), production: byId('production')};
    let texts = {};
    let writing = false;

    function clearFeedback() {
        status.textContent = '';
        manual.value = '';
        fallback.hidden = true;
    }

    function updateButtons() {
        buttons.client.disabled = writing || !texts.client;
        buttons.production.disabled = writing || !texts.production;
    }

    for (const [kind, button] of Object.entries(buttons)) {
        button.addEventListener('click', async () => {
            const current = texts;
            const text = current[kind];
            if (!text || writing) return;
            clearFeedback();
            writing = true;
            updateButtons();
            try {
                await clipboard.writeText(text);
                if (texts === current) status.textContent = 'Текст скопирован.';
            } catch {
                if (texts !== current) return;
                status.textContent = 'Буфер обмена недоступен. Скопируйте выделенный текст вручную.';
                manual.value = text;
                fallback.hidden = false;
                manual.focus();
                manual.select();
            } finally {
                writing = false;
                updateButtons();
            }
        });
    }

    return (result, basis, command) => {
        clearFeedback();
        texts = copyTexts(result, basis, command);
        updateButtons();
        byId('client-hint').textContent = !result ? 'После расчёта' : texts.client ? 'Цена и параметры'
            : 'Нет окончательной цены выбранного варианта';
        byId('production-hint').textContent = !result ? 'После расчёта' : texts.production ? 'Листы и раскладка'
            : texts.paperStale ? 'Обновите справочник бумаги и подтвердите тарифную позицию заново'
                : texts.profileUnknown ? 'Физический профиль бумаги не подтверждён' : 'Нет подтверждённого производственного плана';
    };
}
