(() => {
    const defaultInterval = 5 * 60 * 1000;
    const timeFormat = new Intl.DateTimeFormat('ru', {hour: '2-digit', minute: '2-digit'});
    const requestError = 'Не удалось обновить каталог. Попробуйте ещё раз.';
    const pageHidden = Symbol('pagehide');
    const {request: read, showActions, RequestError} = window.apeRequest;

    function validCatalogue(data) {
        const ids = new Set();
        return Array.isArray(data) && data.every(paper => {
            if (!paper || !Number.isSafeInteger(paper.id) || paper.id <= 0 || ids.has(paper.id)) {
                return false;
            }
            ids.add(paper.id);
            const {dateOfChanges: date, officePaper: office} = paper;
            return typeof paper.name === 'string' && typeof paper.cell === 'string' &&
                [paper.density, paper.width, paper.height, paper.sheets].every(Number.isSafeInteger) &&
                (date === null || (typeof date === 'number' && Number.isFinite(date)) ||
                    (typeof date === 'string' && Number.isFinite(Date.parse(date)))) &&
                (office === null || (Number.isSafeInteger(office?.id) &&
                    (typeof office.office === 'string' || office.office === null)));
        });
    }

    window.startPapersCatalogueSync = function (panel, stock, applyCatalogue) {
        const button = panel.querySelector('[data-catalogue-refresh]');
        const updated = panel.querySelector('[data-catalogue-updated]');
        const progress = panel.querySelector('[data-catalogue-progress]').textContent;
        const message = panel.closest('.pv2-tablebox').querySelector('[data-catalogue-message]');
        const actions = panel.closest('.pv2-tablebox').querySelector('[data-catalogue-actions]');
        const configured = Number(panel.dataset.catalogueInterval);
        const interval = Number.isSafeInteger(configured) && configured > 0 ? configured : defaultInterval;
        let lastApplied = Date.now();
        let due = lastApplied + interval;
        let revision = 0;
        let timer;
        let request;
        let suspended = false;
        let failed = false;

        function schedule() {
            clearTimeout(timer);
            if (!failed && !suspended && !document.hidden && !request) {
                timer = setTimeout(refresh, Math.max(0, due - Date.now()));
            }
        }

        function wake() {
            if (!document.hidden && Date.now() - lastApplied >= interval) {
                due = Date.now();
            }
            schedule();
        }

        async function refresh() {
            if (request || suspended || document.hidden) {
                return;
            }
            clearTimeout(timer);
            failed = false;
            const controller = new AbortController();
            request = controller;
            const startedAtRevision = revision;
            const previousMessage = message.textContent;
            due = Date.now() + interval;
            button.setAttribute('aria-disabled', 'true');
            message.textContent = progress;
            try {
                const {data: catalogue} = await read(panel.dataset.catalogueUrl, {
                    method: 'GET', cache: 'no-store',
                    headers: {Accept: 'application/json'}, signal: controller.signal
                });
                if (revision !== startedAtRevision) {
                    // The unversioned catalogue may predate the editor's update. Read it again.
                    message.textContent = previousMessage;
                    due = Date.now();
                    return;
                }
                if (!validCatalogue(catalogue)) {
                    throw new Error(requestError);
                }
                applyCatalogue(catalogue);
                const now = new Date();
                lastApplied = now.getTime();
                due = lastApplied + interval;
                updated.dateTime = now.toISOString();
                updated.textContent = 'Обновлено в ' + timeFormat.format(now);
                updated.hidden = false;
                message.textContent = '';
                showActions(actions);
            } catch (error) {
                if (controller.signal.reason === pageHidden) {
                    message.textContent = previousMessage;
                } else {
                    failed = true;
                    message.textContent = error instanceof RequestError ?
                        error.message + ' Обновите каталог вручную.' : requestError;
                    showActions(actions, error);
                }
            } finally {
                request = undefined;
                button.removeAttribute('aria-disabled');
                schedule();
            }
        }

        stock.addEventListener('papers:updated', () => { revision += 1; });
        button.addEventListener('click', refresh);
        document.addEventListener('visibilitychange', wake);
        window.addEventListener('online', () => {
            due = Date.now();
            schedule();
        });
        window.addEventListener('pagehide', () => {
            suspended = true;
            clearTimeout(timer);
            if (request) {
                due = Date.now();
                request.abort(pageHidden);
            }
        });
        window.addEventListener('pageshow', () => {
            suspended = false;
            wake();
        });
        panel.hidden = false;
        schedule();
    };
})();
