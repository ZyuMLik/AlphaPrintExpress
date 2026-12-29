(() => {
    const nav = document.querySelector('.pv2-nav');
    if (!nav) return;

    const page = document.querySelector('body.papers-v2');
    const dialog = page?.querySelector('#dialog');

    if (!page) return;

    const factCard = page.querySelector('.pv2-fact[data-shakti-module]');
    if (factCard) {
        const nextFact = factCard.querySelector('[data-fact-next]');
        const moduleScript = document.querySelector('#shaktiCardModule');
        const startup = setTimeout(showFactFallback, 10_000);
        moduleScript?.addEventListener('error', showFactFallback, {once: true});
        factCard.addEventListener('shakti:mounted', () => clearTimeout(startup), {once: true});
        factCard.addEventListener('shakti:startup-error', showFactFallback, {once: true});

        function showFactFallback() {
            clearTimeout(startup);
            if (nextFact.hidden && factCard.dataset.factKind === 'loading') {
                factCard.dataset.factId = factCard.querySelector('[data-fact-fallback]').dataset.factFallback;
                factCard.dataset.factKind = 'fallback';
                factCard.querySelector('[data-fact-status]').textContent = 'Не удалось загрузить факты.';
            }
        }
    }

    const about = page.querySelector('#about');
    about.addEventListener('click', () => {
        about.focus({preventScroll: true});
        dialog.showModal();
        dialog.querySelector('#aboutContent').scrollTop = 0;
    });

    dialog.querySelector('#close').addEventListener('click', () => dialog.close());
    dialog.addEventListener('click', event => {
        if (event.target === dialog) {
            dialog.close();
        }
    });

    const tableScroll = page.querySelector('#stockScroll');
    const scrollHint = page.querySelector('#scrollHint');
    const observer = new ResizeObserver(() => {
        const overflows = tableScroll.scrollWidth > tableScroll.clientWidth;
        scrollHint.hidden = !overflows;
        if (overflows) {
            tableScroll.setAttribute('tabindex', '0');
            tableScroll.setAttribute('aria-describedby', scrollHint.id);
        } else {
            tableScroll.removeAttribute('tabindex');
            tableScroll.removeAttribute('aria-describedby');
        }
    });
    observer.observe(tableScroll);
    observer.observe(tableScroll.querySelector('table'));

    const filters = page.querySelector('.pv2-filters');
    if (filters) {
        keepCatalogueVisible(filters);
    }

    const form = page.querySelector('[data-live-search]');
    if (form) {
        enableLiveStock(form, tableScroll, page.querySelector('.pv2-empty'), page.querySelectorAll('.pv2-tab'));
    }

    function keepCatalogueVisible(panel) {
        const root = document.documentElement;
        // Leave room for several stock rows, even when the controls wrap or the page is zoomed.
        const catalogueSpace = 120;
        const focusGap = 8;
        let stickyHeight = 0;

        function update() {
            const height = Math.ceil(panel.getBoundingClientRect().height);
            const viewportHeight = Math.min(root.clientHeight, window.visualViewport?.height ?? root.clientHeight);
            const sticky = height + catalogueSpace <= viewportHeight;
            panel.toggleAttribute('data-sticky', sticky);
            root.style.setProperty('--pv2-scroll-padding', sticky ? `${height + focusGap}px` : '0px');
            const grew = sticky && height > stickyHeight;
            stickyHeight = sticky ? height : 0;
            if (grew) reveal(document.activeElement, true);
        }

        function reveal(target, onlyCovered = false) {
            if (!panel.hasAttribute('data-sticky') || !target ||
                !(panel.compareDocumentPosition(target) & Node.DOCUMENT_POSITION_FOLLOWING) ||
                panel.contains(target) || target.closest('dialog')) return;
            if (onlyCovered && target === tableScroll) return;
            const panelBounds = panel.getBoundingClientRect();
            const bounds = target.getBoundingClientRect();
            const top = bounds.top;
            if (onlyCovered && (top >= panelBounds.bottom || bounds.bottom <= panelBounds.top ||
                bounds.left >= panelBounds.right || bounds.right <= panelBounds.left)) return;
            if (panelBounds.top <= 0.5 && top < panelBounds.bottom + focusGap) {
                window.scrollBy({top: top - panelBounds.bottom - focusGap, behavior: 'instant'});
            }
        }

        function revealAnchor() {
            let id;
            try {
                id = decodeURIComponent(location.hash.slice(1));
            } catch {
                return;
            }
            const target = document.getElementById(id);
            if (target?.matches('#stock tr')) reveal(target);
        }

        new ResizeObserver(update).observe(panel, {box: 'border-box'});
        window.addEventListener('resize', update);
        window.visualViewport?.addEventListener('resize', update);
        page.addEventListener('focusin', event => reveal(event.target));
        window.addEventListener('hashchange', revealAnchor);
        window.addEventListener('load', revealAnchor, {once: true});
        update();
    }

    function enableLiveStock(form, tableScroll, emptyMessage, officeTabs) {
        const nameField = form.elements.namedItem('name');
        const cellField = form.elements.namedItem('cell');
        const nameLabel = form.querySelector('#paperSearchLabel');
        const legacyDefault = form.dataset.legacySearchDefault === 'true';
        const searchFields = [nameField, cellField].map(field => {
            const clear = form.querySelector(`[data-clear-search="${field.name}"]`);
            // Keep the search semantics and use a single clear button across browsers.
            field.type = 'text';
            field.setAttribute('role', 'searchbox');
            clear.addEventListener('click', () => {
                field.value = '';
                field.focus();
                updateSearch(field === nameField);
            });
            return {field, clear};
        });
        const serverSort = Number(form.elements.namedItem('sort')?.value ?? 0);
        const stock = tableScroll.querySelector('#stock');
        const office = tableScroll.dataset?.officeId;
        const collator = new Intl.Collator('ru', {numeric: true, sensitivity: 'base'});
        const normalize = value => value.toLowerCase().replaceAll('ё', 'е');
        const readRow = row => {
            const text = cell => cell.querySelector?.('span')?.textContent ?? cell.textContent.trim();
            const name = text(row.cells[1]);
            const cell = text(row.cells[0]);
            return {row, name, cell, searchName: normalize(name.trim()), searchCell: normalize(cell.trim()),
                office: row.cells[5].textContent.trim(), density: Number(row.dataset.density),
                width: Number(row.dataset.width), height: Number(row.dataset.height),
                sheets: Number(row.dataset.sheets), changed: Number(row.dataset.changed || -Infinity)};
        };
        const rows = new Map(Array.from(stock.rows, row => [row.dataset.paperId, readRow(row)]));
        const comparators = {
            cell: (a, b) => collator.compare(a.searchCell, b.searchCell),
            name: (a, b) => collator.compare(a.searchName, b.searchName),
            office: (a, b) => collator.compare(a.office, b.office),
            density: (a, b) => a.density - b.density,
            format: (a, b) => a.width - b.width || a.height - b.height,
            sheets: (a, b) => a.sheets - b.sheets,
            changed: (a, b) => b.changed - a.changed
        };
        const compareText = (a, b) => a < b ? -1 : a > b ? 1 : 0;
        const serverComparators = [comparators.changed, (a, b) => compareText(a.name, b.name),
            (a, b) => compareText(a.cell, b.cell), comparators.sheets, comparators.density];
        let activeHeader;
        let direction = 1;
        let legacySearch = false;
        let tableRevision = 0;
        let latestCreation;

        function updateRows(reorderBase = false) {
            const separator = legacySearch ? /[ |-]/ : /[\s|-]+/;
            const tokens = normalize(nameField.value.trim()).split(separator).filter(Boolean)
                .map(token => !legacySearch && /^[0-9]+$/.test(token) ? Number(token) : token);
            const cellQuery = normalize(cellField.value.trim());
            const ordered = [...rows.values()];
            const visible = ordered.filter(item => {
                const matches = item.searchCell.includes(cellQuery) && tokens.every(token =>
                    typeof token === 'number' ? item.density === token : item.searchName.includes(token));
                item.row.hidden = !matches;
                return matches;
            });
            emptyMessage.hidden = visible.length > 0;

            if (activeHeader || reorderBase) {
                const key = activeHeader?.dataset.sort;
                const compare = key ? comparators[key] : serverComparators[serverSort];
                ordered.sort((a, b) => {
                    if (key === 'sheets' && (a.sheets < 0 || b.sheets < 0)) {
                        return Number(a.sheets < 0) - Number(b.sheets < 0);
                    }
                    return direction * compare(a, b);
                });
                const focusedRow = document.activeElement?.closest('tr');
                let next = null;
                for (const {row} of ordered.reverse()) {
                    if (row !== focusedRow && (row.parentNode !== stock || row.nextElementSibling !== next)) {
                        stock.insertBefore(row, next);
                    }
                    next = row;
                }
            }
        }

        function removePaper(id) {
            rows.get(id)?.row.remove();
            rows.delete(id);
        }

        function belongsToOffice(paper) {
            return !office || String(paper.officePaper?.id) === office;
        }

        function upsertPaper(paper) {
            const id = String(paper.id);
            let row = rows.get(id)?.row;
            if (!row) {
                row = page.querySelector('#paperStockRow').content.querySelector('tr').cloneNode(true);
                row.dataset.paperId = id;
                row.id = 'paper-row-' + id;
                const edit = row.querySelector('[data-edit-paper]');
                if (edit) {
                    edit.prepend(edit.nextElementSibling);
                }
            }
            const [cell, name, density, format, stockCell, officeCell] = row.cells;
            const remaining = stockCell.querySelector('span');
            const units = paper.name.toLowerCase().includes('пластик') ? ' мкн' : ' г/м²';
            const labels = [
                [cell.querySelector('span'), paper.cell], [name.querySelector('span'), paper.name],
                [density, paper.density + units], [format, paper.width + ' × ' + paper.height + ' мм'],
                [remaining, paper.sheets < 0 ? 'Без учёта' : paper.sheets + ' л.'],
                [officeCell, paper.officePaper?.office ?? '—']
            ];
            for (const [element, label] of labels) {
                if (element.textContent !== label) {
                    element.textContent = label;
                }
            }
            const deleteLink = row.querySelector('[data-paper-delete]');
            if (deleteLink) {
                const menu = deleteLink.closest('[data-paper-menu]');
                const trigger = menu.previousElementSibling;
                if (!menu.id) {
                    menu.id = 'paperRowActions-' + id;
                    trigger.setAttribute('popovertarget', menu.id);
                }
                const url = new URL(deleteLink.href);
                url.searchParams.set('paperID', id);
                if (deleteLink.href !== url.href) deleteLink.href = url.href;
                const actionLabel = 'Действия для позиции «' + paper.name + '»';
                if (trigger.getAttribute('aria-label') !== actionLabel) {
                    trigger.setAttribute('aria-label', actionLabel);
                    deleteLink.setAttribute('aria-label', 'Удалить позицию «' + paper.name + '»');
                }
            }
            remaining.classList.toggle('pv2-stock-untracked', paper.sheets < 0);
            remaining.classList.toggle('pv2-stock-low', paper.sheets >= 0 && paper.sheets < 20);
            const date = paper.dateOfChanges;
            const data = {density: paper.density, width: paper.width, height: paper.height, sheets: paper.sheets,
                changed: date == null ? '' : typeof date === 'number' ? date : Date.parse(date)};
            for (const [key, value] of Object.entries(data)) {
                if (row.dataset[key] !== String(value)) {
                    row.dataset[key] = value;
                }
            }
            rows.set(id, readRow(row));
        }

        function reconcileTable(update) {
            tableRevision += 1;
            const active = document.activeElement;
            const focusedInStock = active && stock.contains(active);
            const {scrollLeft, scrollTop} = tableScroll;
            const {scrollX, scrollY} = window;
            update();
            updateRows(true);
            if (focusedInStock && (!active.isConnected || active.closest('[hidden]'))) {
                nameField.focus({preventScroll: true});
            }
            tableScroll.scrollLeft = scrollLeft;
            tableScroll.scrollTop = scrollTop;
            if (window.scrollX !== scrollX || window.scrollY !== scrollY) {
                window.scrollTo(scrollX, scrollY);
            }
        }

        function applyCatalogue(catalogue) {
            reconcileTable(() => {
                const current = new Set();
                for (const paper of catalogue) {
                    if (belongsToOffice(paper)) {
                        current.add(String(paper.id));
                        upsertPaper(paper);
                    }
                }
                for (const id of rows.keys()) {
                    if (!current.has(id)) {
                        removePaper(id);
                    }
                }
            });
        }

        async function showCreated({detail}) {
            let {paper} = detail;
            const {message} = detail;
            latestCreation = detail;
            const status = page.querySelector('#paperOperationStatus');
            const id = String(paper.id);
            if (belongsToOffice(paper) && !stock.contains(rows.get(id)?.row)) {
                const revision = tableRevision;
                try {
                    const {data} = await window.apeRequest.request(tableScroll.dataset.paperUrl + '/' + id,
                        {cache: 'no-store', headers: {Accept: 'application/json'}});
                    if (revision === tableRevision && data?.id === paper.id &&
                        typeof data.name === 'string' && typeof data.cell === 'string' &&
                        [data.width, data.height, data.density, data.sheets].every(Number.isSafeInteger)) {
                        paper = data;
                        stock.dispatchEvent(new CustomEvent('papers:updated', {detail: {id, paper}}));
                    }
                } catch {
                    // Creation was confirmed. A failed read only affects the table feedback.
                }
            }
            if (latestCreation !== detail || status.textContent !== message) return;

            const localRow = rows.get(id)?.row;
            const otherOffice = !belongsToOffice(paper);
            if (!otherOffice && !stock.contains(localRow)) {
                status.textContent = message + ' Строка пока не найдена в таблице. Обновите каталог вручную.';
                return;
            }
            const link = document.createElement('a');
            link.textContent = 'Показать добавленную бумагу';
            if (otherOffice) {
                const tabs = Array.from(officeTabs);
                const tab = tabs.find(item => item.dataset.officeTarget === String(paper.officePaper?.id)) ??
                    tabs.find(item => item.dataset.officeTarget === 'all');
                const target = new URL(tab.href);
                for (const field of ['name', 'cell', 'searchMode']) target.searchParams.delete(field);
                target.hash = 'paper-row-' + id;
                link.href = target.href;
                status.append(' Позиция находится в другом филиале.');
            } else {
                link.href = '#paper-row-' + id;
                if (localRow.hidden) status.append(' Позиция скрыта текущим поиском.');
                link.addEventListener('click', event => {
                    const row = rows.get(id)?.row;
                    if (!stock.contains(row)) return;
                    event.preventDefault();
                    if (row.hidden) {
                        nameField.value = cellField.value = '';
                        updateSearch(true);
                    }
                    row.tabIndex = -1;
                    row.focus();
                    row.scrollIntoView({block: 'nearest'});
                });
            }
            status.append(' ', link);
        }

        function setQuery(url) {
            for (const {field} of searchFields) {
                if (field.value.trim()) {
                    url.searchParams.set(field.name, field.value);
                } else {
                    url.searchParams.delete(field.name);
                }
            }
        }

        function updateOfficeLinks() {
            for (const tab of officeTabs) {
                const url = new URL(tab.href);
                setQuery(url);
                if (legacySearch && url.searchParams.has('name')) {
                    url.searchParams.set('searchMode', 'legacy');
                } else {
                    url.searchParams.delete('searchMode');
                }
                tab.href = url.href;
            }
        }

        function updateSearchView() {
            nameLabel.textContent = legacySearch ? 'Поиск по названию' : 'Поиск по названию и плотности';
            nameField.placeholder = legacySearch ? 'Например, мелованная' : 'Например, мел 300';
            for (const {field, clear} of searchFields) {
                clear.hidden = field.value === '';
                if (field === nameField) {
                    clear.setAttribute('aria-label', legacySearch ? 'Очистить поиск по названию' :
                        'Очистить поиск по названию и плотности');
                }
            }
            updateRows();
            updateOfficeLinks();
        }

        function updateSearch(useV2Name) {
            if (useV2Name) {
                legacySearch = false;
            }
            updateSearchView();
            const url = new URL(window.location.href);
            setQuery(url);
            if (legacyDefault && legacySearch) {
                url.searchParams.set('name', nameField.value);
            } else if (legacyDefault) {
                url.searchParams.set('searchMode', 'v2');
            } else if (!legacySearch) {
                url.searchParams.delete('searchMode');
            }
            if (url.href !== window.location.href) {
                window.history.replaceState(window.history.state, '', url);
            }
        }

        function restoreQuery() {
            const params = new URL(window.location.href).searchParams;
            legacySearch = params.get('searchMode') === 'legacy' || (!params.has('searchMode') && legacyDefault);
            nameField.value = params.get('name') ?? '';
            cellField.value = params.get('cell') ?? '';
            updateSearchView();
        }

        for (const header of tableScroll.querySelectorAll('th[data-sort]')) {
            const button = document.createElement('button');
            button.type = 'button';
            button.className = 'pv2-sort-button';
            const indicator = document.createElement('span');
            indicator.className = 'pv2-sort-direction';
            indicator.setAttribute('aria-hidden', 'true');
            button.append(...header.childNodes, indicator);
            header.append(button);
            button.addEventListener('click', () => {
                direction = activeHeader === header ? -direction : 1;
                activeHeader?.removeAttribute('aria-sort');
                activeHeader = header;
                activeHeader.setAttribute('aria-sort', direction === 1 ? 'ascending' : 'descending');
                updateRows();
            });
        }

        nameField.addEventListener('input', () => updateSearch(true));
        cellField.addEventListener('input', () => updateSearch(false));
        form.addEventListener('submit', event => {
            event.preventDefault();
            updateSearch(document.activeElement !== cellField);
        });
        window.addEventListener('popstate', restoreQuery);
        window.addEventListener('pageshow', event => {
            if (event.persisted) {
                restoreQuery();
            }
        });
        stock.addEventListener('papers:updated', ({detail: {id, paper}}) => {
            reconcileTable(() => {
                if (paper && belongsToOffice(paper)) {
                    upsertPaper(paper);
                } else {
                    removePaper(String(id));
                }
            });
        });
        stock.addEventListener('papers:created', showCreated);
        restoreQuery();

        const submit = form.querySelector('.pv2-search-submit');
        submit.replaceWith(submit.firstElementChild);
        const sync = page.querySelector('[data-catalogue-url]');
        if (sync) {
            window.startPapersCatalogueSync(sync, stock, applyCatalogue);
        }
    }
})();
