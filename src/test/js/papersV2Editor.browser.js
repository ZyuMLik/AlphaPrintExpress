/* Run with src/test/browser/run_papers_v2_editor.py against the disposable editor lab. */
async ({phase}) => {
    const dialog = document.querySelector('#paperEditor');
    const $ = selector => document.querySelector(selector);
    const row = id => $('#stock tr[data-paper-id="' + id + '"]');
    const button = id => row(id).querySelector('[data-edit-paper]');
    const delta = $('#paperDelta');
    const stockValue = $('[data-paper-value="sheets"]');
    const close = dialog.querySelector('.pv2-editor-close');
    const closeWarning = $('[data-editor-close-warning]');
    const deltaError = $('#paperDeltaError');
    const shaktiLine = () => $('.pv2-editor-shakti p').textContent;
    const message = $('#paperEditorMessage');
    const save = dialog.querySelector('[type="submit"]');
    const retry = $('[data-editor-retry]');
    const refresh = $('[data-editor-refresh]');
    const form = dialog.querySelector('form');
    const field = name => form.elements.namedItem(name);
    const enter = (input, value) => {
        input.value = value;
        input.dispatchEvent(new Event('input', {bubbles: true}));
    };
    const check = (condition, description) => {
        if (!condition) throw new Error(description);
    };
    async function waitFor(test, description) {
        for (let attempt = 0; attempt < 150; attempt++) {
            if (test()) return;
            await new Promise(resolve => setTimeout(resolve, 20));
        }
        throw new Error(description);
    }
    const open = async id => {
        button(id).click();
        await waitFor(() => dialog.open && dialog.querySelector('.pv2-editor-loading').hidden,
            'Editor snapshot did not load');
    };
    const dismiss = async () => {
        close.click();
        if (!closeWarning.hidden) {
            $('[data-editor-close-draft]').click();
        }
        await waitFor(() => !dialog.open, 'Editor did not close');
        await new Promise(resolve => setTimeout(resolve, 30));
    };
    const realFetch = window.fetch.bind(window);
    const realRandom = Math.random;
    const csrf = $('meta[name="pv2-csrf"]').content;
    const csrfHeader = $('meta[name="pv2-csrf-header"]').content;
    const updateUrl = '/api/papers-v2/21';
    const initialUrl = location.href;
    const read = async () => (await realFetch(updateUrl)).json();
    const captured = [];
    const results = [];
    let put;
    window.fetch = async (url, options) => {
        if (options?.method === 'PUT') {
            captured.push({key: options.headers['Idempotency-Key'], body: options.body,
                hasCsrf: options.headers[csrfHeader] === csrf});
            if (put) return put(url, options);
        }
        return realFetch(url, options);
    };

    try {
        if (phase === 'move-pending') {
            await open(12);
            dialog.querySelector('details').open = true;
            enter(field('officeId'), '2');
            put = () => Promise.reject(new TypeError('Simulated disconnect before the command reached the server'));
            save.click();
            await waitFor(() => !retry.hidden && !retry.disabled, 'A move with unknown outcome was not kept');
            return ['Операция переноса сохранена при обрыве связи до записи'];
        }
        if (phase === 'move-resume') {
            check(!row(12), 'Position appeared before the deferred move');
            $('#paperEditorRecovery button').click();
            await waitFor(() => !retry.hidden && !retry.disabled, 'Deferred move could not be reopened in the destination branch');
            retry.click();
            await waitFor(() => !dialog.open, 'Deferred move could not be completed');
            check(row(12)?.cells[5].textContent === 'Маркса' && !row(12).hidden,
                'Newly arrived position did not appear in the current branch');
            return ['Повтор переноса после смены филиала добавляет строку в текущую таблицу'];
        }
        if (phase === 'untracked') {
            Math.random = () => 0.999;
            await open(11);
            check(delta.disabled && stockValue.textContent === 'Без учёта', 'Untracked quantity is editable');
            check(shaktiLine() === 'Эту стопку лучше не тревожить.', 'Untracked remarks were not available');
            await dismiss();
            Math.random = () => 0;
            await open(11);
            check(shaktiLine() === 'Что вводишь?', 'General remarks were not available for untracked stock');
            dialog.querySelector('details').open = true;
            enter(field('officeId'), '2');
            save.click();
            await waitFor(() => !dialog.open, 'Untracked metadata did not save');
            const paper = (await (await realFetch('/api/papers-v2/11')).json()).paper;
            check(paper.sheets === -1 && paper.officePaper.id === 2 && !row(11),
                'Metadata edit changed untracked stock or left a row in the wrong branch');
            check(document.activeElement.id === 'paperSearch', 'Focus did not return to the fallback');
            return ['Без учёта: общие и тематические реплики, запись метаданных и перенос между филиалами'];
        }
        if (phase === 'expire') {
            await open(21);
            enter(delta, '2');
            await realFetch('/logout', {method: 'POST', headers: {[csrfHeader]: csrf}});
            const expiredRead = await realFetch(updateUrl, {
                headers: {Accept: 'application/json, application/problem+json'}, redirect: 'manual'
            });
            check(expiredRead.status === 401, 'Expired session still permits reading editor data');
            let status;
            put = async (url, options) => {
                const response = await realFetch(url, options);
                status = response.status;
                return response;
            };
            save.click();
            await waitFor(() => !$('[data-editor-login]').hidden || /Войдите снова/.test(message.textContent),
                'Expired session did not offer login: status=' + status + ', authHidden=' + $('[data-editor-login]').hidden +
                ', message=' + message.textContent);
            check(status === 403 && delta.value === '2' && captured.length === 1,
                'Expired session or CSRF did not preserve the draft on 403');
            return ['Реальное завершение сессии: GET 401, PUT с прежним CSRF 403'];
        }
        if (phase === 'redirect') {
            await open(21);
            enter(delta, '1');
            put = () => ({type: 'opaqueredirect', headers: new Headers()});
            save.click();
            await waitFor(() => !$('[data-editor-login]').hidden, 'Login redirect did not offer recovery');
            check(delta.value === '1' && captured.length === 1, 'Redirect lost the draft or retried automatically');
            sessionStorage.clear();
            return ['Имитация перенаправления на вход без потери черновика'];
        }
        if (phase === 'resume') {
            check(!dialog.open, 'A reload must not open or submit the editor');
            $('.pv2-editor-recovery button').click();
            await waitFor(() => !retry.hidden && !retry.disabled, 'Persisted operation unavailable after login');
            check(delta.value === '2' && captured.length === 0, 'Draft lost or command submitted automatically');
            const before = (await read()).paper.sheets;
            const draftKey = 'ape.papers-v2.drafts:' + dialog.dataset.api + ':' + dialog.dataset.actor;
            const pending = JSON.parse(sessionStorage.getItem(draftKey))['21'].pending;
            retry.click();
            await waitFor(() => !dialog.open, 'Repeat after login did not succeed');
            check(captured.length === 1 && captured[0].key === pending.key &&
                captured[0].body === pending.body && captured[0].hasCsrf, 'Repeat did not preserve command or update CSRF');
            check((await read()).paper.sheets === before + 2, 'Repeat after login applied wrong delta');
            return ['Восстановление черновика и точный повтор после повторного входа'];
        }

        Math.random = () => 0.999;
        await open(21);
        const firstRemark = shaktiLine();
        check(firstRemark === 'Главное — без лишних списаний.', 'Tracked stock did not use the general remarks');
        check(document.activeElement === delta && delta.value === '', 'Quantity field is not blank and focused');
        check(save.disabled && dialog.querySelector('.pv2-editor-footer').children.length === 1 &&
            !dialog.textContent.includes('После изменения'), 'The compact editor shows extra controls');
        enter(delta, '+4');
        check(!save.disabled && stockValue.textContent === '19 л.', 'Valid increase is blocked or changes the displayed stock');
        enter(delta, '-19');
        check(!save.disabled, 'Withdrawing the full stock is blocked');
        enter(delta, '-20');
        check(save.disabled && delta.getAttribute('aria-invalid') === 'true' &&
            /Недостаточно листов/.test(deltaError.textContent), 'Invalid withdrawal is enabled');
        enter(delta, '2147483647');
        check(save.disabled, 'An overflowing result is enabled');
        enter(delta, '1.5');
        check(save.disabled, 'A fractional delta is enabled');
        check(shaktiLine() === firstRemark, 'The remark changed while entering a quantity');
        dialog.querySelector('details').open = true;
        const draftName = 'Мелованная бумага (черновик)';
        enter(field('name'), draftName);
        close.click();
        check(dialog.open && !closeWarning.hidden && document.activeElement === $('[data-editor-continue]'),
            'Closing an edited form did not show the draft warning');
        $('[data-editor-continue]').click();
        check(dialog.open && closeWarning.hidden && delta.value === '1.5', 'Continuing changed the draft');
        await dismiss();
        check(document.activeElement === button(21), 'Focus did not return to the row');
        await open(21);
        check(shaktiLine() === 'Печатник, будь точен!', 'Reopening did not avoid repeating the previous remark');
        Math.random = realRandom;
        check(delta.value === '1.5' && field('name').value === draftName && dialog.querySelector('details').open,
            'Reopening did not restore the draft');
        enter(delta, '');
        enter(field('name'), 'Мелованная бумага');
        check(save.disabled, 'Clearing the draft enabled save');
        await dismiss();
        results.push('Пустое поле, фокус, проверка дельты и восстановление черновика после закрытия');
        results.push('Обычная реплика стабильна при вводе и меняется при следующем открытии');

        $('[data-sort="sheets"] button').click();
        await open(21);
        const before = await read();
        enter(delta, '+3');
        put = async (url, options) => {
            const response = await realFetch(url, options);
            check(response.status === 200, 'Real first request did not commit');
            await response.json();
            throw new TypeError('Simulated response loss after the server committed');
        };
        save.click();
        check(save.disabled && close.disabled && save.textContent === 'Сохранение…', 'Busy controls do not prevent another action');
        save.click();
        await waitFor(() => !retry.hidden && !retry.disabled, 'Unknown outcome did not offer retry');
        check(captured.length === 1 && delta.value === '+3' && /неизвестен/.test(message.textContent),
            'Unknown outcome was not protected from duplicate submission');
        const original = captured[0];
        const command = JSON.parse(original.body);
        check(original.hasCsrf && /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(original.key) &&
            command.expectedVersion === before.version && command.delta === 3 && command.expectedOfficeId === 2 &&
            !('metadata' in command), 'Stock command has an invalid contract');
        put = undefined;
        retry.click();
        await waitFor(() => !dialog.open, 'Real same-key repeat did not finish');
        check(captured.length === 2 && captured[1].key === original.key && captured[1].body === original.body,
            'Repeat changed the key or serialized command');
        check((await read()).paper.sheets === 22 && row(21).dataset.sheets === '22' &&
            !row(21).querySelector('.pv2-stock-low'), 'Repeat changed inventory twice or failed to refresh the row');
        check(location.href === initialUrl && $('[data-sort="sheets"]').getAttribute('aria-sort') === 'ascending' &&
            $('.pv2-tab[aria-current="page"]').textContent.includes('Маркса') && row(23).hidden,
            'Stock update reset sorting, filters, or branch');
        results.push('Реальная запись, потеря ответа, точный повтор, обновление строки и сохранение фильтров');

        await open(21);
        const remarkBeforeRefresh = shaktiLine();
        dialog.querySelector('details').open = true;
        enter(field('name'), 'Мелованная бумага <проверка>');
        const other = await read();
        const competing = await realFetch(updateUrl, {method: 'PUT',
            headers: {'Content-Type': 'application/json', [csrfHeader]: csrf, 'Idempotency-Key': crypto.randomUUID()},
            body: JSON.stringify({expectedVersion: other.version, delta: 0,
                metadata: {name: other.paper.name, cell: 'Б-09', density: 300, width: 660, height: 960, officeId: 2}})});
        check(competing.status === 200, 'Competing metadata write failed');
        save.click();
        await waitFor(() => !refresh.hidden && !refresh.disabled, 'Real version conflict did not offer refresh');
        check(field('name').value === 'Мелованная бумага <проверка>' && save.disabled,
            'Version conflict lost the draft or allowed a blind save');
        refresh.click();
        await waitFor(() => !save.disabled, 'Refresh did not restore the editable draft');
        check(field('cell').value === 'Б-09' && field('name').value === 'Мелованная бумага <проверка>',
            'Refresh overwrote a draft or reused stale untouched fields');
        check(shaktiLine() === remarkBeforeRefresh, 'Refreshing the snapshot changed the remark');
        save.click();
        await waitFor(() => !dialog.open, 'Refreshed metadata did not save');
        const updated = (await read()).paper;
        check(updated.cell === 'Б-09' && updated.name.includes('<проверка>') &&
            button(21).textContent.includes('<проверка>') && !button(21).querySelector('проверка'),
            'Updated metadata did not preserve concurrent changes or was interpreted as markup');
        results.push('Реальный конфликт версии и сохранение черновика поверх актуальных полей');

        const draftKey = 'ape.papers-v2.drafts:' + dialog.dataset.api + ':' + dialog.dataset.actor;
        const stored = () => JSON.parse(sessionStorage.getItem(draftKey))?.['21'];
        const reply = (status, code, detail, properties = {}) => () =>
            new Response(JSON.stringify({type: 'about:blank', status, code, detail, instance: updateUrl, ...properties}), {
                status, headers: {'Content-Type': 'application/problem+json'}
            });
        const finalized = {receiptFinalized: true};
        const currentVersion = (await read()).version;
        const officeConflict = {field: 'expectedOfficeId', currentVersion, paperUrl: updateUrl};
        const officeDetail = 'Филиал бумаги изменился. Проверьте актуальную позицию.';
        const checkRetained = command => {
            const pending = stored()?.pending;
            check(pending?.key === command.key && pending.body === command.body && !pending.outcome,
                'A refusal changed or released the persisted command');
            check(save.disabled && delta.value === '1', 'A refusal allowed a new command or lost the delta');
        };

        for (const [status, code, detail, properties] of [
            [409, 'PAPER_OFFICE_CONFLICT', officeDetail, officeConflict],
            [422, 'NEGATIVE_STOCK', 'Недостаточно листов для списания', {field: 'delta'}]
        ]) {
            await open(21);
            enter(delta, '1');
            const oldCount = captured.length;
            put = reply(status, code, detail, {...properties, ...finalized});
            save.click();
            await waitFor(() => message.textContent.includes(detail) && !refresh.hidden && !refresh.disabled,
                code + ' receipt did not offer a refresh');
            check(delta.value === '1' && captured.length === oldCount + 1 && retry.hidden &&
                !stored()?.pending && stored()?.rejection.key === captured.at(-1).key &&
                stored().rejection.code === code, 'Finalized rejection did not release only its original command');
            refresh.click();
            await waitFor(() => !save.disabled, 'Refresh did not restore the rejected draft for editing');
            enter(delta, '');
            await dismiss();
        }
        results.push('Подтверждённые 409 и 422 освобождают исходную команду и сохраняют черновик');

        await open(21);
        enter(delta, '1');
        const oldCount = captured.length;
        put = reply(409, 'PAPER_LOCK_CONFLICT', 'Сохранение заблокировано. Проверьте актуальные данные');
        save.click();
        await waitFor(() => /заблокирована/.test(message.textContent) && !retry.hidden && !retry.disabled,
            'Lock conflict did not offer an explicit retry');
        const pendingCommand = captured.at(-1);
        check(captured.length === oldCount + 1, 'Lock conflict retried automatically');
        checkRetained(pendingCommand);
        await dismiss();
        $('[data-recover-paper="21"]').click();
        await waitFor(() => !retry.hidden && !retry.disabled, 'Pending command missing on reopen');
        check(captured.length === oldCount + 1, 'Reopening the editor retried the command');

        let expectedCount = oldCount + 1;
        for (const [label, response, expectedMessage] of [
            ['key reused', reply(409, 'IDEMPOTENCY_KEY_REUSED', 'Ключ уже использован для другой операции.',
                {field: 'Idempotency-Key'}), /другую команду с этим ключом/],
            ['ordinary HTTP 404', () => new Response(null, {status: 404}), /неизвестен/],
            ['NOT_FOUND without receipt', reply(404, 'NOT_FOUND', 'Позиция бумаги не найдена'), /неизвестен/],
            ['office conflict without receipt', reply(409, 'PAPER_OFFICE_CONFLICT', officeDetail, officeConflict), /неизвестен/],
            ['incomplete office receipt', reply(409, 'PAPER_OFFICE_CONFLICT', officeDetail,
                {...officeConflict, ...finalized, currentVersion: undefined}), /неизвестен/],
            ['negative stock without receipt', reply(422, 'NEGATIVE_STOCK', 'Недостаточно листов для списания',
                {field: 'delta'}), /неизвестен/]
        ]) {
            put = response;
            retry.click();
            await waitFor(() => expectedMessage.test(message.textContent) && !retry.hidden && !retry.disabled,
                'Unexpected handling of ' + label);
            check(captured.length === ++expectedCount && captured.at(-1).key === pendingCommand.key &&
                captured.at(-1).body === pendingCommand.body && captured.at(-1).hasCsrf,
                label + ' changed the replay payload or dispatched an extra request');
            checkRetained(pendingCommand);
            save.click();
            check(captured.length === expectedCount, label + ' allowed another submission');
        }
        const missingDetail = 'Позиция бумаги не найдена';
        put = reply(404, 'NOT_FOUND', missingDetail, finalized);
        retry.click();
        await waitFor(() => message.textContent.includes(missingDetail) && retry.hidden && !refresh.disabled,
            'Finalized NOT_FOUND did not resolve the command');
        check(captured.length === expectedCount + 1 && captured.at(-1).key === pendingCommand.key &&
            captured.at(-1).body === pendingCommand.body && !stored()?.pending &&
            stored()?.rejection.key === pendingCommand.key && stored().rejection.code === 'NOT_FOUND' &&
            delta.value === '1', 'Finalized NOT_FOUND did not resolve the same command or lost the draft');
        refresh.click();
        await waitFor(() => !save.disabled, 'Refresh did not restore the rejected draft for editing');
        enter(delta, '');
        await dismiss();
        results.push('Без окончательного receipt редактор сохраняет UUID и байты PUT. Только подтверждённый NOT_FOUND завершает восстановление');

        return results;
    } finally {
        window.fetch = realFetch;
        Math.random = realRandom;
    }
}
