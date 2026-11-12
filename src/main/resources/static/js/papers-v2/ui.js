(() => {
    const page = document.querySelector('body.papers-v2');
    const menuToggle = page.querySelector('#menuToggle');
    const sections = page.querySelector('#sectionLinks');
    const dropdowns = page.querySelectorAll('.pv2-nav-dropdown');
    const dialog = page.querySelector('#dialog');
    const about = page.querySelector('#about');

    menuToggle.hidden = false;
    menuToggle.addEventListener('click', () => {
        const expanded = menuToggle.getAttribute('aria-expanded') === 'true';
        menuToggle.setAttribute('aria-expanded', String(!expanded));
        if (expanded) {
            sections.querySelector('details[open]')?.removeAttribute('open');
        }
    });

    document.addEventListener('click', event => {
        for (const dropdown of dropdowns) {
            if (!dropdown.contains(event.target)) {
                dropdown.open = false;
            }
        }
    });

    page.addEventListener('keydown', event => {
        if (event.key !== 'Escape' || dialog.open) {
            return;
        }

        const dropdown = event.target.closest('.pv2-nav-dropdown[open]');
        if (dropdown) {
            dropdown.open = false;
            dropdown.querySelector('summary').focus();
        } else if (menuToggle.getClientRects().length &&
                   menuToggle.getAttribute('aria-expanded') === 'true') {
            menuToggle.click();
            menuToggle.focus();
        }
    });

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

    const form = page.querySelector('[data-live-search]');
    if (form) {
        enableLiveStock(form, tableScroll, page.querySelector('.pv2-empty'), page.querySelectorAll('.pv2-tab'));
    }

    function enableLiveStock(form, tableScroll, emptyMessage, officeTabs) {
        const nameField = form.elements.namedItem('name');
        const cellField = form.elements.namedItem('cell');
        const searchFields = [nameField, cellField].map(field => {
            const clear = form.querySelector(`[data-clear-search="${field.name}"]`);
            // Keep the search semantics and use a single clear button across browsers.
            field.type = 'text';
            field.setAttribute('role', 'searchbox');
            clear.addEventListener('click', () => {
                field.value = '';
                field.focus();
                updateSearch();
            });
            return {field, clear};
        });
        const serverSort = Number(form.elements.namedItem('sort')?.value ?? 0);
        const stock = tableScroll.querySelector('#stock');
        const collator = new Intl.Collator('ru', {numeric: true, sensitivity: 'base'});
        const normalize = value => value.toLowerCase().replaceAll('ё', 'е');
        const readRow = row => ({
            row,
            name: normalize(row.cells[1].textContent.trim()),
            cell: normalize(row.cells[0].textContent.trim()),
            office: row.cells[5].textContent.trim(),
            density: Number(row.dataset.density),
            width: Number(row.dataset.width),
            height: Number(row.dataset.height),
            sheets: Number(row.dataset.sheets),
            changed: Number(row.dataset.changed || -Infinity)
        });
        const rows = Array.from(stock.rows, readRow);
        const comparators = {
            cell: (a, b) => collator.compare(a.cell, b.cell),
            name: (a, b) => collator.compare(a.name, b.name),
            office: (a, b) => collator.compare(a.office, b.office),
            density: (a, b) => a.density - b.density,
            format: (a, b) => a.width - b.width || a.height - b.height,
            sheets: (a, b) => a.sheets - b.sheets,
            changed: (a, b) => b.changed - a.changed
        };
        let activeHeader;
        let direction = 1;

        function updateRows() {
            const tokens = normalize(nameField.value).split(/[\s|-]+/).filter(Boolean)
                .map(token => /^[0-9]+$/.test(token) ? Number(token) : token);
            const cellQuery = normalize(cellField.value.trim());
            const visible = rows.filter(item => {
                const matches = item.cell.includes(cellQuery) && tokens.every(token =>
                    typeof token === 'number' ? item.density === token : item.name.includes(token));
                item.row.hidden = !matches;
                return matches;
            });
            emptyMessage.hidden = visible.length > 0;

            if (activeHeader) {
                const key = activeHeader.dataset.sort;
                visible.sort((a, b) => {
                    if (key === 'sheets' && (a.sheets < 0 || b.sheets < 0)) {
                        return Number(a.sheets < 0) - Number(b.sheets < 0);
                    }
                    return direction * comparators[key](a, b);
                });
                stock.append(...visible.map(item => item.row));
            }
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
                tab.href = url.href;
            }
        }

        function updateSearchView() {
            for (const {field, clear} of searchFields) {
                clear.hidden = field.value === '';
            }
            updateRows();
            updateOfficeLinks();
        }

        function updateSearch() {
            updateSearchView();
            const url = new URL(window.location.href);
            setQuery(url);
            if (url.href !== window.location.href) {
                window.history.replaceState(window.history.state, '', url);
            }
        }

        function restoreQuery() {
            const params = new URL(window.location.href).searchParams;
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

        form.addEventListener('input', updateSearch);
        form.addEventListener('submit', event => {
            event.preventDefault();
            updateSearch();
        });
        window.addEventListener('popstate', restoreQuery);
        window.addEventListener('pageshow', event => {
            if (event.persisted) {
                restoreQuery();
            }
        });
        stock.addEventListener('papers:updated', event => {
            const row = event.detail;
            const index = rows.findIndex(item => item.row === row);
            if (row.parentNode === stock) {
                if (index < 0) {
                    rows.push(readRow(row));
                } else {
                    rows[index] = readRow(row);
                }
                if (!activeHeader) {
                    const key = ['changed', 'name', 'cell', 'sheets', 'density'][serverSort];
                    rows.sort(comparators[key]);
                    stock.append(...rows.map(item => item.row));
                }
            } else if (index >= 0) {
                rows.splice(index, 1);
            }
            updateRows();
        });
        restoreQuery();

        const submit = form.querySelector('.pv2-search-submit');
        submit.replaceWith(submit.firstElementChild);
    }
})();
