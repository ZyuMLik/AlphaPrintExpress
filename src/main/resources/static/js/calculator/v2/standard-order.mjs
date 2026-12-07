export const standardDefaults = {
    format: 'A4', quantity: '2', chroma: '4+0', priceList: 'STANDARD', mode: 'STANDARD',
    paperName: 'Titan, мел. TITAN', paperDensity: 300
};

export const productFormats = {
    cards: ['90', '50'], A6: ['105', '148'], A5: ['148', '210'], A4: ['210', '297'], A3: ['297', '420']
};

export const MAX_COUNT = 2147483647;
const DECIMAL_COMPONENT_LIMIT = 64;
const NUMERIC_LENGTH_LIMIT = 160;
const HTTP_STRING_LENGTH_LIMIT = 256;

export function readDimension(raw) {
    const input = raw.trim().replace(',', '.');
    if (!input || /^(?:[0-9]+\.|\.|[0-9]+(?:\.[0-9]+)?[eE][+-]?)$/.test(input)) {
        return {state: 'incomplete', message: 'Введите размер.'};
    }
    const match = input.length <= NUMERIC_LENGTH_LIMIT &&
        /^(\d+)(?:\.(\d+))?(?:[eE]([+-]?)(0|[1-9]\d*))?$/.exec(input.startsWith('.') ? '0' + input : input);
    if (!match) return {state: 'invalid', message: 'Нужен размер > 0.'};

    const [, integer, fraction = '', exponentSign = '', exponentDigits] = match;
    const whole = integer.replace(/^0+(?=[0-9])/, '');
    const digits = (whole + fraction).replace(/^0+/, '');
    if (!digits) return {state: 'invalid', message: 'Нужен размер > 0.'};
    const exponent = (exponentSign === '-' ? -1 : 1) * Number(exponentDigits ?? '0');
    const scale = fraction.length - exponent;
    const order = digits.length - 1 - scale;
    const value = whole + (fraction ? '.' + fraction : '') +
        (exponentDigits === undefined ? '' : 'e' + exponentSign + exponentDigits);
    if (value.length > NUMERIC_LENGTH_LIMIT || digits.length > DECIMAL_COMPONENT_LIMIT ||
        Math.abs(scale) > DECIMAL_COMPONENT_LIMIT || Math.abs(order) > DECIMAL_COMPONENT_LIMIT) {
        return {state: 'invalid', message: 'Предел точности: 64.'};
    }
    return {state: 'valid', value, numericKey: digits.replace(/0+$/, '') + ':' + order};
}

export function readCount(raw, minimum) {
    const input = raw.trim();
    if (!input) return {state: 'incomplete', message: 'Введите число.'};
    if (!/^\d+$/.test(input)) return {state: 'invalid', message: 'Нужно целое.'};
    const value = Number(input);
    if (value < minimum || value > MAX_COUNT) {
        return {state: 'invalid', message: 'От ' + minimum + ' до 2 147 483 647.'};
    }
    return {state: 'valid', value};
}

export function detectProductFormat(width, height) {
    const dimensions = [readDimension(width).numericKey, readDimension(height).numericKey];
    return Object.entries(productFormats).find(([, sizes]) =>
        sizes.every((size, index) => dimensions[index] === readDimension(size).numericKey))?.[0] ?? 'other';
}

function confirmedLamination(selection) {
    if (selection?.status !== 'CONFIRMED') return null;
    if (selection.kind === 'NONE') return {kind: 'NONE'};
    const {material, row} = selection;
    if (selection.kind !== 'ROLL' || !material || !row) return null;
    return material.special
        ? {kind: 'SPECIAL', materialKey: row.materialKey, thicknessMicrons: row.thicknessMicrons}
        : {kind: 'ORDINARY', surface: row.surface, thicknessMicrons: row.thicknessMicrons};
}

export function operationAvailable(technology, code, binary) {
    const kind = binary ? 'BINARY' : 'NON_NEGATIVE_INTEGER';
    return technology?.finishingOperations.some(item => item.operation === code && item.quantityKind === kind) ?? false;
}

export function evaluateStandardOrder(order, technology, paperStatus) {
    const issues = {};
    const number = (field, parsed) => {
        if (parsed.state !== 'valid') issues[field] = parsed;
        return parsed.value;
    };
    const issue = (field, message) => { issues[field] = {state: 'invalid', message}; };
    const width = number('width', readDimension(order.width));
    const height = number('height', readDimension(order.height));
    const quantity = number('quantity', readCount(order.quantity, 1));
    if (paperStatus === 'ready' || paperStatus === 'empty') {
        if (!order.paper) issue('paper', 'Выберите подтверждённую позицию бумаги.');
        else if (order.paper.expectedName.length > HTTP_STRING_LENGTH_LIMIT) {
            issue('paper', 'Название позиции выходит за пределы контракта расчёта.');
        }
    }

    const lamination = confirmedLamination(order.lamination);
    const operations = {};
    if (technology) {
        if (order.mode !== 'STANDARD' || !technology.modes.some(row => row.mode === order.mode)) {
            issue('mode', 'Режим Standard недоступен. Проверьте технологические возможности.');
        }
        if (!technology.priceLists.includes(order.priceList)) issue('priceList', 'Уточните прайс. Выбранный прайс недоступен.');
        if (!technology.chromaOptions.some(row => row.code === order.chroma)) issue('chroma', 'Выберите доступную цветность.');
        if (!lamination) issue('lamination', 'Подтвердите материал и толщину рулонной ламинации.');
        else if (lamination.kind === 'SPECIAL' && lamination.materialKey.length > HTTP_STRING_LENGTH_LIMIT) {
            issue('lamination', 'Идентификатор специальной плёнки слишком длинный. Выберите другую плёнку.');
        }
    }
    for (const [code, operation] of Object.entries(order.operations)) {
        const field = 'operation-' + code;
        const supported = operationAvailable(technology, code, operation.binary);
        const parsed = operation.binary ? {state: 'valid', value: operation.value ? 1 : 0} : readCount(operation.value, 0);
        const value = number(field, parsed);
        if (technology && !supported && value > 0) issue(field, 'Операция недоступна. Снимите выбор или установите 0.');
        if (supported && value > 0) operations[code] = value;
    }

    const ready = Boolean(technology && paperStatus === 'ready' && !Object.keys(issues).length);
    return {
        issues,
        ready,
        command: ready ? {
            productMm: {width, height}, quantity, paper: order.paper, chroma: order.chroma,
            lamination, operations, priceList: order.priceList, mode: 'STANDARD', priceBasis: 'PRODUCTION'
        } : null
    };
}

export function createCommandTracker() {
    let last;
    let revision = 0;
    return {
        update(command, force = false) {
            const current = JSON.stringify(command);
            if (force || current !== last) revision++;
            last = current;
            return revision;
        },
        isCurrent(candidate) {
            return candidate === revision;
        }
    };
}
