import {proRollWidths, samePositiveDecimal} from './standard-order.mjs';

const orientations = {
    AS_GIVEN: 'Исходная',
    ROTATED_90: 'Поворот 90°'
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
        const automatic = field.querySelector('[data-pro-auto]');
        const values = field.querySelector('[data-pro-values]');
        const choices = field.querySelector('[data-pro-choices]');
        const note = field.querySelector('[data-pro-note]');
        const error = field.querySelector('[data-pro-error]');
        for (const control of [...inputs, toggle, automatic].filter(Boolean)) control.setAttribute('aria-describedby', error.id);
        toggle?.addEventListener('click', () => {
            if (!Object.hasOwn(state.manual(), key)) state.activate(key, roll, currentResponse());
            changed();
        });
        automatic?.addEventListener('click', () => { state.automatic(key); changed(); });
        function read() {
            state.set(key, key === 'sheetMm' ? {width: inputs[0].value, height: inputs[1].value} : inputs[0].value);
            changed();
        }
        for (const input of inputs) input.addEventListener('input', read);
        return {key, inputs, toggle, automatic, values, choices, note, error};
    });
    reset.addEventListener('click', () => { state.reset(); changed(); });

    function renderChoices({key, choices, error, note}, technology, manual, available, applicable) {
        const isWidth = key === 'rollWidthMm';
        const equivalent = isWidth ? samePositiveDecimal : (left, right) => left === right;
        const widths = isWidth ? proRollWidths(roll.material, roll.row) : [];
        const mm = value => value.replace('.', ',') + ' мм';
        const options = isWidth ? widths.map(({value, conditional}) => ({value, conditional, label: mm(value)}))
            : (technology?.defaults.productOrientations ?? []).filter(value => orientations[value])
                .map(value => ({value, label: orientations[value]}));
        const active = manual !== undefined;
        const selected = options.find(option => equivalent(option.value, manual));
        if (active && !selected) options.push({value: manual, label: (isWidth ? mm(manual) : orientations[manual] ?? manual)
            + ' · недоступно', unavailable: true});
        const list = [{label: 'Авто'}, ...options];
        const signature = JSON.stringify(list);
        if (choices.dataset.options !== signature) {
            choices.dataset.options = signature;
            choices.replaceChildren(...list.map(({value, label, conditional}) => {
                const button = root.ownerDocument.createElement('button');
                button.type = 'button';
                button.className = 'cv2-chip';
                button.textContent = label;
                if (conditional) button.setAttribute('aria-label', label + ', условная ширина');
                button.setAttribute('aria-describedby', note ? error.id + ' ' + note.id : error.id);
                button.addEventListener('click', () => {
                    if (value === undefined) state.automatic(key);
                    else state.set(key, value);
                    changed();
                });
                return button;
            }));
        }
        list.forEach(({value, unavailable}, index) => {
            const button = choices.children[index];
            button.disabled = value === undefined ? !applicable || (!available && !active) : !available || Boolean(unavailable);
            button.setAttribute('aria-pressed', String(value === undefined ? !active : value === (selected?.value ?? manual)));
        });
        if (note) note.textContent = !applicable ? 'Только для рулонной ламинации.'
            : selected?.conditional ? 'Условная ширина. Фактический рулон — ' + mm(roll.row.standardProductionWidthMm) + '.' : '';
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
            for (const entry of entries) {
                const {key, inputs, toggle, automatic, values, choices, error} = entry;
                const active = Object.hasOwn(manual, key);
                const applicable = key !== 'rollWidthMm' || !noRoll;
                const available = allowed.includes(key) && applicable;
                const message = applicable ? issues[key]?.message ?? (!available ? 'Ручная настройка недоступна.' : '') : '';
                error.hidden = !message;
                error.textContent = message;
                if (choices) {
                    renderChoices(entry, technology, manual[key], available, applicable);
                    continue;
                }

                toggle.disabled = !available;
                automatic.disabled = !available && !active;
                toggle.setAttribute('aria-pressed', String(active));
                automatic.setAttribute('aria-pressed', String(!active));
                values.hidden = !active;
                for (const input of inputs) {
                    input.disabled = !active || !available;
                    if (issues[key]) input.setAttribute('aria-invalid', 'true');
                    else input.removeAttribute('aria-invalid');
                }
                if (active) {
                    const data = key === 'sheetMm' ? [manual[key].width, manual[key].height] : [manual[key]];
                    inputs.forEach((input, index) => { if (input.value !== data[index]) input.value = data[index]; });
                }
            }
        }
    };
}
