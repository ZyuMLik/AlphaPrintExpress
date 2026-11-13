(() => {
    const stock = document.getElementById('stock');
    const status = document.getElementById('paperOperationStatus');
    const accept = {Accept: 'application/json, application/problem+json'};
    const unknownOutcome = 'Результат операции не подтверждён. Проверьте каталог и журнал перед новой попыткой.';
    const accessError = 'Проверьте права доступа. Если сеанс завершён, войдите снова и обновите страницу.';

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
            dialog, message,
            open(link) {
                opener = link;
                reading?.abort();
                reading = new AbortController();
                message.textContent = '';
                dialog.showModal();
                return reading.signal;
            },
            busy(value) {
                busy = value;
                for (const button of closeButtons) button.disabled = value;
            }
        };
    }

    async function checkResponse(response) {
        const type = response.headers.get('content-type') ?? '';
        if (response.type === 'opaqueredirect' || response.redirected ||
            response.status === 401 || response.status === 403) {
            throw new RejectedRequest(accessError);
        }
        if (response.ok) return;

        const problem = /^application\/problem\+json\b/i.test(type) ? await response.json() : null;
        if (response.status === 404) {
            throw new RejectedRequest('Позиция бумаги не найдена. Обновите каталог.', null, 'NOT_FOUND');
        }
        if (response.status < 500 || problem?.code === 'PAPER_WRITES_PAUSED') {
            throw new RejectedRequest(problem?.detail ?? 'Сервер отклонил запрос.', problem?.fields, problem?.code);
        }
        throw new Error('Unexpected response');
    }

    async function json(response) {
        if (!/^application\/json\b/i.test(response.headers.get('content-type') ?? '')) {
            throw new Error('Expected JSON');
        }
        return response.json();
    }

    async function read(url, signal) {
        const response = await fetch(url, {
            cache: 'no-store', credentials: 'same-origin', redirect: 'manual', headers: accept,
            signal: AbortSignal.any([signal, AbortSignal.timeout(12000)])
        });
        await checkResponse(response);
        return json(response);
    }

    async function post(form, values, expected) {
        const response = await fetch(form.action, {
            method: 'POST', body: values, credentials: 'same-origin', redirect: 'manual',
            headers: accept, signal: AbortSignal.timeout(15000)
        });
        await checkResponse(response);
        if (response.status !== expected) throw new Error('Unexpected write response');
        return response;
    }

    async function removeRequest(url, operation) {
        const csrf = document.querySelector('meta[name="pv2-csrf"]')?.content;
        const csrfHeader = document.querySelector('meta[name="pv2-csrf-header"]')?.content || 'X-CSRF-TOKEN';
        if (!csrf) throw new RejectedRequest(accessError, null, 'CSRF');
        const response = await fetch(url, {
            method: 'DELETE', credentials: 'same-origin', redirect: 'manual',
            headers: {...accept, 'Content-Type': 'application/json', [csrfHeader]: csrf,
                'Idempotency-Key': operation.key},
            body: JSON.stringify({expectedVersion: operation.version, expectedOfficeId: operation.officeId}),
            signal: AbortSignal.timeout(15000)
        });
        await checkResponse(response);
        if (response.status !== 204) throw new Error('Unexpected delete response');
        return response;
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
        let writing = false;
        let uncertain = false;

        function clearErrors() {
            errors.replaceChildren();
            errors.hidden = true;
            for (const field of form.querySelectorAll('[aria-invalid]')) field.removeAttribute('aria-invalid');
        }

        link.addEventListener('click', event => {
            if (!canOpen(event)) return;
            event.preventDefault();
            status.textContent = '';
            form.reset();
            sheets.disabled = false;
            submit.disabled = false;
            uncertain = false;
            clearErrors();
            create.open(link);
        });
        untracked.addEventListener('change', () => { sheets.disabled = untracked.checked; });
        form.addEventListener('submit', async event => {
            event.preventDefault();
            if (!create.dialog.open || writing || uncertain) return;
            writing = true;
            submit.disabled = true;
            create.busy(true);
            clearErrors();
            create.message.textContent = 'Добавляем бумагу…';
            try {
                const values = new URLSearchParams(new FormData(form));
                if (untracked.checked) values.set('sheets', '-1');
                const paper = paperSnapshot(await json(await post(form, values, 201)));
                publish(paper.id, paper, 'Бумага добавлена в филиале «' + paper.officePaper.office + '».');
                create.dialog.close();
            } catch (error) {
                uncertain = !(error instanceof RejectedRequest);
                create.message.textContent = uncertain ? unknownOutcome : error.message;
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
    }

    const remove = dialogControls('paperDelete');
    if (remove) {
        const form = remove.dialog.querySelector('form');
        const submit = form.querySelector('[type="submit"]');
        const details = remove.dialog.querySelector('[data-delete-details]');
        const input = form.elements.namedItem('paperID');
        const protectedDelete = remove.dialog.dataset.protectedDelete === 'true';
        const previewUrl = remove.dialog.dataset.paperUrl.replace(/\/api\/papers$/, '/api/papers-v2');
        let snapshot;
        let reading;
        let busy = false;
        let operation;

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
            const value = await read(url, signal);
            if (protectedDelete) {
                if (!value?.paper || typeof value.version !== 'string') throw new Error('Invalid delete snapshot');
                value.paper.version = value.version;
                return paperSnapshot(value.paper, id);
            }
            return paperSnapshot(value, id);
        }

        stock.addEventListener('click', async event => {
            const link = event.target.closest('[data-paper-delete]');
            if (!link || !canOpen(event)) return;
            event.preventDefault();
            status.textContent = '';
            const menu = link.closest('[data-paper-menu]');
            const trigger = menu.previousElementSibling;
            menu.hidePopover?.();
            const id = Number(link.closest('tr').dataset.paperId);
            input.value = id;
            snapshot = undefined;
            operation = undefined;
            details.hidden = true;
            submit.disabled = true;
            const signal = reading = remove.open(trigger.getClientRects().length ? trigger : link);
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
                remove.message.textContent = error instanceof RejectedRequest ? error.message :
                    'Не удалось загрузить позицию. Откройте окно ещё раз.';
            }
        });

        form.addEventListener('submit', async event => {
            event.preventDefault();
            if (!remove.dialog.open || !snapshot || busy) return;
            const id = snapshot.id;
            let sending = false;
            busy = true;
            submit.disabled = true;
            remove.busy(true);
            remove.message.textContent = 'Проверяем актуальность данных…';
            try {
                const current = await load(id, reading);
                if (!sameSnapshot(snapshot, current)) {
                    snapshot = current;
                    operation = undefined;
                    showPaper(current);
                    remove.message.textContent = 'Данные изменились. Проверьте актуальную позицию и подтвердите удаление снова.';
                    return;
                }
                remove.message.textContent = 'Удаляем бумагу…';
                input.value = id;
                sending = true;
                if (protectedDelete) {
                    operation ??= {key: uuidV4(), version: snapshot.version,
                        officeId: snapshot.officePaper?.id};
                    await removeRequest(`${previewUrl}/${id}`, operation);
                } else {
                    await post(form, new URLSearchParams(new FormData(form)), 204);
                }
                publish(id, null, 'Бумага удалена.');
                remove.dialog.close();
            } catch (error) {
                const rejected = error instanceof RejectedRequest;
                const conflict = protectedDelete && rejected &&
                    (error.code === 'PAPER_VERSION_CONFLICT' || error.code === 'PAPER_OFFICE_CONFLICT');
                if (conflict) {
                    operation = undefined;
                    try {
                        snapshot = await load(id, reading);
                        showPaper(snapshot);
                        remove.message.textContent = 'Данные изменились. Проверьте актуальную позицию и подтвердите удаление снова.';
                    } catch (refreshError) {
                        snapshot = undefined;
                        remove.message.textContent = refreshError instanceof RejectedRequest ? refreshError.message :
                            'Не удалось обновить позицию. Откройте окно ещё раз.';
                    }
                } else {
                    if (!(protectedDelete && sending && !rejected)) {
                        if (!sending || !rejected) snapshot = undefined;
                    }
                    remove.message.textContent = rejected ? error.message : sending ? unknownOutcome :
                    'Не удалось проверить актуальность позиции. Откройте окно ещё раз.';
                }
            } finally {
                busy = false;
                submit.disabled = !snapshot;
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
                journal.message.textContent = error instanceof RejectedRequest ? error.message : 'Не удалось загрузить журнал.';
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
