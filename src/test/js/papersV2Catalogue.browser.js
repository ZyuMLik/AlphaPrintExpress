async () => {
    const stock = document.querySelector('#stock');
    const refresh = document.querySelector('[data-catalogue-refresh]');
    const updated = document.querySelector('[data-catalogue-updated]');
    const message = document.querySelector('[data-catalogue-message]');
    const dialog = document.querySelector('#paperEditor');
    const name = document.querySelector('#paperSearch');
    const cell = document.querySelector('#cellSearch');
    const initialQuery = location.search;
    const row = id => stock.querySelector('[data-paper-id="' + id + '"]');
    const visible = () => [...stock.rows].filter(item => !item.hidden).map(item => item.dataset.paperId).join();
    const json = data => new Response(JSON.stringify(data), {headers: {'Content-Type': 'application/json'}});
    const realFetch = window.fetch.bind(window);
    const read = async path => (await realFetch(path, {cache: 'no-store'})).json();
    const original = await read('/api/papers');
    const requests = [];
    let nextCatalogue;
    const checks = [];
    const check = (condition, error) => {
        if (!condition) {
            throw new Error(error);
        }
    };
    async function until(predicate, error) {
        for (let i = 0; i < 300; i++) {
            if (predicate()) {
                return;
            }
            await new Promise(resolve => setTimeout(resolve, 20));
        }
        throw new Error(error);
    }
    function input(field, value) {
        field.value = value;
        field.dispatchEvent(new Event('input', {bubbles: true}));
    }
    async function manual() {
        refresh.click();
        await until(() => !refresh.hasAttribute('aria-disabled'), 'Refresh did not finish');
    }

    window.fetch = (path, options) => {
        const url = new URL(path, location.href).pathname;
        requests.push({url, ...options});
        if (url === '/api/papers' && nextCatalogue) {
            return nextCatalogue();
        }
        return realFetch(path, options);
    };

    try {
        await manual();
        check(!updated.hidden && updated.textContent.startsWith('Обновлено в '), 'Real GET did not apply');
        const keep = row(21);
        const initialPaper = original.find(paper => paper.id === 21);
        const branch = initialPaper.officePaper;
        const changed = {...initialPaper, name: 'Пластик <img src=x>', cell: 'Я-01 <i>',
            density: 420, width: 701, height: 902, sheets: 0, dateOfChanges: '2030-01-01T00:00:00Z'};
        const moved = {...original.find(paper => paper.id === 22), officePaper: branch, cell: 'Б-10',
            sheets: 12, dateOfChanges: '2029-01-01T00:00:00Z'};
        const added = {...initialPaper, id: 999, name: 'Мелованный тест', cell: 'Б-13', sheets: 35,
            dateOfChanges: '2028-01-01T00:00:00Z'};
        const otherOffice = original.find(paper => paper.id === 22).officePaper;
        const movedAway = {...original.find(paper => paper.id === 23), officePaper: otherOffice};
        nextCatalogue = () => Promise.resolve(json([added, movedAway, moved, changed]));
        name.focus();
        await manual();
        check(location.search === initialQuery && document.activeElement === name &&
            name.value === 'мел 300' && cell.value === 'Б' && row(21) === keep && keep.hidden,
            'Refresh reset the query, focus or row identity');
        check([...stock.rows].map(item => item.dataset.paperId).join() === '21,22,999' &&
            visible() === '22,999' && !row(23) && !row(24) && row(999).querySelector('[data-edit-paper]'),
            'Refresh did not insert, remove, transfer, or sort by date');
        input(name, 'пластик 420');
        input(cell, 'я-01');
        check(visible() === '21' && keep.textContent.includes('Пластик <img src=x>') &&
            keep.textContent.includes('Я-01 <i>') && !keep.querySelector('img, i') &&
            keep.cells[2].textContent === '420 мкн' && keep.cells[3].textContent === '701 × 902 мм' &&
            keep.querySelector('.pv2-stock-low').textContent === '0 л.',
            'Changed paper was not safely rendered or reindexed');
        input(name, '');
        input(cell, '');
        const sort = document.querySelector('[data-sort=sheets]');
        sort.querySelector('button').click();
        sort.querySelector('button').click();
        await manual();
        check(visible() === '999,22,21' && sort.getAttribute('aria-sort') === 'descending',
            'Refresh reset the selected sort');
        checks.push('GET каталога, остатки, вставка, удаление, переносы, дата, активные фильтры и безопасный текст');

        nextCatalogue = undefined;
        await manual();
        row(21).querySelector('[data-edit-paper]').click();
        const delta = dialog.querySelector('#paperDelta');
        await until(() => document.activeElement === delta, 'Editor did not open');
        const snapshot = await read('/api/papers-v2/21');
        const originalStock = snapshot.paper.sheets;
        const stockValue = dialog.querySelector('[data-paper-value="sheets"]').textContent;
        input(delta, '+1');
        nextCatalogue = () => Promise.resolve(json(original.map(paper => paper.id === 21
            ? {...paper, sheets: originalStock + 25} : paper)));
        await manual();
        check(dialog.open && document.activeElement === delta && delta.value === '+1' &&
            dialog.querySelector('[data-paper-value="sheets"]').textContent === stockValue &&
            Number(row(21).dataset.sheets) === originalStock + 25,
            'Refresh changed the active editor snapshot or draft');
        check(requests.every(request => request.method === 'GET'), 'Catalogue refresh made a write');
        checks.push('Синхронизация при открытом редакторе сохраняет снимок, фокус и черновик');

        let staleReply;
        let freshReply;
        nextCatalogue = () => new Promise(resolve => {
            if (!staleReply) {
                staleReply = resolve;
            } else {
                freshReply = resolve;
            }
        });
        refresh.click();
        refresh.click();
        dialog.querySelector('[type=submit]').click();
        await until(() => !dialog.open && Number(row(21).dataset.sheets) === originalStock + 1,
            'Real editor PUT did not update the catalogue');
        const puts = requests.filter(request => request.method === 'PUT');
        check(puts.length === 1 && JSON.parse(puts[0].body).expectedVersion === snapshot.version,
            'The open editor version changed or the write was retried');
        staleReply(json(original));
        await until(() => freshReply, 'The stale GET was not followed by a fresh GET');
        check(Number(row(21).dataset.sheets) === originalStock + 1,
            'An older catalogue response overwrote the PUT result');
        const fresh = await read('/api/papers');
        freshReply(json(fresh));
        await until(() => !refresh.hasAttribute('aria-disabled'), 'Fresh GET did not finish');
        check(Number(row(21).dataset.sheets) === originalStock + 1, 'The confirmed stock was not retained');
        checks.push('Гонка с реальным PUT: старый GET отброшен, повторён только GET');

        const success = updated.dateTime;
        nextCatalogue = () => Promise.resolve(new Response('<html>Вход</html>', {headers: {'Content-Type': 'text/html'}}));
        await manual();
        check(updated.dateTime === success && /войдите снова/.test(message.textContent) &&
            Number(row(21).dataset.sheets) === originalStock + 1, 'Login response damaged the table or success time');
        check(requests.filter(request => request.url === '/api/papers').every(request =>
            request.method === 'GET' && request.cache === 'no-store' && request.credentials === 'same-origin'),
            'Catalogue request policy is incorrect');
        checks.push('HTML страницы входа сохраняет таблицу и время последнего успеха');
        return checks;
    } finally {
        window.fetch = realFetch;
    }
}
