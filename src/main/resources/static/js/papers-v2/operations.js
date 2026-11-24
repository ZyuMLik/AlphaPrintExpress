(() => {
    const stock = document.getElementById('stock');
    const status = document.getElementById('paperOperationStatus');
    const {request, write, refreshSession, showActions, RequestError, captureFields, restoreFields,
        saveDraft, readDraft, clearDraft, preserveBeforeReload} = window.apeRequest;
    const accept = {Accept: 'application/json, application/problem+json'};
    const unknownOutcome = 'Результат операции не подтверждён. Проверьте каталог и журнал перед новой попыткой.';

    class RejectedRequest extends Error {
        constructor(message, fields, code) {
            super(message);
            this.fields = fields;
            this.code = code;
        }
    }

    function canOpen(event) {
        return !event.defaultPrevented && event.button === 0 &&
            !event.ctrlKey && !event.metaKey && !event.shiftKey && !event.altKey;
    }

    function dialogControls(id) {
        const dialog = document.getElementById(id);
        if (typeof dialog?.showModal !== 'function') return null;
        const message = dialog.querySelector('[data-operation-message]');
        const actions = dialog.querySelector('[data-request-actions]');
        const closeButtons = dialog.querySelectorAll('[data-operation-close]');
        let opener;
        let reading;
        let busy = false;

        for (const button of closeButtons) {
            button.addEventListener('click', () => dialog.close());
        }
        dialog.addEventListener('cancel', event => {
            if (busy) event.preventDefault();
        });
        dialog.addEventListener('close', () => {
            if (dialog.open) return;
            reading?.abort();
            const target = opener?.isConnected && !opener.closest('[hidden]') ? opener :
                document.getElementById('paperSearch');
            target?.focus({preventScroll: true});
        });

        return {
            dialog, message, actions,
            open(link) {
                opener = link;
                reading?.abort();
                reading = new AbortController();
                message.textContent = '';
                showActions(actions);
                dialog.showModal();
                return reading.signal;
            },
            busy(value) {
                busy = value;
                for (const button of closeButtons) button.disabled = value;
            }
        };
    }

    async function send(url, options, {expected, timeout, scope} = {}) {
        try {
            const payload = {...options, headers: {...accept, ...options.headers}};
            const settings = {timeout, empty: expected === 204};
            const result = scope ? await write(url, payload, settings, scope) : await request(url, payload, settings);
            if (expected && result.status !== expected) throw new RequestError('invalid', result.status);
            return result.data;
        } catch (error) {
            if (error.kind !== 'http') throw error;
            const {status, problem} = error;
            if (status === 404) {
                throw new RejectedRequest('Позиция бумаги не найдена. Обновите каталог.', null, problem?.code);
            }
            if (status < 500 || problem?.code === 'PAPER_WRITES_PAUSED') {
                throw new RejectedRequest(problem?.detail ?? 'Сервер отклонил запрос.', problem?.fields, problem?.code);
            }
            throw error;
        }
    }

    function read(url, signal, actor) {
        const headers = actor ? {'X-APE-Expected-Account': actor} : undefined;
        return send(url, {cache: 'no-store', signal, headers}, {timeout: 12000});
    }

    function post(form, values, expected, scope) {
        return send(form.action, {method: 'POST', body: values}, {expected, scope});
    }

    function removeRequest(url, operation) {
        const csrf = document.querySelector('meta[name="pv2-csrf"]')?.content;
        const csrfHeader = document.querySelector('meta[name="pv2-csrf-header"]')?.content || 'X-CSRF-TOKEN';
        if (!csrf) throw new RequestError('forbidden');
        return send(url, {
            method: 'DELETE',
            headers: {'Content-Type': 'application/json', [csrfHeader]: csrf,
                'Idempotency-Key': operation.key},
            body: operation.body
        }, {expected: 204, scope: {actor: remove.dialog.dataset.actor, authority: 'paperDelete'}});
    }

    function rejected(error) {
        return error instanceof RejectedRequest ||
            ['unauthorized', 'account-changed', 'forbidden', 'stale-csrf', 'refreshed-csrf'].includes(error.kind);
    }

    function explain(error, fallback) {
        return error instanceof RequestError || error instanceof RejectedRequest ? error.message : fallback;
    }

    function uuidV4() {
        if (crypto.randomUUID) return crypto.randomUUID();
        const bytes = new Uint8Array(16);
        crypto.getRandomValues(bytes);
        bytes[6] = (bytes[6] & 0x0f) | 0x40;
        bytes[8] = (bytes[8] & 0x3f) | 0x80;
        const hex = [...bytes].map(value => value.toString(16).padStart(2, '0')).join('');
        return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
    }

    function publish(id, paper, message) {
        stock.dispatchEvent(new CustomEvent('papers:updated', {detail: {id, paper}}));
        status.textContent = message;
    }

    function paperSnapshot(paper, id = paper?.id) {
        if (!Number.isSafeInteger(id) || id <= 0 || paper?.id !== id ||
            typeof paper.name !== 'string' || typeof paper.cell !== 'string' ||
            ![paper.sheets, paper.density, paper.width, paper.height].every(Number.isSafeInteger)) {
            throw new Error('Invalid paper');
        }
        return paper;
    }

    const create = dialogControls('paperCreate');
    if (create) {
        const form = create.dialog.querySelector('form');
        const link = document.querySelector('[data-paper-create]');
        const submit = form.querySelector('[type="submit"]');
        const untracked = form.querySelector('[data-untracked]');
        const sheets = form.elements.namedItem('sheets');
        const errors = form.querySelector('[data-field-errors]');
        const fields = form.querySelectorAll('input:not([type="hidden"]), select');
        const draftKey = 'ape.papers-v2.create:' + form.action + ':' + create.dialog.dataset.actor;
        const checked = form.querySelector('[data-create-confirm-checked]');
        const discard = form.querySelector('[data-create-discard]');
        let draft;
        let writing = false;
        let uncertain = false;
        let restoreBlocked = false;
        const scope = {actor: create.dialog.dataset.actor, authority: 'paperAdmin'};

        function keepDraft() {
            draft = {fields: captureFields(fields), uncertain};
            return saveDraft(draftKey, draft);
        }

        function clearErrors() {
            errors.replaceChildren();
            errors.hidden = true;
            for (const field of form.querySelectorAll('[aria-invalid]')) field.removeAttribute('aria-invalid');
        }

        function resetForm() {
            draft = undefined;
            form.reset();
            sheets.disabled = submit.disabled = uncertain = false;
            checked.hidden = true;
            discard.hidden = true;
            clearErrors();
        }

        checked.addEventListener('click', () => {
            submit.disabled = uncertain = false;
            checked.hidden = true;
            discard.hidden = false;
            create.message.textContent = 'Если позиция не добавлена, проверьте поля и отправьте форму вручную.';
            keepDraft();
        });
        discard.addEventListener('click', () => {
            clearDraft(draftKey);
            resetForm();
            create.message.textContent = '';
            showActions(create.actions);
        });

        link.addEventListener('click', async event => {
            if (!canOpen(event)) return;
            event.preventDefault();
            status.textContent = '';
            const saved = draft ?? readDraft(draftKey);
            resetForm();
            restoreBlocked = Boolean(saved);
            create.open(link);
            if (saved) {
                draft = saved;
                submit.disabled = true;
                create.busy(true);
                try {
                    await refreshSession(scope);
                } catch (error) {
                    create.message.textContent = error.message + ' Исходный черновик сохранён.';
                    showActions(create.actions, error, () => preserveBeforeReload(draftKey, saved, create.message));
                    return;
                } finally {
                    create.busy(false);
                }
                restoreBlocked = false;
                restoreFields(fields, saved.fields);
                sheets.disabled = untracked.checked;
                submit.disabled = uncertain = saved.uncertain;
                checked.hidden = !uncertain;
                discard.hidden = uncertain;
                create.message.textContent = uncertain ? unknownOutcome : 'Черновик восстановлен. Проверьте поля перед отправкой.';
            }
        });
        untracked.addEventListener('change', () => { sheets.disabled = untracked.checked; });
        form.addEventListener('input', () => { if (draft && !restoreBlocked) keepDraft(); });
        form.addEventListener('submit', async event => {
            event.preventDefault();
            if (!create.dialog.open || writing || uncertain || restoreBlocked) return;
            writing = true;
            uncertain = true;
            if (!keepDraft()) {
                writing = uncertain = false;
                keepDraft();
                create.message.textContent = 'Запрос не отправлен. Браузер не смог сохранить данные для проверки результата.';
                return;
            }
            submit.disabled = true;
            discard.hidden = true;
            create.busy(true);
            clearErrors();
            showActions(create.actions);
            create.message.textContent = 'Добавляем бумагу…';
            try {
                const values = new URLSearchParams(new FormData(form));
                if (untracked.checked) values.set('sheets', '-1');
                const paper = paperSnapshot(await post(form, values, 201, scope));
                const message = 'Бумага добавлена в филиале «' + paper.officePaper.office + '».';
                publish(paper.id, paper, message);
                stock.dispatchEvent(new CustomEvent('papers:created', {detail: {paper, message}}));
                create.message.textContent = '';
                uncertain = false;
                draft = undefined;
                clearDraft(draftKey);
                create.dialog.close();
            } catch (error) {
                uncertain = !rejected(error);
                keepDraft();
                const reason = explain(error, '');
                create.message.textContent = uncertain ? [reason, unknownOutcome].filter(Boolean).join(' ') : reason;
                checked.hidden = !uncertain;
                discard.hidden = uncertain;
                showActions(create.actions, error, () => preserveBeforeReload(draftKey,
                    {fields: captureFields(fields), uncertain}, create.message));
                let firstInvalid;
                for (const [name, detail] of Object.entries(error.fields ?? {})) {
                    const item = document.createElement('li');
                    item.textContent = detail;
                    errors.append(item);
                    const field = form.elements.namedItem(name);
                    if (field?.type !== 'hidden') {
                        field?.setAttribute('aria-invalid', 'true');
                        firstInvalid ??= field;
                    }
                }
                errors.hidden = !errors.childElementCount;
                firstInvalid?.focus();
            } finally {
                writing = false;
                submit.disabled = uncertain;
                create.busy(false);
            }
        });
        create.dialog.addEventListener('close', () => {
            if (!create.dialog.open && create.message.textContent && !writing && !restoreBlocked) {
                keepDraft();
            }
        });
    }

    const remove = dialogControls('paperDelete');
    if (remove) {
        const form = remove.dialog.querySelector('form');
        const submit = form.querySelector('[type="submit"]');
        const details = remove.dialog.querySelector('[data-delete-details]');
        const input = form.elements.namedItem('paperID');
        const protectedDelete = remove.dialog.dataset.protectedDelete === 'true';
        const previewUrl = remove.dialog.dataset.paperUrl.replace(/\/api\/papers$/, '/api/papers-v2');
        const retry = remove.dialog.querySelector('[data-delete-retry]');
        const recovery = document.getElementById('paperDeleteRecovery');
        const storageKey = 'ape.papers-v2.delete:' + previewUrl + ':' + remove.dialog.dataset.actor;
        let pending = {};
        let storageReadable = true;
        try {
            pending = JSON.parse(sessionStorage.getItem(storageKey)) ?? {};
        } catch {
            storageReadable = false;
        }
        let snapshot;
        let reading;
        let busy = false;
        let operation;

        function persistPending() {
            const persisted = storageReadable && saveDraft(storageKey, pending);
            renderRecovery();
            return persisted;
        }

        function forgetPending(id) {
            delete pending[id];
            if (!persistPending()) {
                pending[id] = operation;
                renderRecovery();
                return false;
            }
            operation = undefined;
            return true;
        }

        function renderRecovery() {
            if (!recovery) return;
            recovery.replaceChildren();
            for (const id of Object.keys(pending)) {
                const button = document.createElement('button');
                button.type = 'button';
                button.className = 'pv2-operation-button';
                button.textContent = 'Проверить удаление · позиция ' + id;
                button.addEventListener('click', () => openDelete(Number(id), button));
                recovery.append(button);
            }
            recovery.hidden = !recovery.childElementCount;
        }

        if (typeof HTMLElement.prototype.hidePopover === 'function') {
            const openMenu = () => stock.querySelector('[data-paper-menu]:popover-open');
            function positionMenu(menu) {
                const trigger = menu.previousElementSibling.getBoundingClientRect();
                const {width, height} = menu.getBoundingClientRect();
                const {clientWidth, clientHeight} = document.documentElement;
                const table = stock.closest('#stockScroll').getBoundingClientRect();
                if (trigger.bottom <= 0 || trigger.top >= clientHeight ||
                    trigger.right <= table.left || trigger.left >= table.right) {
                    menu.hidePopover();
                    return false;
                }
                const gap = 6;
                const left = Math.max(gap, Math.min(trigger.left, clientWidth - width - gap));
                const below = trigger.bottom + gap;
                const top = below + height <= clientHeight - gap ? below : Math.max(gap, trigger.top - height - gap);
                menu.style.inset = 'auto';
                menu.style.margin = '0';
                menu.style.left = left + 'px';
                menu.style.top = top + 'px';
                return true;
            }
            stock.addEventListener('toggle', event => {
                const menu = event.target;
                if (!menu.matches('[data-paper-menu]:popover-open')) return;
                if (positionMenu(menu)) menu.querySelector('[data-paper-delete]').focus({preventScroll: true});
            }, true);
            stock.addEventListener('focusout', event => {
                const menu = event.target.closest('[data-paper-menu]:popover-open');
                if (menu && event.relatedTarget && !menu.contains(event.relatedTarget)) menu.hidePopover();
            });
            stock.addEventListener('keydown', event => {
                const menu = event.target.closest('[data-paper-menu]:popover-open');
                if (!menu || event.key !== 'Escape') return;
                event.preventDefault();
                event.stopPropagation();
                menu.hidePopover();
                menu.previousElementSibling.focus({preventScroll: true});
            });
            function reposition() {
                const menu = openMenu();
                if (menu) positionMenu(menu);
            }
            window.addEventListener('resize', reposition);
            document.addEventListener('scroll', reposition, true);
        }

        function showPaper(paper) {
            details.querySelector('[data-delete-name]').textContent = paper.name;
            details.querySelector('[data-delete-cell]').textContent = paper.cell;
            details.querySelector('[data-delete-office]').textContent = paper.officePaper?.office ?? '—';
            details.querySelector('[data-delete-stock]').textContent = paper.sheets < 0 ? 'Без учёта' : paper.sheets + ' л.';
            details.hidden = false;
        }

        function sameSnapshot(a, b) {
            return a.name === b.name && a.cell === b.cell && a.sheets === b.sheets &&
                a.officePaper?.id === b.officePaper?.id && a.officePaper?.office === b.officePaper?.office &&
                (!protectedDelete || a.version === b.version);
        }

        async function load(id, signal) {
            const url = protectedDelete ? `${previewUrl}/${id}/delete-preview` :
                remove.dialog.dataset.paperUrl + '/' + id;
            const value = await read(url, signal, remove.dialog.dataset.actor);
            if (protectedDelete) {
                if (!value?.paper || typeof value.version !== 'string') throw new Error('Invalid delete snapshot');
                value.paper.version = value.version;
                return paperSnapshot(value.paper, id);
            }
            return paperSnapshot(value, id);
        }

        stock.addEventListener('click', event => {
            const link = event.target.closest('[data-paper-delete]');
            if (!link || !canOpen(event)) return;
            event.preventDefault();
            status.textContent = '';
            const menu = link.closest('[data-paper-menu]');
            const trigger = menu.previousElementSibling;
            menu.hidePopover?.();
            openDelete(Number(link.closest('tr').dataset.paperId), trigger.getClientRects().length ? trigger : link);
        });

        async function openDelete(id, opener) {
            if (remove.dialog.open || busy) return;
            input.value = id;
            snapshot = undefined;
            operation = pending[id];
            details.hidden = true;
            submit.disabled = true;
            retry.hidden = !operation || operation.legacy;
            retry.disabled = false;
            const signal = reading = remove.open(opener);
            if (operation?.legacy) {
                remove.message.textContent = 'Результат удаления неизвестен. Повторная отправка заблокирована. Сверьте каталог и журнал.';
                try {
                    const {data} = await request(remove.dialog.dataset.paperUrl, {cache: 'no-store', signal,
                        headers: {'X-APE-Expected-Account': remove.dialog.dataset.actor}});
                    if (!signal.aborted && Array.isArray(data) && data.every(paper => Number.isSafeInteger(paper?.id)) &&
                        !data.some(paper => paper.id === id) && forgetPending(id)) {
                        publish(id, null, 'Позиция отсутствует в каталоге.');
                        remove.dialog.close();
                    }
                } catch {
                    // Keep the operation blocked until a successful read confirms absence.
                }
                return;
            }
            if (operation) {
                remove.message.textContent = 'Результат удаления позиции ' + id +
                    ' неизвестен. Повтор исходной команды может завершить удаление, если сервер ещё не применил её.';
                return;
            }
            remove.message.textContent = 'Загружаем актуальный остаток…';
            try {
                const paper = await load(id, signal);
                if (signal.aborted || !remove.dialog.open) return;
                snapshot = paper;
                showPaper(paper);
                remove.message.textContent = '';
                submit.disabled = false;
            } catch (error) {
                if (signal.aborted || !remove.dialog.open) return;
                remove.message.textContent = explain(error, 'Не удалось загрузить позицию.') + ' Откройте окно ещё раз.';
                showActions(remove.actions, error);
            }
        }

        async function resolveDelete(id, initial = false) {
            if (!persistPending()) {
                if (initial) {
                    delete pending[id];
                    operation = undefined;
                    renderRecovery();
                }
                remove.message.textContent = 'Запрос не отправлен. Браузер не сохранил исходную команду удаления для восстановления после обновления страницы.';
                return;
            }
            busy = retry.disabled = true;
            retry.hidden = false;
            submit.disabled = true;
            remove.busy(true);
            showActions(remove.actions);
            remove.message.textContent = 'Запрашиваем результат удаления…';
            try {
                await removeRequest(`${previewUrl}/${id}`, operation);
                if (!forgetPending(id)) {
                    remove.message.textContent = 'Сервер подтвердил удаление, но браузер не смог очистить исходную команду. Восстановите доступ к хранилищу и запросите результат исходной команды.';
                    publish(id, null, 'Бумага удалена.');
                    return;
                }
                publish(id, null, 'Бумага удалена.');
                remove.dialog.close();
            } catch (error) {
                if (error instanceof RejectedRequest &&
                    ['NOT_FOUND', 'PAPER_VERSION_CONFLICT', 'PAPER_OFFICE_CONFLICT',
                        'IDEMPOTENCY_KEY_REUSED', 'INVALID_PAPER_REQUEST'].includes(error.code)) {
                    remove.message.textContent = error.message + (forgetPending(id)
                        ? ' Для новой операции откройте актуальную позицию.'
                        : ' Браузер не смог очистить исходную команду. Проверьте хранилище.');
                } else {
                    remove.message.textContent = [explain(error, ''), 'Исходная команда сохранена для ручной проверки.']
                        .filter(Boolean).join(' ');
                    showActions(remove.actions, error, () =>
                        preserveBeforeReload(storageKey, pending, remove.message));
                }
            } finally {
                busy = retry.disabled = false;
                retry.hidden = !operation;
                remove.busy(false);
            }
        }

        retry.addEventListener('click', () => {
            if (remove.dialog.open && operation && !operation.legacy && !busy) resolveDelete(Number(input.value));
        });
        renderRecovery();

        form.addEventListener('submit', async event => {
            event.preventDefault();
            if (!remove.dialog.open || !snapshot || operation || busy) return;
            const id = snapshot.id;
            let sending = false;
            busy = true;
            submit.disabled = true;
            remove.busy(true);
            showActions(remove.actions);
            remove.message.textContent = 'Проверяем актуальность данных…';
            try {
                const current = await load(id, reading);
                if (!sameSnapshot(snapshot, current)) {
                    snapshot = current;
                    showPaper(current);
                    remove.message.textContent = 'Данные изменились. Проверьте актуальную позицию и подтвердите удаление снова.';
                    return;
                }
                if (protectedDelete) {
                    operation = {key: uuidV4(), body: JSON.stringify({
                        expectedVersion: snapshot.version, expectedOfficeId: snapshot.officePaper?.id
                    })};
                    pending[id] = operation;
                    await resolveDelete(id, true);
                    return;
                }
                remove.message.textContent = 'Удаляем бумагу…';
                operation = {legacy: true};
                pending[id] = operation;
                if (!persistPending()) {
                    delete pending[id];
                    operation = undefined;
                    renderRecovery();
                    remove.message.textContent = 'Запрос не отправлен. Браузер не смог сохранить состояние операции.';
                    return;
                }
                sending = true;
                await post(form, new URLSearchParams(new FormData(form)), 204,
                    {actor: remove.dialog.dataset.actor, authority: 'paperDelete'});
                forgetPending(id);
                publish(id, null, 'Бумага удалена.');
                remove.dialog.close();
            } catch (error) {
                const refused = rejected(error);
                if (sending && refused) forgetPending(id);
                if (!sending || !refused) snapshot = undefined;
                const fallback = sending ? unknownOutcome : 'Не удалось проверить актуальность позиции. Откройте окно ещё раз.';
                remove.message.textContent = sending && !refused ?
                    [explain(error, ''), unknownOutcome].filter(Boolean).join(' ') : explain(error, fallback);
                showActions(remove.actions, error);
            } finally {
                busy = false;
                submit.disabled = !snapshot || Boolean(operation);
                remove.busy(false);
            }
        });
    }

    const journal = dialogControls('paperJournal');
    if (journal) {
        const link = document.querySelector('[data-paper-journal]');
        const body = journal.dialog.querySelector('tbody');
        const results = journal.dialog.querySelector('[data-journal-results]');
        const retry = journal.dialog.querySelector('[data-journal-retry]');
        const dateFormat = new Intl.DateTimeFormat('ru', {dateStyle: 'short', timeStyle: 'short'});
        let reading;

        async function load() {
            const signal = reading;
            const wasRetryFocused = document.activeElement === retry;
            if (wasRetryFocused) journal.dialog.querySelector('[data-operation-close]').focus();
            retry.hidden = true;
            results.hidden = true;
            body.replaceChildren();
            journal.message.textContent = 'Загружаем журнал…';
            showActions(journal.actions);
            try {
                const entries = await read(link.dataset.paperJournal, signal);
                if (!Array.isArray(entries)) throw new Error('Invalid journal');
                if (signal.aborted || !journal.dialog.open) return;
                for (const entry of [...entries].sort((a, b) => b.id - a.id)) {
                    const date = new Date(entry.dateCorrection ?? NaN);
                    const row = document.createElement('tr');
                    for (const value of [Number.isNaN(date.getTime()) ? '—' : dateFormat.format(date),
                        entry.officePaperLog?.office, entry.paperOld, entry.paperUpdate, entry.paperCorrection]) {
                        const cell = document.createElement('td');
                        cell.textContent = String(value ?? '—').replaceAll('<br>', '\n');
                        row.append(cell);
                    }
                    body.append(row);
                }
                results.hidden = !entries.length;
                journal.message.textContent = entries.length ? '' : 'В журнале пока нет операций.';
            } catch (error) {
                if (signal.aborted || !journal.dialog.open) return;
                journal.message.textContent = explain(error, 'Не удалось загрузить журнал.');
                showActions(journal.actions, error);
                retry.hidden = false;
            }
        }

        link.addEventListener('click', event => {
            if (!canOpen(event)) return;
            event.preventDefault();
            reading = journal.open(link);
            load();
        });
        retry.addEventListener('click', load);
    }
})();
