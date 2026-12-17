import {readDimension} from './standard-order.mjs';

const record = value => Boolean(value && typeof value === 'object' && !Array.isArray(value));
export const decimal = value => typeof value === 'string' && /^-?(?:0|[1-9]\d*)(?:\.\d+)?$/.test(value);
const positiveInt = value => Number.isInteger(value) && value > 0 && value <= 2147483647;
const orientation = value => ['AS_GIVEN', 'ROTATED_90'].includes(value);
const dimensions = value => decimal(value?.width) && decimal(value.height);
const diagnostics = value => Array.isArray(value) && value.every(item =>
    typeof item?.code === 'string' && typeof item.message === 'string' && ['WARNING', 'ERROR'].includes(item.level)
    && record(item.parameters));
const details = value => record(value) && ['longSheetMultiplier', 'paperRubles', 'printingRubles',
    'laminationRubles', 'rawTotalRubles', 'pricePerProductRubles', 'totalRubles'].every(key => decimal(value[key]))
    && record(value.finishingRubles) && Object.values(value.finishingRubles).every(decimal);

function price(value) {
    return diagnostics(value?.diagnostics) && (value.status === 'AVAILABLE' ? details(value.details)
        : value.status === 'UNAVAILABLE' && value.details == null);
}

function branch(value, basis) {
    if (value?.basis !== basis || !diagnostics(value.diagnostics) || !price(value.price)) return false;
    const {layout, lamination, status} = value;
    if (status !== 'PLANNED') {
        return ['NO_PLAN', 'NOT_APPLICABLE'].includes(status) && layout == null && lamination == null
            && value.price.status === 'UNAVAILABLE';
    }
    return positiveInt(layout?.columns) && positiveInt(layout.rows) && positiveInt(layout.requiredSheets)
        && typeof layout.capacity === 'string' && /^[1-9]\d*$/.test(layout.capacity)
        && layout.coordinates === 'PHYSICAL_SHEET' && orientation(layout.productOrientation) && orientation(layout.feedOrientation)
        && ['firstProductXMm', 'firstProductYMm', 'columnStepMm', 'rowStepMm'].every(key => decimal(layout[key]))
        && (lamination == null || (decimal(lamination.rollWidthMm) && orientation(lamination.feedOrientation)
            && ['X', 'Y'].includes(lamination.coverageBand?.axis)
            && decimal(lamination.coverageBand.startMm) && decimal(lamination.coverageBand.widthMm)));
}

function measurement(value) {
    if (!Array.isArray(value?.reasons) || !value.reasons.every(reason => typeof reason === 'string')) return false;
    if (['CONFIRMED', 'ESTIMATED'].includes(value.status)) return decimal(value.grams);
    return ['DATA_UNAVAILABLE', 'NOT_APPLICABLE', 'INVALID_INPUT'].includes(value.status) && value.grams == null;
}

function mass(value) {
    return diagnostics(value?.diagnostics) && measurement(value.total)
        && [value.paper, value.laminate].every(item => item == null || measurement(item));
}

function fullYield(production, ordered) {
    const full = production.fullYield;
    if (full == null) return true;
    if (production.status !== 'PLANNED' || !diagnostics(full.diagnostics)) return false;
    if (full.status === 'UNAVAILABLE') {
        return full.diagnostics.length > 0 && full.quantity == null && full.additionalQuantity == null
            && full.price == null && full.mass == null;
    }
    const {capacity, requiredSheets} = production.layout;
    return full.status === 'CALCULATED' && positiveInt(full.quantity) && positiveInt(full.additionalQuantity)
        && full.quantity - ordered === full.additionalQuantity && capacity.length <= 10
        && BigInt(full.quantity) === BigInt(capacity) * BigInt(requiredSheets)
        && price(full.price) && mass(full.mass);
}

function matchesDimension(expected, plain, allowZero = false) {
    if (typeof expected !== 'string') return false;
    const parsed = readDimension(expected, allowZero);
    return parsed.state === 'valid' && parsed.numericKey === plainDecimalKey(plain);
}

function plainDecimalKey(plain) {
    if (!decimal(plain) || plain.startsWith('-')) return undefined;
    // The response uses BigDecimal.toPlainString(), including when the request uses an exponent.
    const [whole, fraction = ''] = plain.split('.');
    const digits = (whole + fraction).replace(/^0+/, '');
    return digits ? digits.replace(/0+$/, '') + ':' + (digits.length - 1 - fraction.length) : '0:0';
}

function matchesCoverageBand({feedOrientation, rollWidthMm, coverageBand}, sheetMm) {
    // The lamination feed is relative to the physical sheet and independent of the grid's feed.
    const acrossWidth = feedOrientation === 'AS_GIVEN';
    if (coverageBand.axis !== (acrossWidth ? 'X' : 'Y')) return false;

    // Compare the centered band on a common decimal scale without floating-point arithmetic.
    const parts = [acrossWidth ? sheetMm.width : sheetMm.height, rollWidthMm,
        coverageBand.startMm, coverageBand.widthMm].map(value => value.split('.'));
    if (parts.some(([whole]) => whole.startsWith('-'))) return false;
    const scale = Math.max(...parts.map(([, fraction = '']) => fraction.length));
    const [across, roll, start, width] = parts.map(([whole, fraction = '']) => BigInt(whole + fraction.padEnd(scale, '0')));
    return across > 0n && roll > 0n && width === (roll < across ? roll : across) && 2n * start + width === across;
}

function agreesWithReportedWidth(reported, planKey) {
    if (reported === undefined) return true;
    const key = plainDecimalKey(reported);
    return key !== undefined && key !== '0:0' && (planKey === undefined || key === planKey);
}

function matchesLamination({order, production, commercial, diagnostics}, command) {
    const rollOrdered = ['ORDINARY', 'SPECIAL'].includes(command.lamination?.kind);
    const assumptions = diagnostics.filter(issue => issue.code === 'COMMERCIAL_ASSUMPTION');
    if (!rollOrdered) return !production.lamination && !commercial.lamination && !assumptions.length;

    if ([production, commercial].some(({status, lamination}) =>
        status === 'PLANNED' && (!lamination || !matchesCoverageBand(lamination, order.sheetMm)))) return false;

    const actual = production.lamination?.rollWidthMm;
    const commercialWidth = commercial.lamination?.rollWidthMm;
    const requested = command.overrides?.rollWidthMm;
    // A conditional selection belongs to the commercial variant, even if only production has a plan.
    const selected = commercial.status === 'NOT_APPLICABLE' ? actual : commercialWidth;
    if (requested != null && selected != null && !matchesDimension(requested, selected)) return false;

    const actualKey = plainDecimalKey(actual);
    const commercialKey = plainDecimalKey(commercialWidth);
    return assumptions.every(({parameters}) => {
        const {ACTUAL_WIDTH_MM: statedActual, ASSUMED_WIDTH_MM: statedCommercial} = parameters;
        return agreesWithReportedWidth(statedActual, actualKey)
            && agreesWithReportedWidth(statedCommercial, commercialKey)
            && (requested == null || statedCommercial === undefined || matchesDimension(requested, statedCommercial));
    });
}

function matchesTechnology({order, production, commercial}, command) {
    const {sheetMm, intervalMm, overrides} = command;
    if (order.sheetSource !== (sheetMm == null ? 'AUTOMATIC' : 'MANUAL')
        || order.intervalSource !== (intervalMm == null ? 'AUTOMATIC' : 'MANUAL')
        || (sheetMm != null && (!matchesDimension(sheetMm.width, order.sheetMm.width)
            || !matchesDimension(sheetMm.height, order.sheetMm.height)))
        || (intervalMm != null && !matchesDimension(intervalMm, order.intervalMm, true))) return false;

    const requestedOrientation = overrides?.productOrientation;
    return requestedOrientation == null || [production, commercial].every(({layout}) =>
        !layout || layout.productOrientation === requestedOrientation);
}

function isCalculation(value, command) {
    const {order, production, commercial, selection} = value ?? {};
    if (order?.status !== 'CALCULATED' || order.currency !== 'RUB' || order.lengthUnit !== 'MM' || order.massUnit !== 'G'
        || !dimensions(order.productMm) || !dimensions(order.sheetMm) || !decimal(order.intervalMm)
        || !matchesDimension(command.productMm?.width, order.productMm.width)
        || !matchesDimension(command.productMm?.height, order.productMm.height)
        || !positiveInt(order.quantity) || order.quantity !== command.quantity || order.chroma !== command.chroma
        || !branch(production, 'PRODUCTION') || !branch(commercial, 'COMMERCIAL')
        || !diagnostics(value.diagnostics) || !mass(value.mass)
        || commercial.fullYield != null || !fullYield(production, order.quantity)) return false;

    return command.priceBasis === 'PRODUCTION' && selection?.requestedBasis === command.priceBasis
        && typeof selection.productionSelectable === 'boolean' && typeof selection.commercialSelectable === 'boolean'
        && (!selection.productionSelectable || production.price.status === 'AVAILABLE')
        && (!selection.commercialSelectable || (production.status === 'PLANNED' && commercial.price.status === 'AVAILABLE'))
        && (selection.productionSelectable ? selection.selectedTotalRubles === production.price.details.totalRubles
            : selection.selectedTotalRubles === null);
}

class CalculationError extends Error {
    constructor(kind, status, problem) {
        super(kind);
        this.kind = kind;
        this.status = status;
        this.problem = problem;
    }
}

function jsonType(response) {
    return response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase();
}

export function createCalculationClient({url, sessionUrl, csrfHeader, csrfToken, fetchResponse = fetch}) {
    let csrf = {header: csrfHeader, token: csrfToken};

    async function read(url, options, outerSignal) {
        const deadline = AbortSignal.timeout(15000);
        const signal = AbortSignal.any([deadline, outerSignal]);
        try {
            const response = await fetchResponse(url, {...options, mode: 'same-origin', credentials: 'same-origin',
                cache: 'no-store', redirect: 'manual', signal});
            signal.throwIfAborted();
            if (response.status === 403 && response.headers.get('X-APE-Request-Error') === 'csrf') {
                throw new CalculationError('csrf', 403);
            }
            if (response.type === 'opaqueredirect' || response.redirected || response.status === 401) {
                throw new CalculationError('session');
            }
            const type = jsonType(response);
            if (!response.ok) {
                let problem;
                if ([400, 403, 413, 415, 422, 503].includes(response.status)
                    && ['application/json', 'application/problem+json'].includes(type)) {
                    const value = await response.json().catch(() => null);
                    if (value?.status === response.status && typeof value.code === 'string' && diagnostics(value.diagnostics)) {
                        problem = value;
                    }
                }
                signal.throwIfAborted();
                throw new CalculationError(problem?.code === 'ACCESS_DENIED' ? 'access' : 'http', response.status, problem);
            }
            if (response.status !== 200 || type !== 'application/json') throw new CalculationError('response');
            const value = await response.json();
            signal.throwIfAborted();
            return value;
        } catch (error) {
            if (outerSignal.aborted) throw new CalculationError('cancelled');
            if (deadline.aborted) throw new CalculationError('timeout');
            if (error instanceof CalculationError) throw error;
            if (error.name === 'AbortError') throw new CalculationError('cancelled');
            throw new CalculationError(error instanceof SyntaxError ? 'response' : 'network');
        }
    }

    return {
        async calculate(command, signal) {
            if (!csrf.token || !csrf.header) throw new CalculationError('csrf');
            const result = await read(url, {method: 'POST', headers: {Accept: 'application/json',
                'Content-Type': 'application/json', [csrf.header]: csrf.token}, body: JSON.stringify(command)}, signal);
            if (!isCalculation(result, command)) throw new CalculationError('response');
            if (!matchesTechnology(result, command) || !matchesLamination(result, command)) {
                throw new CalculationError('technologyMismatch');
            }
            return result;
        },
        async refreshSession(signal) {
            const context = await read(sessionUrl, {headers: {Accept: 'application/json'}}, signal);
            if (typeof context?.csrfHeader !== 'string' || !/^X-[\w-]+$/i.test(context.csrfHeader)
                || typeof context.csrfToken !== 'string' || !/^\S+$/.test(context.csrfToken)
                || !(context.accountId === null || typeof context.accountId === 'string')) {
                throw new CalculationError('response');
            }
            signal.throwIfAborted();
            csrf = {header: context.csrfHeader, token: context.csrfToken};
        }
    };
}
