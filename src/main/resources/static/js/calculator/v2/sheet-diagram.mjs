const svgNamespace = 'http://www.w3.org/2000/svg';
const maxPieces = 96;
const tolerance = 1e-8;

function fits(start, span, limit) {
    return Number.isFinite(start) && Number.isFinite(span) && start >= 0 && span > 0
        && start + span <= limit + tolerance;
}

function geometry(order, {layout, lamination}) {
    const {sheetMm, productMm} = order;
    const displayRotated = Number(sheetMm.height) > Number(sheetMm.width);
    const maxWidth = displayRotated ? 220 : 194;
    const maxHeight = displayRotated ? 194 : 220;
    const scale = Math.min(maxWidth / Number(sheetMm.width), maxHeight / Number(sheetMm.height));
    const mm = value => Number(value) * scale;
    const sheet = {width: mm(sheetMm.width), height: mm(sheetMm.height)};
    if (!fits(0, sheet.width, maxWidth) || !fits(0, sheet.height, maxHeight)
        || Math.min(sheet.width, sheet.height) < 1) return null;

    const {columns, rows, firstProductXMm, firstProductYMm, columnStepMm, rowStepMm, productOrientation} = layout;
    if (layout.coordinates !== 'PHYSICAL_SHEET' || !Number.isInteger(columns) || columns < 1
        || !Number.isInteger(rows) || rows < 1 || !['AS_GIVEN', 'ROTATED_90'].includes(productOrientation)) return null;

    const rotated = productOrientation === 'ROTATED_90';
    const width = mm(rotated ? productMm.height : productMm.width);
    const height = mm(rotated ? productMm.width : productMm.height);
    const x = mm(firstProductXMm);
    const y = mm(firstProductYMm);
    const dx = mm(columnStepMm);
    const dy = mm(rowStepMm);
    const spanX = width + (columns - 1) * dx;
    const spanY = height + (rows - 1) * dy;
    if (!(width > 0 && height > 0 && dx >= 0 && dy >= 0)
        || (columns > 1 && dx + tolerance < width) || (rows > 1 && dy + tolerance < height)
        || !fits(x, spanX, sheet.width) || !fits(y, spanY, sheet.height)) return null;

    let band;
    if (lamination) {
        const {axis, startMm, widthMm} = lamination.coverageBand;
        const start = mm(startMm);
        const span = mm(widthMm);
        if (!['X', 'Y'].includes(axis) || !fits(start, span, axis === 'X' ? sheet.width : sheet.height)) return null;
        band = axis === 'X' ? {x: start, y: 0, width: span, height: sheet.height}
            : {x: 0, y: start, width: sheet.width, height: span};
    }
    const simplified = rows > Math.floor(maxPieces / columns) || Math.min(width, height) < 2;
    return {sheet, band, x, y, width, height, dx, dy, spanX, spanY, columns, rows, simplified, displayRotated};
}

const diagramStatus = {
    idle: 'Рассчитайте заказ, чтобы увидеть раскладку.',
    pending: 'Раскладка рассчитывается…',
    stale: 'Рассчитайте раскладку с новыми параметрами.',
    session: 'Повторите расчёт, чтобы увидеть раскладку.',
    error: 'Раскладка недоступна.'
};

export function attachSheetDiagram(figure, format) {
    const svg = figure.querySelector('svg');
    const caption = figure.querySelector('figcaption');
    const document = figure.ownerDocument;

    function node(tag, attributes = {}, text) {
        const element = document.createElementNS(svgNamespace, tag);
        for (const [name, value] of Object.entries(attributes)) element.setAttribute(name, value);
        if (text !== undefined) element.textContent = text;
        return element;
    }

    function dimension(value, axis) {
        const label = format(value) + ' мм';
        return label.length <= 16 ? label : axis;
    }

    return (phase, order, plan) => {
        const drawing = order && plan?.status === 'PLANNED' && geometry(order, plan);
        // The hidden attribute on SVG is set explicitly because SVGElement has no HTML hidden reflection.
        svg.toggleAttribute('hidden', !drawing);
        if (!drawing) {
            svg.replaceChildren();
            svg.toggleAttribute('data-visual-rotation', false);
            caption.hidden = false;
            caption.textContent = plan?.status === 'PLANNED' ? 'Геометрию нельзя отобразить в масштабе.'
                : order ? 'План выбранного варианта недоступен.' : diagramStatus[phase] ?? diagramStatus.error;
            return;
        }

        const {sheet, band, x, y, width, height, dx, dy, spanX, spanY, columns, rows, simplified, displayRotated} = drawing;
        const shown = displayRotated ? {width: sheet.height, height: sheet.width} : sheet;
        const left = 28 + (220 - shown.width) / 2;
        const top = 34 + Math.max(0, (94 - shown.height) / 2);
        const right = left + shown.width;
        const bottom = top + shown.height;
        const centerX = left + shown.width / 2;
        const centerY = top + shown.height / 2;
        const commercial = plan.basis === 'COMMERCIAL';
        const title = commercial ? 'Коммерческая раскладка чистовых изделий' : 'Производственная раскладка чистовых изделий';
        const elements = [node('title', {id: 'cv2-sheet-title'}, title),
            node('rect', {x: left, y: top, ...shown, class: 'cv2-sheet-outline'})];

        const rect = ({x, y, width, height}, className) => {
            const box = displayRotated ? {x: sheet.height - y - height, y: x, width: height, height: width}
                : {x, y, width, height};
            return node('rect', {...box, x: left + box.x, y: top + box.y, class: className});
        };
        if (band) elements.push(rect(band, 'cv2-sheet-film'));
        if (simplified) {
            elements.push(rect({x, y, width: spanX, height: spanY}, 'cv2-sheet-grid-area'));
        } else {
            for (let row = 0; row < rows; row++) {
                for (let column = 0; column < columns; column++) {
                    elements.push(rect({x: x + column * dx, y: y + row * dy, width, height}, 'cv2-sheet-piece'));
                }
            }
        }

        elements.push(node('path', {class: 'cv2-dimension-line',
            d: `M${left} ${top - 12}v8m0 -4H${right}m0 -4v8M${left - 9} ${top}h8m-4 0V${bottom}m-4 0h8`}),
        node('text', {x: centerX, y: top - 13}, dimension(displayRotated ? order.sheetMm.height : order.sheetMm.width, displayRotated ? 'Высота' : 'Ширина')),
        node('text', {x: -centerY, y: left - 11, transform: 'rotate(-90)'}, dimension(displayRotated ? order.sheetMm.width : order.sheetMm.height, displayRotated ? 'Ширина' : 'Высота')));
        svg.setAttribute('viewBox', `0 0 254 ${Math.max(142, bottom + 6)}`);
        svg.toggleAttribute('data-visual-rotation', displayRotated);
        svg.replaceChildren(...elements);
        const details = [commercial && (band ? 'Коммерческий вариант с условным рулоном' : 'Коммерческий вариант'),
            simplified && 'Упрощённая схема сетки', displayRotated && 'Схема повёрнута', band && 'Пунктир — полоса плёнки'].filter(Boolean);
        caption.textContent = details.join('. ');
        caption.hidden = false;
        if (!details.length) caption.textContent = 'Схема чистовых мест';
    };
}
