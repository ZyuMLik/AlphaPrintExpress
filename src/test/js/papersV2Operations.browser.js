/* Run on the synthetic MVC lab through run_papers_v2_editor.py --mvc. */
async ({phase}) => {
    const realFetch = window.fetch.bind(window);
    const $ = selector => document.querySelector(selector);
    const row = id => $('#stock [data-paper-id="' + id + '"]');
    const trackedName = 'Проверка 4В матовая';
    const untrackedName = 'Проверка 4В без учёта';
    const writes = [];
    const checks = [];
    let handleWrite;
    let handleRead;

    function check(condition, message) {
        if (!condition) throw new Error(message);
    }
    async function until(condition, message) {
        for (let attempt = 0; attempt < 200; attempt++) {
            if (condition()) return;
            await new Promise(resolve => setTimeout(resolve, 20));
        }
        throw new Error(message);
    }
    async function catalogue() {
        return (await realFetch('/api/papers', {cache: 'no-store'})).json();
    }
    const json = value => new Response(JSON.stringify(value), {headers: {'Content-Type': 'application/json'}});

    window.fetch = (input, options) => {
        const url = new URL(input, location.href);
        if (['POST', 'DELETE'].includes(options?.method)) {
            writes.push({path: url.pathname, method: options.method, values: new URLSearchParams(options.body),
                key: options.headers?.['Idempotency-Key'], body: options.body});
            if (handleWrite) return handleWrite(input, options);
        } else if (handleRead) {
            const override = handleRead(url, options);
            if (override) return override;
        }
        return realFetch(input, options);
    };

    try {
        if (phase === 'create') {
            const dialog = $('#paperCreate');
            const form = dialog.querySelector('form');
            const field = key => form.elements.namedItem(key);
            const submit = form.querySelector('[type=submit]');
            const message = dialog.querySelector('[data-operation-message]');
            const toggle = dialog.querySelector('[data-untracked]');
            const open = $('[data-paper-create]');
            const initialUrl = location.href;
            const sort = $('[data-sort=cell]');
            sort.querySelector('button').click();
            sort.querySelector('button').click();
            open.click();
            check(dialog.open && document.activeElement === field('name') && field('officeid').value === '2',
                'Creation did not focus the name and choose the current branch');
            check(!$('#paperDelete') && !$('[data-paper-delete]'), 'ADMIN was offered deletion');
            field('name').value = '   ';
            field('cell').value = 'Z-41';
            form.requestSubmit(submit);
            await until(() => field('name').getAttribute('aria-invalid') === 'true', 'Server validation was not shown');
            check(field('cell').value === 'Z-41' && writes.length === 1 &&
                writes[0].values.has('_csrf') && !writes[0].values.has('id'), 'Invalid form lost data or sent an ID');
            checks.push('ADMIN, филиал Маркса, автофокус, CSRF и серверная валидация без потери введённых полей');

            field('name').value = trackedName;
            handleWrite = () => Promise.resolve(new Response(null, {status: 401}));
            form.requestSubmit(submit);
            await until(() => message.textContent.includes('войдите'), '401 was not handled');
            check(dialog.open && !$('#paperOperationStatus').textContent, '401 was reported as success');
            check(field('name').value === trackedName && field('cell').value === 'Z-41' &&
                dialog.querySelector('[data-request-actions] a').target === '_blank' && writes.length === 2,
                '401 lost the draft, did not offer login or retried the write');
            handleWrite = undefined;

            field('sheets').value = '19';
            form.requestSubmit(submit);
            form.requestSubmit();
            await until(() => !dialog.open, 'Creation did not complete');
            const created = (await catalogue()).filter(paper => paper.name === trackedName);
            const status = $('#paperOperationStatus');
            const toolbar = $('.pv2-stock-toolbar');
            check(writes.length === 3 && created.length === 1 && created[0].sheets === 19 &&
                created[0].officePaper.id === 2 && row(created[0].id)?.dataset.sheets === '19' &&
                location.href === initialUrl && sort.getAttribute('aria-sort') === 'descending' &&
                $('#paperSearch').value === 'проверка' && $('#cellSearch').value === 'Z-' &&
                status.textContent.includes('Бумага добавлена') && !toolbar.contains(status) &&
                status.getBoundingClientRect().top >= toolbar.getBoundingClientRect().bottom,
                'Creation duplicated, failed to update the active catalogue, or lost filters');
            await until(() => document.activeElement === open, 'Creation did not restore focus');
            checks.push('401 распознан, реальное добавление обновило строку, двойная отправка заблокирована');

            open.click();
            field('name').value = untrackedName;
            field('cell').value = 'Z-42';
            toggle.click();
            check(field('sheets').disabled, 'Untracked paper still accepts a quantity');
            handleWrite = async (input, options) => {
                const response = await realFetch(input, options);
                check(response.status === 201, 'Real untracked write did not commit');
                throw new TypeError('Response lost after commit');
            };
            form.requestSubmit(submit);
            await until(() => message.textContent.includes('не подтверждён'), 'Lost response was not reported');
            form.requestSubmit();
            const untracked = (await catalogue()).filter(paper => paper.name === untrackedName);
            check(dialog.open && submit.disabled && writes.length === 4 && untracked.length === 1 &&
                untracked[0].sheets === -1 && writes[3].values.get('sheets') === '-1',
                'Unknown creation outcome repeated or untracked status was not preserved');
            dialog.querySelector('footer [data-operation-close]').click();
            checks.push('«Без учёта» сохранилось как −1, потерянный ответ не вызвал повтор создания');
            handleWrite = undefined;

            let releaseOldCatalogue;
            let reads = 0;
            handleRead = url => {
                if (url.pathname !== '/api/papers' || ++reads !== 1) return;
                return realFetch(url).then(response => new Promise(resolve => {
                    releaseOldCatalogue = () => resolve(response);
                }));
            };
            $('[data-catalogue-refresh]').click();
            await until(() => releaseOldCatalogue, 'Old catalogue read did not begin');
            open.click();
            await until(() => !form.querySelector('[data-create-confirm-checked]').hidden,
                'Uncertain draft was not restored for its account');
            form.querySelector('[data-create-confirm-checked]').click();
            form.querySelector('[data-create-discard]').click();
            field('name').value = 'Позиция вне фильтра';
            field('cell').value = 'ZZ-52';
            form.requestSubmit(submit);
            await until(() => !dialog.open && status.textContent.includes('скрыта текущим поиском'),
                'Hidden creation was not explained');
            releaseOldCatalogue();
            await until(() => reads >= 2 && !$('[data-catalogue-refresh]').hasAttribute('aria-disabled'),
                'A fresh read was not issued after the old catalogue response');
            check(location.href === initialUrl && $('#paperSearch').value === 'проверка' &&
                $('#cellSearch').value === 'Z-' && writes.length === 5, 'The hidden creation changed the filters');
            status.querySelector('a').click();
            check(!$('#paperSearch').value && !$('#cellSearch').value &&
                document.activeElement.closest('tr')?.textContent.includes('Позиция вне фильтра') &&
                sort.getAttribute('aria-sort') === 'descending', 'Explicit reveal did not focus the row and preserve sort');
            checks.push('Скрытая позиция объяснена, устаревший GET отброшен, явный показ сохранил сортировку');

            open.click();
            field('name').value = 'Позиция другого филиала';
            field('cell').value = 'C-52';
            field('officeid').value = '1';
            form.requestSubmit(submit);
            await until(() => !dialog.open && status.textContent.includes('в другом филиале'),
                'Creation in another branch was not explained');
            const branch = new URL(status.querySelector('a').href);
            check(branch.pathname.endsWith('/papersKrilova') && branch.hash.startsWith('#paper-row-') &&
                location.pathname.endsWith('/papersMarksa') && writes.length === 6,
                'Other-branch reveal did not point to the new row');
            checks.push('Для другого филиала показана ссылка на позицию без смены текущего филиала');

            let detailReads = 0;
            handleRead = (url, options) => {
                if (url.pathname.startsWith('/api/papers/')) {
                    check(options.cache === 'no-store', 'Recovery read used a cache');
                    detailReads++;
                }
            };
            $('#stock').addEventListener('papers:updated', event => row(event.detail.id)?.remove(), {once: true});
            open.click();
            field('name').value = 'Позиция после сверки';
            field('cell').value = 'D-52';
            form.requestSubmit(submit);
            await until(() => !dialog.open && status.querySelector('a') && detailReads === 1,
                'Missing row was not reconciled once');
            check(writes.length === 7 && [...$('#stock').rows].some(item =>
                item.textContent.includes('Позиция после сверки')), 'Recovery did not show the row or repeated POST');
            checks.push('Отсутствующая строка восстановлена одним GET без повторного POST');
        }

        if (phase === 'delete') {
            const dialog = $('#paperDelete');
            const protectedDelete = dialog.dataset.protectedDelete === 'true';
            const form = dialog.querySelector('form');
            const submit = form.querySelector('[type=submit]');
            const message = dialog.querySelector('[data-operation-message]');
            const paper = (await catalogue()).find(item => item.name === trackedName);
            const open = row(paper.id).querySelector('[data-paper-menu-toggle]');
            const link = row(paper.id).querySelector('[data-paper-delete]');
            async function chooseDelete(id) {
                const position = row(id);
                const trigger = position.querySelector('[data-paper-menu-toggle]');
                trigger.scrollIntoView({block: 'nearest'});
                trigger.click();
                await until(() => position.querySelector('[data-paper-menu]:popover-open') &&
                    document.activeElement.matches('[data-paper-delete]'), 'Row actions did not open');
                position.querySelector('[data-paper-delete]').click();
            }
            check(new URL(link.href).searchParams.get('paperID') === String(paper.id) &&
                !$('#paperCreate') && !$('[data-paper-create]'), 'SUPER_ADMIN saw an invalid link or creation form');
            const inventory = await catalogue();
            const added = {...paper, id: Math.max(...inventory.map(item => item.id)) + 1000};
            const refresh = $('[data-catalogue-refresh]');
            await until(() => !refresh.hasAttribute('aria-disabled'), 'Previous refresh is still active');
            handleRead = url => url.pathname === '/api/papers' ?
                Promise.resolve(json([...inventory, added])) : undefined;
            refresh.click();
            await until(() => row(added.id), 'Catalogue did not insert the simulated position');
            const addedTrigger = row(added.id).querySelector('[data-paper-menu-toggle]');
            const addedMenu = row(added.id).querySelector('[data-paper-menu]');
            check(addedTrigger.getAttribute('popovertarget') === addedMenu.id &&
                addedMenu.id !== open.getAttribute('popovertarget') &&
                new URL(addedMenu.querySelector('a').href).searchParams.get('paperID') === String(added.id),
                'Refreshed row did not receive its own action menu');
            handleRead = undefined;
            await until(() => !refresh.hasAttribute('aria-disabled'), 'Simulated refresh is still active');
            refresh.click();
            await until(() => !row(added.id), 'Catalogue did not restore the original data');
            checks.push('У добавленной синхронизацией строки собственное меню с корректной ссылкой');
            await chooseDelete(paper.id);
            await until(() => !submit.disabled, 'Current paper data did not load');
            check(dialog.querySelector('[data-delete-name]').textContent === trackedName &&
                dialog.querySelector('[data-delete-cell]').textContent === 'Z-41' &&
                dialog.querySelector('[data-delete-office]').textContent === 'Маркса' &&
                dialog.querySelector('[data-delete-stock]').textContent === '19 л.',
                'Deletion did not display the current server snapshot');
            dialog.querySelector('footer [data-operation-close]').click();
            await until(() => !dialog.open && document.activeElement === open, 'Cancel did not restore the row focus');
            check(writes.length === 0, 'Cancel sent a write');

            await chooseDelete(paper.id);
            await until(() => !submit.disabled, 'Snapshot did not load on reopening');
            const previewPath = protectedDelete ? '/api/papers-v2/' + paper.id + '/delete-preview' :
                '/api/papers/' + paper.id;
            handleRead = url => {
                if (url.pathname !== previewPath) return;
                return realFetch(url).then(response => response.json()).then(snapshot => json(protectedDelete ?
                    {...snapshot, paper: {...snapshot.paper, sheets: 20}} : {...snapshot, sheets: 20}));
            };
            form.requestSubmit(submit);
            await until(() => message.textContent.includes('Данные изменились') && !submit.disabled,
                'A changed snapshot did not request confirmation');
            check(dialog.querySelector('[data-delete-stock]').textContent === '20 л.' && writes.length === 0,
                'A changed snapshot caused a write without confirmation');
            form.requestSubmit(submit);
            form.requestSubmit();
            await until(() => !dialog.open && !row(paper.id), 'Confirmed deletion did not remove its row');
            await until(() => document.activeElement.id === 'paperSearch', 'Focus did not return after deleting the row');
            const removedByExpectedRoute = protectedDelete ?
                writes[0]?.method === 'DELETE' && writes[0]?.path === '/api/papers-v2/' + paper.id && !!writes[0]?.key :
                writes[0]?.path === '/deletePaper' && writes[0]?.values.has('_csrf');
            check(writes.length === 1 && removedByExpectedRoute &&
                !(await catalogue()).some(item => item.id === paper.id), 'Deletion was duplicated or did not commit');
            checks.push('SUPER_ADMIN, актуальный снимок, отмена, повторное подтверждение и однократное удаление');

            handleRead = undefined;
            const untracked = (await catalogue()).find(item => item.name === untrackedName);
            await chooseDelete(untracked.id);
            await until(() => !submit.disabled, 'Untracked position did not load');
            check(dialog.querySelector('[data-delete-stock]').textContent === 'Без учёта', 'Untracked stock not shown');
            handleWrite = async (input, options) => {
                const response = await realFetch(input, options);
                check(response.status === 204, 'Real deletion did not commit');
                throw new TypeError('Response lost after commit');
            };
            form.requestSubmit(submit);
            await until(() => message.textContent.includes(protectedDelete ? 'Исходная команда сохранена' : 'не подтверждён'),
                'Lost deletion response was not reported');
            form.requestSubmit();
            check(writes.length === 2 && dialog.open && submit.disabled &&
                !(await catalogue()).some(item => item.id === untracked.id), 'Unknown deletion result triggered another write');
            dialog.querySelector('footer [data-operation-close]').click();
            checks.push('Потерянный ответ после удаления «Без учёта» не вызвал автоматический повтор');
            await until(() => !dialog.open, 'Deletion recovery dialog did not close');
            $('#paperDeleteRecovery button').click();
            if (protectedDelete) {
                const retry = dialog.querySelector('[data-delete-retry]');
                await until(() => dialog.open && !retry.hidden && !retry.disabled,
                    'Protected recovery did not offer the original command');
                check(writes.length === 2, 'Opening recovery sent a write');
                handleWrite = undefined;
                retry.click();
            }
            await until(() => !dialog.open && $('#paperDeleteRecovery').hidden, 'Read-only deletion check did not finish');
            if (protectedDelete) {
                check(writes.length === 3 && writes[2].key === writes[1].key && writes[2].body === writes[1].body,
                    'Protected recovery did not send the exact original command');
                checks.push('Защищённое удаление восстановлено явным повтором исходной команды');
            } else {
                check(writes.length === 2, 'Read-only deletion check sent a write');
                checks.push('Проверка исхода удаления завершилась чтением каталога');
            }
        }

        if (phase === 'journal') {
            const dialog = $('#paperJournal');
            const link = $('[data-paper-journal]');
            const retry = dialog.querySelector('[data-journal-retry]');
            const table = dialog.querySelector('table');
            const message = dialog.querySelector('[data-operation-message]');
            handleRead = url => url.pathname === '/api/paperLogs' ?
                Promise.resolve(new Response(null, {status: 500})) : undefined;
            link.click();
            await until(() => !retry.hidden, 'Journal did not offer a read retry after HTTP 500');
            check(message.textContent.includes('Сервер не смог'), 'Journal error was not explained');
            handleRead = url => url.pathname === '/api/paperLogs' ?
                Promise.resolve(json([{id: 99, paperOld: 'До<br><img src=x>', paperUpdate: '<b>После</b>'}])) : undefined;
            retry.click();
            await until(() => table.tBodies[0].rows.length === 1, 'Journal read retry did not render data');
            check(table.textContent.includes('До\n<img src=x>') && table.textContent.includes('<b>После</b>') &&
                !table.querySelector('img, b') && retry.hidden, 'Historical text became HTML or the marker was lost');
            dialog.querySelector('[data-operation-close]').click();
            await until(() => !dialog.open && document.activeElement === link, 'Journal did not return focus');

            handleRead = undefined;
            link.click();
            await until(() => table.textContent.includes(trackedName), 'Real journal did not include the recorded operations');
            check(table.textContent.includes('Добавление') && table.textContent.includes('Маркса') &&
                table.rows[0].cells.length === 5 && writes.length === 0, 'Journal does not match the existing data');
            if ($('#paperDelete')) check(table.textContent.includes('Удаление'), 'Deletion is absent from the journal');
            dialog.querySelector('[data-operation-close]').click();
            checks.push('Журнал через защищённый GET, все поля, текст без HTML, ошибка загрузки и ручной повтор чтения');
        }
        return checks;
    } finally {
        window.fetch = realFetch;
    }
}
