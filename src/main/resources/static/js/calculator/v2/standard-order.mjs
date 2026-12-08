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

export function readDimension(raw, allowZero = false) {
    const input = raw.trim().replace(',', '.');
    if (!input || /^(?:[0-9]+\.|\.|[0-9]+(?:\.[0-9]+)?[eE][+-]?)$/.test(input)) {
        return {state: 'incomplete', message: 'Введите размер.'};
    }
    const match = input.length <= NUMERIC_LENGTH_LIMIT &&
        /^(\d+)(?:\.(\d+))?(?:[eE]([+-]?)(0|[1-9]\d*))?$/.exec(input.startsWith('.') ? '0' + input : input);
    const signMessage = allowZero ? 'Введите число ≥ 0.' : 'Нужен размер > 0.';
    if (!match) return {state: 'invalid', message: signMessage};

    const [, integer, fraction = '', exponentSign = '', exponentDigits] = match;
    const whole = integer.replace(/^0+(?=[0-9])/, '');
    const digits = (whole + fraction).replace(/^0+/, '');
    if (!digits && !allowZero) return {state: 'invalid', message: signMessage};
    const exponent = (exponentSign === '-' ? -1 : 1) * Number(exponentDigits ?? '0');
    const scale = fraction.length - exponent;
    const order = Math.max(1, digits.length) - 1 - scale;
    const value = whole + (fraction ? '.' + fraction : '') +
        (exponentDigits === undefined ? '' : 'e' + exponentSign + exponentDigits);
    if (value.length > NUMERIC_LENGTH_LIMIT || digits.length > DECIMAL_COMPONENT_LIMIT ||
        Math.abs(scale) > DECIMAL_COMPONENT_LIMIT || Math.abs(order) > DECIMAL_COMPONENT_LIMIT) {
        return {state: 'invalid', message: 'Предел точности: 64.'};
    }
    return {state: 'valid', value, numericKey: digits ? digits.replace(/0+$/, '') + ':' + order : '0:0'};
}

export function samePositiveDecimal(left, right) {
    if (typeof left !== 'string' || typeof right !== 'string') return false;
    const key = readDimension(left).numericKey;
    return key !== undefined && key === readDimension(right).numericKey;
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

export function proRollWidths(material, row) {
    if (!row) return [];
    if (material.special) return [{value: row.physicalWidthMm, conditional: false}];

    const widths = row.physicalWidthsMm.map(value => ({value, conditional: false}));
    if (row.standardProductionWidthAvailable && row.proConditionalWidthMm) {
        widths.push({value: row.proConditionalWidthMm, conditional: true});
    }
    return widths;
}

function proFields(order, technology, issue) {
    const allowed = technology.modes.find(item => item.mode === 'PRO')?.manualOverrides ?? [];
    const fields = {};
    const overrides = {};
    const manual = order.manual ?? {};
    const validators = {
        sheetMm: value => {
            const width = readDimension(value.width);
            const height = readDimension(value.height);
            return width.state === 'valid' && height.state === 'valid' ? {width: width.value, height: height.value} : null;
        },
        intervalMm: value => readDimension(value, true).value,
        productOrientation: value => technology.defaults.productOrientations.includes(value) ? value : null,
        rollWidthMm: value => {
            const {material, row, status} = order.lamination;
            return status === 'CONFIRMED' && proRollWidths(material, row).some(width => samePositiveDecimal(width.value, value)) ? value : null;
        },
        longSheetMultiplier: value => {
            const parsed = readDimension(value);
            return parsed.state === 'valid' && Number(parsed.numericKey.split(':')[1]) >= 0 ? parsed.value : null;
        }
    };
    const messages = {
        sheetMm: 'Укажите две положительные стороны листа.',
        intervalMm: 'Укажите интервал ≥ 0.',
        productOrientation: 'Выберите доступную ориентацию.',
        rollWidthMm: 'Подтвердите доступную ширину для выбранной плёнки.',
        longSheetMultiplier: 'Укажите коэффициент ≥ 1.'
    };
    for (const [key, validate] of Object.entries(validators)) {
        if (!Object.hasOwn(manual, key) || (key === 'rollWidthMm' && order.lamination?.kind === 'NONE')) continue;
        if (!allowed.includes(key)) {
            issue(key, 'Ручная настройка недоступна. Верните параметр в авто.');
            continue;
        }
        const value = validate(manual[key]);
        if (value == null) issue(key, messages[key]);
        else if (key === 'sheetMm' || key === 'intervalMm') fields[key] = value;
        else overrides[key] = value;
    }
    if (Object.keys(overrides).length) fields.overrides = overrides;
    return fields;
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
    let manualFields = {};
    if (technology) {
        if (!['STANDARD', 'PRO'].includes(order.mode) || !technology.modes.some(row => row.mode === order.mode)) {
            issue('mode', order.mode === 'PRO' ? 'Режим Pro недоступен.' : 'Режим Standard недоступен. Проверьте технологические возможности.');
        }
        if (!technology.priceLists.includes(order.priceList)) issue('priceList', 'Уточните прайс. Выбранный прайс недоступен.');
        if (!technology.chromaOptions.some(row => row.code === order.chroma)) issue('chroma', 'Выберите доступную цветность.');
        if (!lamination) issue('lamination', 'Подтвердите материал и толщину рулонной ламинации.');
        else if (lamination.kind === 'SPECIAL' && lamination.materialKey.length > HTTP_STRING_LENGTH_LIMIT) {
            issue('lamination', 'Идентификатор специальной плёнки слишком длинный. Выберите другую плёнку.');
        }
        if (order.mode === 'PRO') manualFields = proFields(order, technology, issue);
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
            lamination, operations, priceList: order.priceList, mode: order.mode, priceBasis: 'PRODUCTION', ...manualFields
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
