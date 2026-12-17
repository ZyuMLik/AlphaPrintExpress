(() => {
    const dialog = document.querySelector('#paperEditor');
    if (!dialog) {
        return;
    }

    const stock = document.querySelector('#stock');
    const recovery = document.querySelector('#paperEditorRecovery');
    const saved = document.querySelector('#paperOperationStatus');
    const form = dialog.querySelector('form');
    const title = dialog.querySelector('h2');
    const shakti = dialog.querySelector('.pv2-editor-shakti');
    const shaktiPortrait = shakti.querySelector('img');
    const shaktiRemark = shakti.querySelector('p');
    const fields = dialog.querySelector('fieldset');
    const metadataPanel = dialog.querySelector('details');
    const deltaField = form.elements.namedItem('delta');
    const hint = dialog.querySelector('#paperDeltaHint');
    const deltaError = dialog.querySelector('#paperDeltaError');
    const loading = dialog.querySelector('.pv2-editor-loading');
    const content = dialog.querySelector('.pv2-editor-content');
    const message = dialog.querySelector('#paperEditorMessage');
    const close = dialog.querySelector('.pv2-editor-close');
    const closeWarning = dialog.querySelector('[data-editor-close-warning]');
    const continueEditing = dialog.querySelector('[data-editor-continue]');
    const save = dialog.querySelector('[type="submit"]');
    const retry = dialog.querySelector('[data-editor-retry]');
    const finishRecovery = dialog.querySelector('[data-editor-finish-recovery]');
    const refresh = dialog.querySelector('[data-editor-refresh]');
    const reviewOffice = dialog.querySelector('[data-editor-review-office]');
    const login = dialog.querySelector('[data-editor-login]');
    const reload = dialog.querySelector('[data-editor-reload]');
    const {request, write, needsRecovery, saveDraft, preserveBeforeReload} = window.apeRequest;
    const csrf = document.querySelector('meta[name="pv2-csrf"]').content;
    const csrfHeader = document.querySelector('meta[name="pv2-csrf-header"]').content;
    const metadataFields = ['name', 'cell', 'density', 'width', 'height', 'officeId'];
    const storageKey = 'ape.papers-v2.drafts:' + dialog.dataset.api + ':' + dialog.dataset.actor;
    const maxInt = 2147483647;
    const shaktiLines = [
        'Что вводишь?',
        'Что делаешь?',
        'Опять бумагу переводишь?',
        'На приладку учёл?',
        'Лишнего не бери!',
        'Точно всё посчитал?',
        'А пересчитать?',
        'Листы не потеряй!',
        'Склад всё видит.',
        'Без фокусов тут!',
        'Плюсуешь или списываешь?',
        'Не ошибись с остатком!',
        'А это точно не в брак?',
        'Проверил ячейку?',
        'Филиал не перепутал?',
        'Опять без учёта?',
        'Сколько-сколько листов?',
        'Сначала подумай, потом жми.',
        'Запасы сами себя не посчитают.',
        'Лишнего со склада не уносим.',
        'Шакти одобряет точность.',
        'Склад любит порядок.',
        'Бумага счёт любит.',
        'Остаток — дело серьёзное.',
        'Не мухлюй, я смотрю.',
        'Опять магия с остатками?',
        'Тут каждый лист на счету!',
        'Надеюсь, не «на глаз»?',
        'Бумага сама себя не спишет.',
        'Сейчас проверим твою математику.',
        'Не жадничай со складом.',
        'Минус в плюс не превращается.',
        'Склад — не бездонный мешок.',
        'Печатник, будь точен!',
        'Главное — без лишних списаний.'
    ];
    const untrackedShaktiLines = [
        'Без учёта? Хитро…',
        'О, тут считать не любим?',
        'Много — не значит бесконечно.',
        'Без учёта, но под присмотром.',
        'Эту стопку лучше не тревожить.'
    ];
    const storedDrafts = readDrafts();
    const drafts = storedDrafts ?? new Map();
    let current;

    function hideBrokenPortrait() {
        shaktiPortrait.hidden = true;
    }

    shaktiPortrait.addEventListener('error', hideBrokenPortrait);
    if (shaktiPortrait.complete && !shaktiPortrait.naturalWidth) {
        hideBrokenPortrait();
    }

    function showShakti(untracked) {
        const lines = untracked ? shaktiLines.concat(untrackedShaktiLines) : shaktiLines;
        const choices = lines.filter(line => line !== shaktiRemark.textContent);
        shaktiRemark.textContent = choices[Math.floor(Math.random() * choices.length)];
        shakti.hidden = false;
    }

    function readDrafts() {
        try {
            const records = new Map(Object.entries(JSON.parse(sessionStorage.getItem(storageKey) ?? '{}')));
            for (const draft of records.values()) {
                const pending = draft?.pending;
                if (pending?.outcome?.kind === 'rejected' && pending.outcome.receiptFinalized !== true) {
                    delete pending.outcome;
                }
            }
            return records;
        } catch {
            return null;
        }
    }

    function remember(state, draft = state.draft) {
        const records = Object.fromEntries(drafts);
        if (hasDraft(draft)) {
            records[state.id] = draft;
        } else {
            delete records[state.id];
        }
        const persisted = storedDrafts !== null && saveDraft(storageKey, records);
        if (draft === state.draft || persisted) {
            state.draft = draft;
            if (Object.hasOwn(records, state.id)) drafts.set(state.id, draft);
            else drafts.delete(state.id);
        }
        showRecovery();
        return persisted;
    }

    function hasDraft(draft) {
        return Boolean(draft.pending || draft.delta || Object.keys(draft.changes).length);
    }

    function showRecovery() {
        recovery.replaceChildren();
        for (const [id, draft] of drafts) {
            const button = document.createElement('button');
            button.type = 'button';
            button.className = 'pv2-editor-button';
            button.dataset.recoverPaper = id;
            button.textContent = (draft.pending ? 'Открыть незавершённую операцию' : 'Открыть черновик') + ' · позиция ' + id;
            button.addEventListener('click', () => openEditor(id, button));
            recovery.append(button);
        }
        recovery.hidden = !recovery.childElementCount;
    }

    function integer(value, min) {
        if (!/^[+-]?[0-9]+$/.test(String(value).trim())) {
            return null;
        }
        const number = Number(value);
        return Number.isInteger(number) && number >= min && number <= maxInt ? number : null;
    }

    function paperMetadata(paper) {
        return {name: paper.name, cell: paper.cell, density: paper.density,
            width: paper.width, height: paper.height, officeId: paper.officePaper?.id ?? ''};
    }

    function densityLabel(paper) {
        return paper.density + (paper.name.toLowerCase().includes('пластик') ? ' мкн' : ' г/м²');
    }

    const formatLabel = paper => paper.width + ' × ' + paper.height + ' мм';
    const stockLabel = sheets => sheets < 0 ? 'Без учёта' : sheets + ' л.';

    function validateDelta(snapshot, draft) {
        const paper = snapshot.paper;
        const delta = draft.delta.trim() ? integer(draft.delta, -maxInt - 1) : 0;
        if (paper.sheets < 0) {
            return {delta, error: delta === 0 ? '' : 'Для этой позиции изменение количества недоступно.'};
        }
        if (delta === null) {
            return {delta, error: 'Введите целое число в допустимом диапазоне.'};
        }
        const after = paper.sheets + delta;
        if (after < 0 || after > maxInt) {
            return {delta, error: after < 0
                ? 'Недостаточно листов для списания.' : 'Остаток превысит допустимое значение.'};
        }
        return {delta, error: ''};
    }

    function tell(text = '', error = false) {
        message.textContent = text;
        message.toggleAttribute('data-error', error);
    }

    function render() {
        const state = current;
        const {snapshot, busy, reading, needsRefresh, auth, draft} = state;
        loading.hidden = !reading;
        content.hidden = !snapshot;
        fields.disabled = busy || reading || Boolean(draft.pending);
        close.disabled = busy;
        refresh.hidden = !needsRefresh || auth || Boolean(draft.pending);
        refresh.disabled = reading || busy;
        reviewOffice.hidden = !needsOfficeReview(state) || auth || Boolean(draft.pending);
        reviewOffice.disabled = reading || busy || needsRefresh;
        const outcome = draft.pending?.outcome;
        retry.hidden = !draft.pending || Boolean(outcome) || Boolean(auth);
        retry.disabled = busy || reading;
        finishRecovery.hidden = !outcome;
        finishRecovery.disabled = busy || reading;
        login.hidden = reload.hidden = !auth;

        save.disabled = true;
        save.textContent = busy ? 'Сохранение…' : 'Сохранить';
        if (!snapshot) {
            return;
        }
        const paper = snapshot.paper;
        const {delta, error} = validateDelta(snapshot, draft);
        const changed = Object.keys(draft.changes).length > 0;
        deltaField.disabled = paper.sheets < 0;
        deltaField.setAttribute('aria-invalid', String(Boolean(error)));
        hint.hidden = deltaField.disabled;
        if (deltaError.textContent !== error) {
            deltaError.textContent = error;
        }
        save.disabled = fields.disabled || auth || needsRefresh || needsOfficeReview(state) ||
            Boolean(error) || (!changed && delta === 0);
    }

    function needsOfficeReview({snapshot, draft}) {
        return Boolean(snapshot && draft.delta.trim() &&
            draft.deltaOfficeId !== (snapshot.paper.officePaper?.id ?? null));
    }

    function setSnapshot(state, snapshot, rebase) {
        state.snapshot = snapshot;
        const paper = snapshot.paper;
        title.textContent = paper.name;
        const labels = {cell: paper.cell, density: densityLabel(paper), format: formatLabel(paper),
            office: paper.officePaper?.office ?? '—', sheets: stockLabel(paper.sheets)};
        for (const [key, value] of Object.entries(labels)) {
            dialog.querySelector('[data-paper-value="' + key + '"]').textContent = value;
        }
        const original = paperMetadata(paper);
        const draft = state.draft;
        if (draft.delta.trim() && !Object.hasOwn(draft, 'deltaOfficeId')) {
            draft.deltaOfficeId = null;
        }
        const changed = Object.keys(draft.changes).length > 0;
        if (!rebase && !draft.pending && (draft.review || (changed && draft.baseVersion !== snapshot.version))) {
            state.needsRefresh = true;
        }
        if (rebase || !state.needsRefresh) {
            draft.baseVersion = snapshot.version;
            delete draft.review;
        }
        for (const key of metadataFields) {
            if (draft.changes[key] === String(original[key])) {
                delete draft.changes[key];
            }
            form.elements.namedItem(key).value = draft.changes[key] ?? original[key];
        }
        deltaField.value = draft.delta;
        metadataPanel.open = changed;
    }

    function requestSnapshot(state, pending) {
        const headers = {Accept: 'application/json, application/problem+json'};
        headers['X-APE-Expected-Account'] = dialog.dataset.actor;
        if (pending) {
            headers[csrfHeader] = csrf;
            headers['Content-Type'] = 'application/json';
            headers['Idempotency-Key'] = pending.key;
        }
        const url = dialog.dataset.api + '/' + state.id;
        const options = {
            method: pending ? 'PUT' : 'GET', headers, body: pending?.body, cache: 'no-store'
        };
        return pending ? write(url, options, undefined, {actor: dialog.dataset.actor, authority: 'paperAdmin'}) :
            request(url, options);
    }

    function validSnapshot(state, data) {
        return typeof data?.version === 'string' && /^[0-9]+$/.test(data.version) &&
            String(data.paper?.id) === state.id && Number.isInteger(data.paper.sheets) &&
            typeof data.paper.name === 'string' && typeof data.paper.cell === 'string';
    }

    function showAuth(state, error) {
        state.auth = true;
        tell(error.message + ' При необходимости войдите под той же учётной записью в новой вкладке, затем обновите эту страницу.', true);
    }

    async function readSnapshot(state, rebase = false) {
        state.reading = true;
        render();
        let result;
        try {
            result = await requestSnapshot(state);
        } catch (error) {
            result = {status: error.status, error};
        }
        if (current !== state || !dialog.open) {
            return;
        }
        state.reading = false;
        const snapshotLoaded = result.status === 200 && validSnapshot(state, result.data);
        if (shakti.hidden) {
            showShakti(snapshotLoaded && result.data.paper.sheets < 0);
        }
        if (needsRecovery(result.error)) {
            showAuth(state, result.error);
        } else if (snapshotLoaded) {
            state.needsRefresh = false;
            setSnapshot(state, result.data, rebase);
            remember(state);
            if (state.draft.pending) {
                if (state.draft.pending.outcome) tellRecoveryFailure(state.draft.pending.outcome);
                else tell('Исходная команда сохранена. Повторите её явно, чтобы получить результат.');
            } else if (state.needsRefresh) {
                tell('Данные изменились после создания черновика. Обновите снимок и проверьте изменения.', true);
            } else if (needsOfficeReview(state)) {
                tell('Филиал позиции изменился или исходный филиал неизвестен. Проверьте количество и подтвердите его для текущего филиала.', true);
            } else {
                tell(state.draft.rejection?.detail ??
                    (rebase ? 'Данные обновлены. Проверьте черновик перед сохранением.' : ''));
            }
        } else {
            state.needsRefresh = true;
            tell(result.status === 404 ? 'Позиция отсутствует в каталоге.' :
                (result.error?.message ?? 'Не удалось загрузить актуальные данные.') + ' Обновите данные вручную.', true);
        }
        render();
        if (!closeWarning.hidden) {
            return;
        }
        if (!state.auth && !state.draft.pending && !state.needsRefresh && !deltaField.disabled && state.snapshot) {
            deltaField.focus();
        } else if (state.draft.pending && !state.auth) {
            (state.draft.pending.outcome ? finishRecovery : retry).focus();
        } else if (!state.auth && state.snapshot && !state.needsRefresh) {
            metadataPanel.querySelector('summary').focus();
        }
    }

    function openEditor(id, opener) {
        if (dialog.open) {
            return;
        }
        const draft = drafts.get(id) ?? {delta: '', changes: {}};
        current = {id, opener, draft};
        shakti.hidden = true;
        closeWarning.hidden = true;
        title.textContent = 'Редактирование бумаги';
        tell();
        dialog.showModal();
        title.focus();
        readSnapshot(current);
    }

    function updateDraft(event) {
        const state = current;
        if (!state.snapshot || state.draft.pending || state.busy) {
            return;
        }
        const {name, value} = event.target;
        if (name === 'delta') {
            if (state.draft.rejection) {
                delete state.draft.rejection;
                tell();
            }
            if (!Object.hasOwn(state.draft, 'deltaOfficeId') && value.trim()) {
                state.draft.deltaOfficeId = state.snapshot.paper.officePaper?.id ?? null;
            }
            state.draft.delta = value;
        } else if (metadataFields.includes(name)) {
            if (value === String(paperMetadata(state.snapshot.paper)[name])) {
                delete state.draft.changes[name];
            } else {
                state.draft.changes[name] = value;
            }
        }
        remember(state);
        render();
    }

    function makeCommand(state) {
        if (needsOfficeReview(state)) return;
        const {delta, error} = validateDelta(state.snapshot, state.draft);
        if (error) {
            tell(error, true);
            return;
        }
        const command = {expectedVersion: state.snapshot.version, delta};
        if (Object.keys(state.draft.changes).length) {
            metadataPanel.open = true;
            if (!form.reportValidity()) {
                return;
            }
            const values = Object.assign(paperMetadata(state.snapshot.paper), state.draft.changes);
            const metadata = {name: values.name, cell: values.cell, density: integer(values.density, 1),
                width: integer(values.width, 1), height: integer(values.height, 1), officeId: integer(values.officeId, 1)};
            if (!metadata.name.trim() || !metadata.cell.trim() || Object.values(metadata).includes(null)) {
                tell('Проверьте название, ячейку, филиал и целые положительные значения плотности и формата.', true);
                return;
            }
            command.metadata = metadata;
        } else {
            command.expectedOfficeId = state.draft.deltaOfficeId;
            if (!command.expectedOfficeId) {
                metadataPanel.open = true;
                tell('Укажите филиал в характеристиках позиции.', true);
                form.elements.namedItem('officeId').focus();
                return;
            }
        }
        return command;
    }

    function updateTable(state, paper) {
        stock.dispatchEvent(new CustomEvent('papers:updated', {detail: {id: state.id, paper}}));
    }

    function finalizedRejection(result) {
        const problem = result.data;
        if (problem?.receiptFinalized !== true || problem.status !== result.status ||
            typeof problem.detail !== 'string' || !problem.detail.trim()) return;
        const {code, field, detail} = problem;
        if ((result.status === 404 && code === 'NOT_FOUND') ||
            (result.status === 422 && field === 'delta' &&
                ['NEGATIVE_STOCK', 'UNTRACKED_STOCK', 'STOCK_OVERFLOW'].includes(code)) ||
            (result.status === 422 && field === 'metadata.officeId' && code === 'UNKNOWN_OFFICE')) {
            return {kind: 'rejected', code, detail, receiptFinalized: true};
        }
        if (result.status === 409 && typeof problem.currentVersion === 'string' &&
            /^[0-9]+$/.test(problem.currentVersion) &&
            ((code === 'PAPER_VERSION_CONFLICT' && field === 'expectedVersion') ||
             (code === 'PAPER_OFFICE_CONFLICT' && field === 'expectedOfficeId'))) {
            return {kind: 'rejected', code, review: true, receiptFinalized: true,
                detail: detail + ' Обновите снимок и проверьте сохранённый черновик.'};
        }
    }

    function finishFailure(state, result) {
        const outcome = finalizedRejection(result);
        if (outcome) return outcome;
        const code = result.data?.code;
        if (needsRecovery(result.error)) {
            showAuth(state, result.error);
        } else if (['stale-csrf', 'refreshed-csrf', 'forbidden'].includes(result.error?.kind)) {
            tell(result.error.message + ' Исходная команда сохранена.', true);
        } else if (result.status === 409 && code === 'PAPER_LOCK_CONFLICT') {
            tell('Позиция временно заблокирована. Попробуйте повторить исходную команду чуть позже.', true);
        } else if (result.status === 409 && code === 'IDEMPOTENCY_KEY_REUSED') {
            tell('Сервер обнаружил другую команду с этим ключом. Исходная команда сохранена. Обратитесь к администратору.', true);
        } else {
            tell((result.error ? result.error.message + ' ' : '') +
                'Результат сохранения неизвестен. Изменение могло быть применено. Повторите исходную команду, чтобы получить её результат.', true);
        }
    }

    function tellRecoveryFailure(outcome) {
        const result = outcome.kind === 'applied' ? 'Сервер подтвердил сохранение.' : outcome.detail;
        tell(result + ' Браузер не смог очистить исходную команду. Нажмите «Завершить восстановление», когда хранилище станет доступно.', true);
    }

    function completeLocally(state) {
        const {pending, ...draft} = state.draft;
        const outcome = pending.outcome;
        const next = outcome.kind === 'applied' ? {delta: '', changes: {}} : {
            ...draft, review: outcome.review, rejection: {key: pending.key, code: outcome.code, detail: outcome.detail}
        };
        if (!remember(state, next)) {
            tellRecoveryFailure(outcome);
            return false;
        }
        state.needsRefresh = true;
        if (outcome.kind === 'rejected') {
            tell(outcome.detail, true);
        } else {
            tell('Сохранение подтверждено. Обновите данные, чтобы увидеть текущий остаток.');
        }
        return true;
    }

    async function send(state, repeated, command = state.draft.pending) {
        const previous = state.draft.pending;
        state.draft.pending = {
            key: command.key,
            body: command.body,
            status: 'unknown'
        };
        if (!remember(state)) {
            if (previous) state.draft.pending = previous;
            else delete state.draft.pending;
            tell('Запрос не отправлен. Браузер не сохранил исходную команду для восстановления после обновления страницы.', true);
            render();
            return;
        }
        state.busy = true;
        closeWarning.hidden = true;
        tell('Сохраняем…');
        render();
        let result;
        try {
            result = await requestSnapshot(state, state.draft.pending);
        } catch (error) {
            result = {status: error.status, data: error.problem, error};
        }
        if (result.status === 200 && validSnapshot(state, result.data)) {
            state.draft.pending.outcome = {kind: 'applied'};
            if (!completeLocally(state)) {
                state.busy = false;
                render();
                finishRecovery.focus();
                return;
            }
            let paper = result.data.paper;
            if (repeated) {
                const fresh = await requestSnapshot(state).catch(error => ({status: error.status, error}));
                if (fresh.status !== 404 && !(fresh.status === 200 && validSnapshot(state, fresh.data))) {
                    state.busy = false;
                    state.needsRefresh = true;
                    if (needsRecovery(fresh.error)) showAuth(state, fresh.error);
                    else tell('Операция подтверждена. Обновите данные, чтобы увидеть текущий остаток.');
                    render();
                    return;
                }
                paper = fresh.data?.paper;
            }
            updateTable(state, paper);
            saved.textContent = 'Изменения сохранены.';
            state.busy = false;
            const {opener} = state;
            if (Object.hasOwn(opener.dataset, 'editPaper') && opener.isConnected && !opener.closest('[hidden]')) {
                opener.classList.add('pv2-edit-paper-save-return');
            }
            dialog.close();
            return;
        }
        state.busy = false;
        const outcome = finishFailure(state, result);
        if (outcome) {
            state.draft.pending.outcome = outcome;
            completeLocally(state);
        } else remember(state);
        render();
        if (state.auth) login.focus();
        else if (state.draft.pending?.outcome) finishRecovery.focus();
        else if (state.draft.pending) retry.focus();
        else (state.needsRefresh ? refresh : deltaField).focus();
    }

    form.addEventListener('input', updateDraft);
    form.addEventListener('submit', event => {
        event.preventDefault();
        if (save.disabled) {
            return;
        }
        const command = makeCommand(current);
        if (!command) {
            return;
        }
        if (!globalThis.crypto?.randomUUID) {
            tell('Безопасное сохранение доступно только по HTTPS или на локальном стенде.', true);
            return;
        }
        saved.textContent = '';
        send(current, false, {key: crypto.randomUUID(), body: JSON.stringify(command)});
    });
    retry.addEventListener('click', () => {
        if (!retry.disabled && !retry.hidden) {
            send(current, true);
        }
    });
    finishRecovery.addEventListener('click', () => {
        if (finishRecovery.hidden || finishRecovery.disabled) return;
        const state = current;
        const applied = state.draft.pending.outcome.kind === 'applied';
        if (!completeLocally(state)) return;
        readSnapshot(state).then(() => {
            if (current === state && state.snapshot && !state.needsRefresh && !state.auth) {
                updateTable(state, state.snapshot.paper);
                if (applied) tell('Сохранение подтверждено. Данные обновлены.');
            }
        });
    });
    refresh.addEventListener('click', () => {
        const state = current;
        readSnapshot(state, true).then(() => {
            if (current === state && dialog.open && !state.needsRefresh && !state.auth && state.snapshot) {
                updateTable(state, state.snapshot.paper);
            }
        });
    });
    reviewOffice.addEventListener('click', () => {
        const state = current;
        if (reviewOffice.hidden || reviewOffice.disabled) return;
        state.draft.deltaOfficeId = state.snapshot.paper.officePaper?.id ?? null;
        remember(state);
        tell('Количество подтверждено для текущего филиала. Проверьте операцию перед сохранением.');
        render();
        deltaField.focus();
    });
    reload.addEventListener('click', () => {
        if (storedDrafts === null) {
            tell('Браузер не смог прочитать сохранённые черновики. Скопируйте введённые значения перед обновлением.', true);
        } else if (!hasDraft(current.draft) || preserveBeforeReload(storageKey, Object.fromEntries(drafts), message)) {
            location.reload();
        }
    });

    function requestClose() {
        if (current.busy) {
            return;
        }
        if (!hasDraft(current.draft)) {
            dialog.close();
            return;
        }
        if (closeWarning.hidden) {
            current.focusBeforeClose = document.activeElement;
            closeWarning.hidden = false;
        }
        continueEditing.focus();
    }

    function resumeEditing() {
        closeWarning.hidden = true;
        const previous = current.focusBeforeClose;
        if (dialog.contains(previous) && previous !== close && !previous.matches(':disabled')) {
            previous.focus();
        } else {
            (deltaField.matches(':disabled') || content.hidden ? close : deltaField).focus();
        }
    }

    close.addEventListener('click', requestClose);
    continueEditing.addEventListener('click', resumeEditing);
    dialog.querySelector('[data-editor-close-draft]').addEventListener('click', () => {
        if (!current.busy) {
            dialog.close();
        }
    });
    dialog.querySelector('[data-editor-discard]').addEventListener('click', () => {
        if (current.busy || current.draft.pending) {
            tell('Сначала завершите или проверьте незавершённую операцию.', true);
            return;
        }
        if (!remember(current, {delta: '', changes: {}})) {
            tell('Не удалось удалить черновик. Данные сохранены для восстановления.', true);
            return;
        }
        dialog.close();
    });

    function dismissByEscape(event) {
        event.preventDefault();
        if (event.repeat) {
            return;
        }
        if (closeWarning.hidden) {
            requestClose();
        } else {
            resumeEditing();
        }
    }

    dialog.addEventListener('cancel', dismissByEscape);
    dialog.addEventListener('keydown', event => {
        if (event.key === 'Escape') {
            event.stopPropagation();
            dismissByEscape(event);
        }
    });
    dialog.addEventListener('close', () => {
        const {id, opener} = current;
        current = undefined;
        const replacement = Array.from(recovery.children).find(button => button.dataset.recoverPaper === id);
        const target = opener.isConnected && !opener.closest('[hidden]') ? opener :
            (replacement ?? document.querySelector('#paperSearch'));
        target.focus({preventScroll: true});
    });
    stock.addEventListener('focusout', event => {
        event.target.classList.remove('pv2-edit-paper-save-return');
    });
    stock.addEventListener('keydown', event => {
        if (!event.target.classList.contains('pv2-edit-paper-save-return')) return;
        // A held Enter can repeat after the save completes and focus returns.
        if (event.key === 'Enter' && event.repeat) {
            event.preventDefault();
            return;
        }
        event.target.classList.remove('pv2-edit-paper-save-return');
    });
    for (const button of stock.querySelectorAll('[data-edit-paper]')) {
        button.prepend(button.nextElementSibling);
        button.hidden = false;
    }
    stock.addEventListener('click', event => {
        const button = event.target.closest('[data-edit-paper]');
        if (button) {
            openEditor(button.closest('tr').dataset.paperId, button);
        }
    });
    showRecovery();
})();
