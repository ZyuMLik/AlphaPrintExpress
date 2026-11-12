(() => {
    const dialog = document.querySelector('#paperEditor');
    if (!dialog) {
        return;
    }

    const stock = document.querySelector('#stock');
    const stockScroll = document.querySelector('#stockScroll');
    const recovery = document.querySelector('#paperEditorRecovery');
    const saved = document.querySelector('#paperEditorSaved');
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
    const refresh = dialog.querySelector('[data-editor-refresh]');
    const login = dialog.querySelector('[data-editor-login]');
    const reload = dialog.querySelector('[data-editor-reload]');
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
    const drafts = readDrafts();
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
            return new Map(Object.entries(JSON.parse(sessionStorage.getItem(storageKey) ?? '{}')));
        } catch {
            return new Map();
        }
    }

    function remember(state) {
        const draft = state.draft;
        if (hasDraft(draft)) {
            drafts.set(state.id, draft);
        } else {
            drafts.delete(state.id);
        }
        try {
            sessionStorage.setItem(storageKey, JSON.stringify(Object.fromEntries(drafts)));
        } catch {
            // The in-memory draft remains available while this page is open.
        }
        showRecovery();
    }

    function hasDraft(draft) {
        return Boolean(draft.pending || draft.delta || Object.keys(draft.changes).length);
    }

    function showRecovery() {
        recovery.replaceChildren();
        for (const [id, draft] of drafts) {
            if (!draft.pending) {
                continue;
            }
            const button = document.createElement('button');
            button.type = 'button';
            button.className = 'pv2-editor-button';
            button.dataset.recoverPaper = id;
            button.textContent = 'Открыть незавершённую операцию · позиция ' + id;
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
        retry.hidden = !draft.pending || auth;
        retry.disabled = busy || reading;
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
        save.disabled = fields.disabled || auth || needsRefresh || Boolean(error) || (!changed && delta === 0);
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

    async function request(state, pending) {
        const headers = {Accept: 'application/json, application/problem+json'};
        if (pending) {
            headers[csrfHeader] = csrf;
            headers['Content-Type'] = 'application/json';
            headers['Idempotency-Key'] = pending.key;
        }
        const response = await fetch(dialog.dataset.api + '/' + state.id, {
            method: pending ? 'PUT' : 'GET', headers, body: pending?.body,
            credentials: 'same-origin', redirect: 'manual', signal: AbortSignal.timeout(15000)
        });
        const type = response.headers.get('Content-Type') ?? '';
        if (response.type === 'opaqueredirect' || response.redirected ||
            response.status === 401 || response.status === 403) {
            return {auth: true};
        }
        if (!/^application\/(?:problem\+)?json(?:;|$)/i.test(type)) {
            return {status: response.status};
        }
        return {status: response.status, data: await response.json()};
    }

    function validSnapshot(state, data) {
        return typeof data?.version === 'string' && /^[0-9]+$/.test(data.version) &&
            String(data.paper?.id) === state.id && Number.isInteger(data.paper.sheets) &&
            typeof data.paper.name === 'string' && typeof data.paper.cell === 'string';
    }

    function showAuth(state) {
        state.auth = true;
        tell('Доступ к редактору истёк или отклонён. Войдите снова под той же учётной записью и обновите эту страницу. Черновик сохранён в этой вкладке.', true);
    }

    async function readSnapshot(state, rebase = false) {
        state.reading = true;
        render();
        let result;
        try {
            result = await request(state);
        } catch {
            result = {};
        }
        if (current !== state || !dialog.open) {
            return;
        }
        state.reading = false;
        const snapshotLoaded = result.status === 200 && validSnapshot(state, result.data);
        if (shakti.hidden) {
            showShakti(snapshotLoaded && result.data.paper.sheets < 0);
        }
        if (result.auth) {
            showAuth(state);
        } else if (snapshotLoaded) {
            state.needsRefresh = false;
            setSnapshot(state, result.data, rebase);
            remember(state);
            if (state.draft.pending) {
                tell('Исходная команда сохранена. Повторите её явно, чтобы получить результат.');
            } else if (state.needsRefresh) {
                tell('Данные изменились после создания черновика. Обновите снимок и проверьте изменения.', true);
            } else {
                tell(rebase ? 'Данные обновлены. Проверьте черновик перед сохранением.' : '');
            }
        } else {
            state.needsRefresh = true;
            tell(result.status === 404 ? 'Позиция отсутствует в каталоге.' : 'Не удалось загрузить актуальные данные. Попробуйте обновить их.', true);
        }
        render();
        if (!closeWarning.hidden) {
            return;
        }
        if (!state.auth && !state.draft.pending && !state.needsRefresh && !deltaField.disabled && state.snapshot) {
            deltaField.focus();
        } else if (state.draft.pending && !state.auth) {
            retry.focus();
        } else if (!state.auth && state.snapshot && !state.needsRefresh) {
            metadataPanel.querySelector('summary').focus();
        }
    }

    function openEditor(id, opener) {
        if (dialog.open) {
            return;
        }
        const draft = drafts.get(id) ?? {delta: '', changes: {}};
        const row = Array.from(stock.rows).find(item => item.dataset.paperId === id);
        current = {id, opener, row, draft};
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
            command.expectedOfficeId = state.snapshot.paper.officePaper?.id;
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
        const office = stockScroll.dataset.officeId;
        let row = state.row;
        if (!paper || (office && String(paper.officePaper?.id) !== office)) {
            if (!row) {
                return;
            }
            row.remove();
        } else {
            if (!row) {
                row = state.row = dialog.querySelector('#paperEditorRow').content.querySelector('tr').cloneNode(true);
                row.dataset.paperId = paper.id;
            }
            const cells = row.cells;
            cells[0].querySelector('span').textContent = paper.cell;
            cells[1].querySelector('span').textContent = paper.name;
            cells[2].textContent = densityLabel(paper);
            cells[3].textContent = formatLabel(paper);
            const remaining = cells[4].querySelector('span');
            remaining.textContent = stockLabel(paper.sheets);
            remaining.classList.toggle('pv2-stock-untracked', paper.sheets < 0);
            remaining.classList.toggle('pv2-stock-low', paper.sheets >= 0 && paper.sheets < 20);
            cells[5].textContent = paper.officePaper?.office ?? '—';
            Object.assign(row.dataset, {density: paper.density, width: paper.width, height: paper.height,
                sheets: paper.sheets, changed: paper.dateOfChanges == null ? '' : Date.parse(paper.dateOfChanges)});
            if (row.parentNode !== stock) {
                stock.append(row);
            }
        }
        stock.dispatchEvent(new CustomEvent('papers:updated', {detail: row}));
    }

    function finishFailure(state, result) {
        const code = result.data?.code;
        if (result.auth) {
            showAuth(state);
        } else if (result.status === 409 && code === 'PAPER_LOCK_CONFLICT') {
            tell('Позиция временно заблокирована. Попробуйте повторить исходную команду чуть позже.', true);
        } else if (result.status === 409 &&
            ['PAPER_VERSION_CONFLICT', 'PAPER_OFFICE_CONFLICT', 'IDEMPOTENCY_KEY_REUSED'].includes(code)) {
            delete state.draft.pending;
            state.needsRefresh = true;
            state.draft.review = true;
            const explanations = {
                PAPER_VERSION_CONFLICT: 'Данные изменились после открытия редактора.',
                PAPER_OFFICE_CONFLICT: 'Позиция теперь относится к другому филиалу.',
                IDEMPOTENCY_KEY_REUSED: 'Ключ уже использован для другой команды. Повтор заблокирован.'
            };
            tell(explanations[code] + ' Обновите снимок и проверьте сохранённый черновик.', true);
        } else if ([400, 404, 422, 428].includes(result.status) && typeof result.data?.detail === 'string') {
            delete state.draft.pending;
            state.needsRefresh = result.status === 404 || result.status === 422;
            tell(result.data.detail, true);
        } else {
            tell('Результат сохранения неизвестен. Изменение могло быть применено. Повторите исходную команду, чтобы получить её результат.', true);
        }
    }

    async function send(state, repeated) {
        state.busy = true;
        closeWarning.hidden = true;
        tell('Сохраняем…');
        render();
        let result;
        try {
            result = await request(state, state.draft.pending);
        } catch {
            result = {};
        }
        if (result.status === 200 && validSnapshot(state, result.data)) {
            state.draft = {delta: '', changes: {}};
            remember(state);
            let paper = result.data.paper;
            if (repeated) {
                const fresh = await request(state).catch(() => ({}));
                if (fresh.status !== 404 && !(fresh.status === 200 && validSnapshot(state, fresh.data))) {
                    state.busy = false;
                    state.needsRefresh = true;
                    tell('Операция подтверждена. Обновите данные, чтобы увидеть текущий остаток.');
                    render();
                    return;
                }
                paper = fresh.data?.paper;
            }
            updateTable(state, paper);
            saved.textContent = 'Изменения сохранены.';
            state.busy = false;
            dialog.close();
            return;
        }
        state.busy = false;
        finishFailure(state, result);
        remember(state);
        render();
        (state.auth ? login : state.draft.pending ? retry : state.needsRefresh ? refresh : deltaField).focus();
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
        current.draft.pending = {key: crypto.randomUUID(), body: JSON.stringify(command)};
        remember(current);
        send(current, false);
    });
    retry.addEventListener('click', () => {
        if (!retry.disabled && !retry.hidden) {
            send(current, true);
        }
    });
    refresh.addEventListener('click', () => {
        const state = current;
        readSnapshot(state, true).then(() => {
            if (current === state && dialog.open && !state.needsRefresh && !state.auth && state.snapshot) {
                updateTable(state, state.snapshot.paper);
            }
        });
    });
    reload.addEventListener('click', () => location.reload());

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
