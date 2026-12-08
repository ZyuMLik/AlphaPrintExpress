import {proRollWidths, samePositiveDecimal} from './standard-order.mjs';

const orientations = {
    AS_GIVEN: 'Исходная ориентация',
    ROTATED_90: 'Поворот изделия на 90°'
};

export function createProSettings() {
    let manual = {};
    let seed;

    return {
        manual: () => manual,
        enter(response) { seed = response; },
        invalidateSeed() { seed = undefined; },
        reset() { manual = {}; seed = undefined; },
        automatic(key) { delete manual[key]; },
        set(key, value) {
            manual[key] = value;
            seed = undefined;
        },
        activate(key, roll, response = seed) {
            const production = response?.production;
            const configuredRoll = roll.row && (roll.material.special
                ? roll.row.physicalWidthMm : roll.row.standardProductionWidthAvailable
                    ? roll.row.standardProductionWidthMm : undefined);
            const seeds = {
                sheetMm: response?.order?.sheetMm ?? {width: '', height: ''},
                intervalMm: response?.order?.intervalMm,
                productOrientation: production?.layout?.productOrientation,
                rollWidthMm: production?.lamination?.rollWidthMm ?? configuredRoll,
                longSheetMultiplier: production?.price?.details?.longSheetMultiplier
            };
            manual[key] = seeds[key] ?? '';
        }
    };
}

export function attachProSettings(root, changed, currentResponse) {
    const section = root.querySelector('#cv2-pro-settings');
    const reset = section.querySelector('[data-pro-reset]');
    const state = createProSettings();
    let roll;
    let allowed = [];
    let noRoll = true;
    const entries = [...section.querySelectorAll('[data-pro-field]')].map(field => {
        const key = field.dataset.proField;
        const inputs = [...field.querySelectorAll('[data-pro-input]')];
        const toggle = field.querySelector('[data-pro-toggle]');
        const values = field.querySelector('[data-pro-values]');
        const error = field.querySelector('[data-pro-error]');
        for (const input of inputs) input.setAttribute('aria-describedby', error.id);
        toggle.setAttribute('aria-describedby', error.id);
        toggle.addEventListener('click', () => {
            if (Object.hasOwn(state.manual(), key)) state.automatic(key);
            else state.activate(key, roll, currentResponse());
            changed();
        });
        function read() {
            state.set(key, key === 'sheetMm' ? {width: inputs[0].value, height: inputs[1].value} : inputs[0].value);
            changed();
        }
        for (const input of inputs) input.addEventListener(input.tagName === 'SELECT' ? 'change' : 'input', read);
        return {key, inputs, toggle, values, error};
    });
    reset.addEventListener('click', () => { state.reset(); changed(); });

    function renderOptions(select, options, value, equivalent = (left, right) => left === right) {
        const available = options.find(option => equivalent(option.value, value));
        const choices = [{value: '', label: 'Выберите значение'}, ...options];
        if (value && !available) choices.push({value, label: value + ' · недоступно', disabled: true});
        const normalized = choices.map(item => [item.value, item.label, Boolean(item.disabled)]);
        const existing = [...select.options].map(item => [item.value, item.textContent, item.disabled]);
        if (JSON.stringify(normalized) !== JSON.stringify(existing)) {
            select.replaceChildren(...choices.map(choice => {
                const option = root.ownerDocument.createElement('option');
                option.value = choice.value;
                option.textContent = choice.label;
                option.disabled = Boolean(choice.disabled);
                return option;
            }));
        }
        const selected = available?.value ?? value;
        if (select.value !== selected) select.value = selected;
    }

    return {
        ...state,
        prepare(mode, technology, lamination, candidate) {
            section.hidden = mode !== 'PRO';
            allowed = technology?.modes.find(item => item.mode === 'PRO')?.manualOverrides ?? [];
            roll = candidate;
            noRoll = lamination.kind === 'NONE';
            if (noRoll) state.automatic('rollWidthMm');
        },
        allowsWidth: () => allowed.includes('rollWidthMm'),
        render(technology, issues) {
            if (section.hidden) return;
            const manual = state.manual();
            reset.disabled = !Object.keys(manual).length;
            for (const {key, inputs, toggle, values, error} of entries) {
                const active = Object.hasOwn(manual, key);
                const applicable = key !== 'rollWidthMm' || !noRoll;
                const available = allowed.includes(key) && applicable;
                toggle.disabled = !active && !available;
                toggle.setAttribute('aria-pressed', String(active));
                toggle.textContent = active ? 'Вручную' : 'Авто';
                values.hidden = !active;
                const message = issues[key]?.message ?? (!applicable ? 'Требуется рулонная ламинация.' :
                    !available ? 'Ручная настройка недоступна.' : '');
                error.hidden = !message;
                error.textContent = message;
                for (const input of inputs) {
                    input.disabled = !active || !available;
                    if (issues[key]) input.setAttribute('aria-invalid', 'true');
                    else input.removeAttribute('aria-invalid');
                }
                if (!active) continue;
                if (key === 'productOrientation') {
                    const options = (technology?.defaults.productOrientations ?? [])
                        .filter(value => orientations[value]).map(value => ({value, label: orientations[value]}));
                    renderOptions(inputs[0], options, manual[key]);
                } else if (key === 'rollWidthMm') {
                    const options = proRollWidths(roll.material, roll.row).map(({value, conditional}) => ({
                        value, label: value.replace('.', ',') + ' мм' + (conditional ? ' · условная коммерческая' : '')
                    }));
                    renderOptions(inputs[0], options, manual[key], samePositiveDecimal);
                } else {
                    const data = key === 'sheetMm' ? [manual[key].width, manual[key].height] : [manual[key]];
                    inputs.forEach((input, index) => { if (input.value !== data[index]) input.value = data[index]; });
                }
            }
        }
    };
}
