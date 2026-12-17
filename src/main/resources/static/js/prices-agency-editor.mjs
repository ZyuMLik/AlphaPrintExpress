const fields = [1, 10, 25, 50, 100, 250, 500].map(tier => ['from' + tier, tier]);
const max = 2147483647;
const min = -2147483648;

export function parsePrice(text) {
    if (!/^[0-9]+$/.test(text)) return null;
    const value = Number(text);
    return value >= 1 && value <= max ? value : null;
}

function readPrices(prices, minimum) {
    if (!prices || Object.keys(prices).length !== fields.length) return null;
    return fields.every(([key]) => Object.hasOwn(prices, key) && Number.isInteger(prices[key]) &&
        prices[key] >= minimum && prices[key] <= max) ? prices : null;
}

export function readRow(row, id, minimum = 1) {
    return row?.id === Number(id) && typeof row.name === 'string' && Number.isInteger(row.microns)
        ? readPrices(row.prices, minimum) : null;
}

function actionButton(action, label, pathData) {
    const svgNamespace = 'http://www.w3.org/2000/svg';
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'prices-agency-action prices-agency-action--' + action;
    button.title = label;
    button.setAttribute('aria-label', label);

    const icon = document.createElementNS(svgNamespace, 'svg');
    icon.setAttribute('viewBox', '0 0 24 24');
    icon.setAttribute('aria-hidden', 'true');
    icon.setAttribute('focusable', 'false');
    const path = document.createElementNS(svgNamespace, 'path');
    path.setAttribute('d', pathData);
    icon.append(path);
    button.append(icon);
    return button;
}

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;
const validId = id => typeof id === 'string' && /^[1-9][0-9]{0,9}$/.test(id) && Number(id) <= max;
const equalPrices = (a, b) => fields.every(([key]) => a[key] === b[key]);
const terminalStatuses = {APPLIED: 200, CONFLICT: 409, CLOSED: 409, FAILED: 404};
const terminalCodes = {
    APPLIED: [null], CONFLICT: ['AGENCY_LAMINATION_CONFLICT'],
    CLOSED: ['OPERATION_CLOSED'], FAILED: ['AGENCY_LAMINATION_INSTANCE_GONE', 'AGENCY_LAMINATION_NOT_FOUND']
};

function restoredDraft(draft, actor, actorInstance) {
    if (draft?.draftVersion !== 1 || draft.actor !== actor || draft.actorInstance !== actorInstance ||
            !uuid.test(draft.draftId) || !validId(draft.id) || !uuid.test(draft.tariffInstance) ||
            !Array.isArray(draft.values) || draft.values.length !== fields.length ||
            !draft.values.every(value => typeof value === 'string') || !readPrices(draft.original, min)) return false;
    const op = draft.operation;
    return op === null || (op?.requestFormat === 1 && uuid.test(op.id) &&
        readPrices(op.body?.original, min) && readPrices(op.body?.updated, 1));
}

function terminalReply(status, reply, reconcile, draft) {
    const op = reply?.operation;
    if (!op || !Object.hasOwn(terminalStatuses, op.state) ||
            status !== (reconcile ? 200 : terminalStatuses[op.state]) ||
            op.id !== draft.operation.id || op.tariffId !== Number(draft.id) ||
            op.accountInstanceUuid !== draft.actorInstance || op.tariffInstanceUuid !== draft.tariffInstance ||
            typeof op.completedAt !== 'string' || !Number.isFinite(Date.parse(op.completedAt)) ||
            !terminalCodes[op.state].includes(op.code)) return null;
    if (op.state === 'APPLIED' || op.state === 'CONFLICT') {
        if (!readPrices(op.pricesAtCompletion, op.state === 'APPLIED' ? 1 : min)) return null;
        const {original, updated} = draft.operation.body;
        if (op.state === 'APPLIED' ? !equalPrices(op.pricesAtCompletion, updated) :
                equalPrices(op.pricesAtCompletion, original)) return null;
    } else if (op.pricesAtCompletion !== null) return null;
    if (!reconcile && status !== 200 && reply.code !== op.code) return null;
    const current = reply.current;
    if (current !== null && (!readRow(current, draft.id, min) ||
            current.tariffInstanceUuid !== draft.tariffInstance)) return null;
    return reply;
}

export function mount(root, api) {
    const card = root.closest('.prices-card');
    const find = name => root.querySelector('[data-agency-' + name + ']');
    const message = find('message');
    const icon = find('icon');
    const context = card.querySelector('[data-agency-context]');
    const resolution = find('resolution');
    const current = find('current');
    const recovery = find('recovery');
    const reconcileButton = find('reload');
    const discardButton = find('discard');
    const storage = find('storage');
    const detached = find('detached');
    const storageNotice = storage.textContent;
    const reconcileLabel = reconcileButton.textContent;
    const pencils = Array.from(card.querySelectorAll('[data-agency-edit]'));
    const actor = root.dataset.actor;
    const actorInstance = root.dataset.actorInstance;
    if (!validId(actor) || !uuid.test(actorInstance)) return;
    const draftKey = 'ape.prices.agency.' + actorInstance;
    let active;
    let storedSnapshot;

    function announce(text, tone = '') {
        message.textContent = text;
        message.dataset.tone = tone;
        icon.textContent = {success: '✓', error: '⊗', warning: '⚠︎'}[tone] ?? '';
        icon.hidden = !tone;
    }

    function describe(prices) {
        return fields.map(([key, tier]) => `от ${tier}: ${prices[key]} ₽`).join(' · ');
    }

    function readStored() {
        return api.inspectDraft(draftKey);
    }

    function storageMatches() {
        const checked = readStored();
        const matches = !checked.unavailable && !checked.corrupt && JSON.stringify(checked.draft) === storedSnapshot;
        if (!matches) {
            storage.textContent = 'Не удалось проверить сохранённый черновик. Повторите проверку или обновите страницу.';
            storage.hidden = false;
        }
        return matches;
    }

    function preserve() {
        if (!storageMatches()) return false;
        const {draft, inputs} = active;
        if (inputs) draft.values = inputs.map(input => input.value);
        if (!api.saveDraft(draftKey, draft)) {
            storage.textContent = storageNotice;
            storage.hidden = false;
            return false;
        }
        storedSnapshot = JSON.stringify(draft);
        const verified = storageMatches();
        storage.hidden = verified;
        return verified;
    }

    function clearOwnDraft() {
        if (!storageMatches()) return false;
        if (storedSnapshot !== 'null' && !api.clearDraft(draftKey)) return false;
        storedSnapshot = 'null';
        return true;
    }

    function finish(prices, notice = '', tone = '') {
        const {cells, pencil, buttons, row} = active;
        storage.hidden = clearOwnDraft();
        if (!storage.hidden) storage.textContent = 'Не удалось удалить завершённый черновик. После перезагрузки может понадобиться повторная сверка.';
        if (row && prices) cells.forEach((cell, index) => { cell.textContent = prices[fields[index][0]]; });
        if (row && !prices) row.remove();
        buttons?.remove();
        row?.removeAttribute('aria-busy');
        row?.classList.remove('prices-agency-editing');
        active = undefined;
        pencils.forEach(button => { button.disabled = false; });
        if (pencil && prices) {
            pencil.hidden = false;
            pencil.focus();
        }
        resolution.hidden = reconcileButton.hidden = discardButton.hidden = context.hidden = detached.hidden = true;
        recovery.replaceChildren();
        context.textContent = '';
        announce(notice, tone);
    }

    function begin(pencil, restored) {
        if (active) return;
        const row = pencil?.closest('tr');
        const cells = row && fields.map(([key]) => row.querySelector(`[data-agency-price="${key}"]`));
        const original = cells && Object.fromEntries(fields.map(([key], i) => [key, Number(cells[i].textContent)]));
        const draft = restored ?? {
            draftVersion: 1, draftId: crypto.randomUUID(), actor, actorInstance, id: pencil.dataset.agencyEdit,
            tariffInstance: pencil.dataset.agencyTariffInstance, values: cells.map(cell => cell.textContent),
            original, operation: null
        };
        pencils.forEach(button => { button.disabled = true; });
        active = {draft, row, cells, pencil};
        if (!row) {
            detached.textContent = 'Цены черновика — ' + draft.values.join(' · ');
            detached.hidden = false;
            return;
        }
        context.textContent = `Редактируется: ${row.cells[0].textContent.trim()}, ${row.cells[1].textContent.trim()} мкн`;
        context.hidden = false;
        active.inputs = cells.map((cell, index) => {
            const input = document.createElement('input');
            input.type = 'text';
            input.inputMode = 'numeric';
            input.size = 10;
            input.setAttribute('aria-label', `Цена от ${fields[index][1]}, руб.`);
            input.setAttribute('aria-describedby', 'prices-agency-context prices-agency-message prices-agency-storage');
            input.value = draft.values[index];
            cell.replaceChildren(input);
            input.addEventListener('focus', () => input.scrollIntoView({block: 'nearest', inline: 'nearest'}));
            input.addEventListener('input', () => {
                input.removeAttribute('aria-invalid');
                preserve();
            });
            return input;
        });
        const buttons = document.createElement('div');
        buttons.className = 'prices-agency-actions';
        const saveButton = actionButton('save', 'Сохранить', 'm5 12 4 4L19 6');
        const cancel = actionButton('cancel', 'Отменить', 'm6 6 12 12M18 6 6 18');
        buttons.append(saveButton, cancel);
        Object.assign(active, {buttons, saveButton, cancel});
        pencil.hidden = true;
        pencil.after(buttons);
        row.classList.add('prices-agency-editing');
        saveButton.addEventListener('click', save);
        cancel.addEventListener('click', discard);
        active.inputs[0].focus();
        return original;
    }

    function setState(state, notice = '', tone = '') {
        const lostFocus = active.state === 'sending' && document.activeElement === document.body;
        active.state = state;
        const busy = state === 'sending';
        const locked = busy || state === 'uncertain';
        if (active.saveButton) {
            active.saveButton.disabled = state !== 'editing';
            active.cancel.disabled = locked;
            active.inputs.forEach(input => { input.readOnly = locked || state === 'missing'; });
            if (busy) active.row.setAttribute('aria-busy', 'true');
            else active.row.removeAttribute('aria-busy');
        }
        resolution.hidden = state !== 'conflict';
        reconcileButton.hidden = state !== 'uncertain';
        discardButton.hidden = state !== 'missing';
        recovery.replaceChildren();
        announce(notice, tone);
        if (lostFocus) (active.inputs?.[0] ?? (state === 'uncertain' ? reconcileButton : discardButton)).focus();
    }

    function discard() {
        if (active && ['editing', 'conflict', 'missing'].includes(active.state)) {
            finish(active.state === 'missing' ? null : active.server ?? active.draft.original);
        }
    }

    function conflict(prices, notice) {
        active.server = prices;
        current.textContent = 'Цены сервера — ' + describe(prices);
        setState('conflict', notice, 'warning');
    }

    function save() {
        if (active?.state !== 'editing' || !storageMatches()) return;
        const updated = {};
        let invalid;
        fields.forEach(([key], index) => {
            const input = active.inputs[index];
            const value = parsePrice(input.value);
            if (value === null) {
                input.setAttribute('aria-invalid', 'true');
                invalid ??= input;
            } else {
                input.removeAttribute('aria-invalid');
                updated[key] = value;
            }
        });
        if (invalid) {
            announce('Введите целую цену от 1 до 2 147 483 647 ₽, только цифрами', 'error');
            invalid.focus();
            return;
        }
        const draft = active.draft;
        draft.operation = {id: crypto.randomUUID(), requestFormat: 1, body: {original: draft.original, updated}};
        if (!preserve()) {
            draft.operation = null;
            return;
        }
        return send(false);
    }

    function uncertain(error) {
        const diagnostic = error?.problem?.diagnosticId;
        const reference = uuid.test(diagnostic) ? ' Код диагностики — ' + diagnostic + '.' : '';
        setState('uncertain', 'Результат сохранения не подтверждён. Сверьте операцию перед повторной попыткой.' +
            reference, 'warning');
        if (error && api.needsRecovery(error)) api.showActions(recovery, error, preserve);
    }

    async function send(reconcile) {
        const editor = active;
        const {draft} = editor;
        const attempt = Symbol();
        editor.attempt = attempt;
        setState('sending', reconcile ? 'Сверяем сохранение…' : 'Сохраняем тарифы…');
        const csrfHeader = document.querySelector('meta[name="_csrf_header"]')?.content;
        const csrfToken = document.querySelector('meta[name="_csrf"]')?.content;
        if (!csrfHeader || !csrfToken) {
            uncertain({kind: 'unauthorized'});
            return;
        }

        let reply;
        let failure;
        try {
            const result = await api.write(root.dataset.agencyApi + '/' + draft.id +
                (reconcile ? '/operations/reconcile' : ''), {
                mode: 'same-origin', method: reconcile ? 'POST' : 'PUT',
                headers: {'Content-Type': 'application/json', Accept: 'application/json, application/problem+json',
                    [csrfHeader]: csrfToken, 'Idempotency-Key': draft.operation.id,
                    'X-APE-Tariff-Instance': draft.tariffInstance, 'X-APE-Operation-Format': '1'},
                body: JSON.stringify(draft.operation.body)
            }, {inspectBody: true, jsonProblems: true}, {actor, actorInstance, authority: 'paperAdmin'});
            reply = terminalReply(result.status, result.data, reconcile, draft);
        } catch (error) {
            failure = error;
            reply = terminalReply(error.status, error.problem, reconcile, draft);
        }
        if (active !== editor || editor.attempt !== attempt) return;
        if (!storageMatches()) {
            uncertain();
            return;
        }
        if (!reply) {
            uncertain(failure);
            return;
        }
        confirm(reply);
    }

    function confirm({operation, current: snapshot}) {
        const notices = {
            APPLIED: 'Тарифы сохранены',
            CONFLICT: 'Другой сотрудник изменил тарифы. Сверьте актуальные цены с черновиком.',
            CLOSED: 'Операция закрыта без записи.',
            FAILED: 'Сервер отклонил сохранение. Сверьте цены перед новой попыткой.'
        };
        const notice = notices[operation.state];
        if (!snapshot) {
            detached.textContent = 'Цены черновика — ' + active.draft.values.join(' · ');
            detached.hidden = false;
            context.hidden = true;
            active.row?.remove();
            setState('missing', notice + ' Исходная тарифная строка больше недоступна.', 'warning');
            discardButton.focus();
            return;
        }
        if (operation.state === 'APPLIED') {
            finish(snapshot.prices, notice, 'success');
            return;
        }
        if (!active.pencil) {
            // The row may have become visible again after this page was rendered.
            detached.textContent = 'Цены черновика — ' + active.draft.values.join(' · ') +
                '. Цены сервера — ' + describe(snapshot.prices);
            setState('missing', notice + ' Чтобы открыть таблицу с актуальными данными, обновите прайс.', 'warning');
            return;
        }
        active.draft.operation = null;
        if (operation.state === 'CONFLICT' || !equalPrices(active.draft.original, snapshot.prices)) {
            conflict(snapshot.prices, notice);
        } else {
            setState('editing', notice, 'warning');
        }
        preserve();
    }

    pencils.forEach(pencil => pencil.addEventListener('click', () => {
        if (active || pencil.disabled || !uuid.test(pencil.dataset.agencyTariffInstance) || !inspectAndRestore()) return;
        begin(pencil);
        setState('editing');
    }));
    discardButton.addEventListener('click', discard);
    find('accept').addEventListener('click', () => {
        if (active?.state === 'conflict') finish(active.server, 'Показаны актуальные тарифы.');
    });
    find('rebase').addEventListener('click', () => {
        if (active?.state !== 'conflict') return;
        active.draft.original = active.server;
        active.server = null;
        setState('editing', 'Сверьте черновик и снова нажмите «Сохранить». Цены сервера — ' +
            describe(active.draft.original), 'warning');
        preserve();
        active.inputs[0].focus();
    });
    reconcileButton.addEventListener('click', () => {
        if (!active) inspectAndRestore();
        else if (active.state === 'uncertain' && storageMatches()) return send(true);
    });
    card.addEventListener('keydown', event => {
        if (!active || event.isComposing || event.key !== 'Escape') return;
        event.preventDefault();
        event.stopPropagation();
        discard();
    });

    function inspectAndRestore() {
        const checked = readStored();
        const draft = checked.draft;
        if (checked.unavailable || checked.corrupt || (draft !== null && !restoredDraft(draft, actor, actorInstance))) {
            pencils.forEach(pencil => { pencil.disabled = true; });
            reconcileButton.textContent = 'Повторить чтение черновика';
            reconcileButton.hidden = !checked.unavailable;
            announce(checked.unavailable ?
                'Хранилище черновика временно недоступно. Повторите чтение или обновите страницу.' :
                'Не удалось прочитать черновик операции. Сохранение недоступно до диагностики.', 'warning');
            return false;
        }
        storedSnapshot = JSON.stringify(draft);
        reconcileButton.textContent = reconcileLabel;
        reconcileButton.hidden = true;
        storage.hidden = true;
        if (draft === null) {
            pencils.forEach(pencil => { pencil.disabled = false; });
            announce('');
            return true;
        }
        const pencil = pencils.find(button => button.dataset.agencyEdit === draft.id &&
            button.dataset.agencyTariffInstance === draft.tariffInstance);
        const server = begin(pencil, draft);
        if (draft.operation) uncertain();
        else if (!server) setState('missing', 'Исходная тарифная строка больше недоступна.', 'warning');
        else if (!equalPrices(draft.original, server)) conflict(server, 'Сверьте цены сервера с восстановленным черновиком.');
        else setState('editing', 'Черновик восстановлен.');
        return false;
    }

    inspectAndRestore();
}

const root = globalThis.document?.querySelector('[data-agency-api]');
if (root && window.apeRequest) mount(root, window.apeRequest);
