import {attachProSettings} from './pro-settings.mjs';
import {createCommandTracker, detectProductFormat, evaluateStandardOrder, MAX_COUNT, operationAvailable,
    productFormats, readCount, standardDefaults} from './standard-order.mjs';

export function attachStandardForm(root, paper, capabilities, calculation) {
    const byId = id => root.querySelector('#cv2-' + id);
    const form = byId('order');
    const width = byId('width');
    const height = byId('height');
    const quantity = byId('quantity');
    const formats = [...root.querySelectorAll('[data-format]')];
    const operations = [...root.querySelectorAll('[data-operation]')].map(item => {
        const input = item.querySelector('input');
        return {item, input, binary: input.type === 'checkbox', code: input.name,
            down: item.querySelector('[data-step="down"]'), up: item.querySelector('[data-step="up"]')};
    });
    const calculate = form.querySelector('button[type="submit"]');
    const reset = form.querySelector('button[type="reset"]');
    const note = byId('calculation-note');
    const tracker = createCommandTracker();
    const pro = attachProSettings(root, refresh, calculation.currentResponse);
    const touched = new Set();
    let technology = null;
    let paperStatus = 'loading';
    let technologyStatus = 'loading';
    let submitted = false;
    let submission;
    let lastClickRevision;
    let otherFormat = false;
    let sharedKey;

    const field = (target, container = target) => ({target, container});
    const fields = {
        width: field(width, width.closest('label')), height: field(height, height.closest('label')),
        quantity: field(quantity, quantity.closest('label')),
        paper: field(byId('paper-picker').querySelector('summary'), byId('paper-picker').parentElement),
        priceList: field(byId('price-list')), mode: field(byId('mode')), chroma: field(byId('chroma').closest('fieldset')),
        lamination: field(byId('lamination-heading').closest('section').querySelector('fieldset')),
        ...Object.fromEntries(operations.map(({code, input, item}) => ['operation-' + code, field(input, item)]))
    };
    for (const [key, entry] of Object.entries(fields)) {
        const message = root.ownerDocument.createElement('span');
        message.className = 'cv2-field-error';
        message.id = 'cv2-error-' + key;
        message.hidden = true;
        if (entry.target.matches('input[type="text"]')) {
            const slot = root.ownerDocument.createElement('span');
            slot.className = 'cv2-numeric-error-slot';
            slot.append(message);
            entry.container.append(slot);
        } else {
            entry.container.append(message);
        }
        entry.message = message;
        const described = entry.target.getAttribute('aria-describedby');
        entry.target.setAttribute('aria-describedby', described ? described + ' ' + message.id : message.id);
    }

    function restoreFields() {
        [width.value, height.value] = productFormats[standardDefaults.format];
        quantity.value = standardDefaults.quantity;
        for (const {code, input, binary} of operations) {
            if (binary) input.checked = code === 'CUTTING';
            else input.value = '0';
        }
        otherFormat = false;
    }

    function orderInput() {
        return {
            width: width.value, height: height.value, quantity: quantity.value, paper: paper.selection(),
            mode: root.querySelector('input[name="mode"]:checked')?.value,
            priceList: root.querySelector('input[name="priceList"]:checked')?.value,
            chroma: capabilities.chromaSelection(), lamination: capabilities.laminationSelection(),
            operations: Object.fromEntries(operations.map(({code, input, binary}) =>
                [code, {binary, value: binary ? input.checked : input.value}]))
        };
    }

    function renderOperations() {
        for (const {code, item, input, binary, down, up} of operations) {
            const supported = operationAvailable(technology, code, binary);
            const parsed = binary ? null : readCount(input.value, 0);
            const hasInput = binary ? input.checked : parsed.state !== 'valid' || parsed.value > 0;
            item.hidden = Boolean(technology) && !supported && !hasInput;
            input.disabled = !technology || (!supported && !hasInput);
            item.classList.toggle('cv2-operation-selected', !binary && parsed.value > 0);
            if (!binary) {
                down.disabled = input.disabled || !(parsed.value > 0);
                up.disabled = !supported || !(parsed.value < MAX_COUNT);
            }
        }
    }

    function refresh(forceRevision = false) {
        const mode = root.querySelector('input[name="mode"]:checked')?.value;
        const isPro = mode === 'PRO';
        pro.prepare(mode, technology, capabilities.laminationSelection(), capabilities.rollCandidate());
        const manual = isPro ? pro.manual() : {};
        capabilities.setManualWidth(manual.rollWidthMm, isPro && pro.allowsWidth());
        const order = orderInput();
        const key = JSON.stringify({...order, mode: undefined, lamination: order.lamination.intent ?? order.lamination.kind});
        if (key !== sharedKey) pro.invalidateSeed();
        sharedKey = key;
        const evaluated = evaluateStandardOrder({...order, manual}, technology, paperStatus);
        pro.render(technology, evaluated.issues);
        const format = otherFormat ? 'other' : detectProductFormat(width.value, height.value);
        for (const button of formats) button.setAttribute('aria-pressed', String(button.dataset.format === format));
        renderOperations();

        const settling = [paperStatus, technologyStatus].some(state => state === 'loading' || state === 'refreshing');
        for (const [key, {target, message}] of Object.entries(fields)) {
            const issue = evaluated.issues[key];
            const numericField = target.matches('input[type="text"]');
            const visible = Boolean(issue && (submitted || (numericField ? touched.has(target) : !settling)));
            message.hidden = !visible;
            message.textContent = visible ? issue.message : '';
            if (visible) target.setAttribute('aria-invalid', 'true');
            else target.removeAttribute('aria-invalid');
        }
        const text = evaluated.ready ? ''
            : settling ? 'Загрузка справочников…'
            : paperStatus === 'error' || technologyStatus === 'error' ? 'Повторите загрузку недоступного справочника.'
            : submitted ? 'Проверьте указанные поля заказа.' : 'Заполните параметры заказа.';
        if (note.textContent !== text) note.textContent = text;
        const revision = tracker.update(evaluated.command, forceRevision);
        submission = evaluated.ready ? {command: evaluated.command, revision} : null;
        calculation.update(submission, forceRevision);
    }

    for (const button of formats) {
        button.disabled = false;
        button.addEventListener('click', () => {
            const sizes = productFormats[button.dataset.format];
            otherFormat = !sizes;
            if (sizes) [width.value, height.value] = sizes;
            else width.focus();
            refresh();
        });
    }
    for (const {input, down, up, binary} of operations) {
        if (binary) continue;
        for (const [button, step] of [[down, -1], [up, 1]]) {
            button.addEventListener('click', () => {
                const count = readCount(input.value, 0);
                if (button.disabled || count.state !== 'valid') return;
                input.value = String(count.value + step);
                touched.add(input);
                refresh();
            });
        }
    }

    root.addEventListener('input', event => {
        if (event.target === width || event.target === height) otherFormat = false;
        if (event.target.matches('input[type="text"]')) {
            // Publish numeric errors as the value changes, before a pointer click can trigger blur.
            touched.add(event.target);
            refresh();
        }
    });
    root.addEventListener('change', event => {
        if (event.target.name === 'mode') {
            if (event.target.value === 'PRO') pro.enter(calculation.currentResponse());
            else pro.reset();
        }
        if (event.target.matches('input[type="radio"], input[type="checkbox"]')) refresh();
    });
    root.addEventListener('focusout', event => {
        if (event.target.matches('input[type="text"]')) {
            touched.add(event.target);
            refresh();
        }
    });
    calculate.addEventListener('click', event => {
        const revision = submission?.revision;
        if (event.detail > 1 && lastClickRevision === revision) event.preventDefault();
        lastClickRevision = revision;
    });
    root.addEventListener('keydown', event => {
        const target = event.target;
        if (event.key !== 'Enter' || event.defaultPrevented || event.isComposing
            || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;

        const paperSelection = paper.isSelectionEnterTarget(target);
        if (!paperSelection && (target.form !== form || target.disabled || target.closest('details'))) return;
        const choice = target.matches('input[type="radio"], input[type="checkbox"]');
        const pressed = target.matches('button.cv2-chip[aria-pressed="true"]');
        if (!paperSelection && !choice && !pressed && !target.matches('input[type="text"], button[type="submit"]')) return;

        event.preventDefault();
        if (event.repeat) return;
        if (choice && !target.checked) target.click();
        else form.requestSubmit(calculate);
    });
    form.addEventListener('submit', event => {
        event.preventDefault();
        submitted = true;
        refresh();
        if (submission) calculation.submit();
        else {
            const target = Object.values(fields).find(field => !field.message.hidden)?.target;
            if (target?.matches('fieldset')) target.querySelector('input:enabled')?.focus();
            else target?.focus();
        }
    });
    form.addEventListener('reset', event => {
        event.preventDefault();
        restoreFields();
        pro.reset();
        paper.reset();
        capabilities.reset();
        touched.clear();
        submitted = false;
        refresh(true);
    });

    restoreFields();
    reset.disabled = false;
    calculate.disabled = false;
    refresh();
    return {
        refresh,
        referenceChanged(name, state) {
            pro.invalidateSeed();
            if (name === 'paper') paperStatus = state.status;
            else {
                technologyStatus = state.status;
                technology = state.status === 'ready' ? state.data : null;
            }
            refresh();
        },
        currentSubmission: () => submission,
        isCurrent: tracker.isCurrent
    };
}
