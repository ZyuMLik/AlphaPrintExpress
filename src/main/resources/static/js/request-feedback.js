(() => {
    const loginUrl = document.currentScript?.dataset.loginUrl ?? '/login';
    const contextUrl = document.currentScript?.dataset.sessionUrl;
    let refreshedContext;
    let scopedContext;
    const messages = {
        unauthorized: 'Для продолжения войдите снова.',
        forbidden: contextUrl ? 'У текущей учётной записи недостаточно прав для этой операции.' :
            'Сервер отклонил запрос. Возможно, у вас недостаточно прав или устарел токен защиты формы.',
        'account-changed': 'Активна другая учётная запись. Войдите под исходной учётной записью.',
        'stale-csrf': 'Срок действия токена защиты формы истёк.',
        'refreshed-csrf': 'Токен защиты формы обновлён. Проверьте данные и повторите действие вручную.',
        redirect: 'Сервер перенаправил запрос. Если требуется вход, войдите снова.',
        html: 'Вместо ожидаемых данных сервер вернул HTML-страницу.',
        invalid: 'Сервер вернул данные в неожиданном формате.',
        network: 'Не удалось связаться с сервером. Проверьте подключение.',
        timeout: 'Сервер не ответил вовремя.',
        cancelled: 'Запрос отменён.',
        http: 'Сервер не смог выполнить запрос.'
    };

    class RequestError extends Error {
        constructor(kind, status, problem) {
            super(messages[kind]);
            this.kind = kind;
            this.status = status;
            this.problem = problem;
        }
    }

    async function request(url, options = {}, {timeout = 15000, empty = false, inspectBody = false, jsonProblems = false} = {}) {
        const deadline = AbortSignal.timeout(timeout);
        const signal = options.signal ? AbortSignal.any([options.signal, deadline]) : deadline;
        let response;
        try {
            response = await fetch(url, {...options, credentials: 'same-origin', redirect: 'manual', signal});
            signal.throwIfAborted();
            if (response.type === 'opaqueredirect' || response.redirected ||
                (response.status >= 300 && response.status < 400 && response.status !== 304)) {
                const destination = response.url && new URL(response.url, document.baseURI);
                const login = new URL(loginUrl, document.baseURI);
                const isLogin = response.redirected && destination &&
                    destination.origin === login.origin && destination.pathname === login.pathname;
                throw new RequestError(isLogin ? 'unauthorized' : 'redirect', response.status);
            }
            if (response.status === 401 || response.status === 403) {
                const reason = response.headers.get('X-APE-Request-Error');
                const kind = reason === 'csrf' ? 'stale-csrf' : reason === 'account-changed' ? reason :
                    response.status === 401 ? 'unauthorized' : 'forbidden';
                throw new RequestError(kind, response.status);
            }
            const type = response.headers.get('content-type')?.split(';')[0].trim().toLowerCase();
            const readJson = async () => {
                if (!inspectBody) return response.json();
                const body = await response.text();
                return body.trim() ? JSON.parse(body) : undefined;
            };
            if (!response.ok) {
                let problem;
                if (type === 'application/problem+json' || (jsonProblems && type === 'application/json')) {
                    problem = await readJson();
                }
                signal.throwIfAborted();
                throw new RequestError('http', response.status, problem);
            }
            if (empty && response.status === 204) return {status: response.status};
            if (type !== 'application/json') {
                throw new RequestError(type === 'text/html' ? 'html' : 'invalid', response.status);
            }
            const data = await readJson();
            signal.throwIfAborted();
            return {status: response.status, data};
        } catch (error) {
            if (signal.aborted) {
                throw new RequestError(signal.reason?.name === 'TimeoutError' ? 'timeout' : 'cancelled');
            }
            if (error instanceof RequestError) throw error;
            throw new RequestError(error.name === 'SyntaxError' ? 'invalid' : 'network', response?.status);
        }
    }

    async function refreshSession({actor, actorInstance, authority}) {
        const context = new URL(contextUrl, document.baseURI);
        if (!contextUrl || context.origin !== location.origin) throw new RequestError('invalid');
        const {data} = await request(context, {
            mode: 'same-origin', cache: 'no-store', headers: {Accept: 'application/json'}
        });
        if (typeof data?.csrfHeader !== 'string' || typeof data.csrfToken !== 'string' ||
            !(data.accountId === null || typeof data.accountId === 'string')) throw new RequestError('invalid');
        if (actor && data.accountId === null) throw new RequestError('unauthorized');
        if ((actor && data.accountId !== actor) || (actorInstance && data.accountInstanceUuid !== actorInstance)) {
            throw new RequestError('account-changed');
        }
        if (authority && data[authority] !== true) throw new RequestError('forbidden');
        if (actorInstance) scopedContext = data;
        else refreshedContext = data;
    }

    async function write(url, options, requestOptions, scope = {}) {
        const {actor, actorInstance} = scope;
        const headers = {...options.headers};
        if (actor) headers['X-APE-Expected-Account'] = actor;
        if (actorInstance) headers['X-APE-Expected-Account-Instance'] = actorInstance;
        const cached = actorInstance ? scopedContext : refreshedContext;
        if (cached && (!actor || cached.accountId === actor) &&
                (!actorInstance || cached.accountInstanceUuid === actorInstance)) {
            headers[cached.csrfHeader] = cached.csrfToken;
        }
        try {
            return await request(url, {...options, headers}, requestOptions);
        } catch (error) {
            if (error.kind !== 'stale-csrf' || !contextUrl) throw error;
            if (actorInstance) scopedContext = undefined;
            else refreshedContext = undefined;
            try {
                await refreshSession(scope);
            } catch (failure) {
                if (['unauthorized', 'account-changed', 'forbidden'].includes(failure.kind)) {
                    throw new RequestError(failure.kind, error.status);
                }
                throw error;
            }
            // The button, not this recovery path, submits the next request.
            throw new RequestError('refreshed-csrf', error.status);
        }
    }

    function needsRecovery(error) {
        return ['unauthorized', 'account-changed', 'redirect'].includes(error?.kind) ||
            (!contextUrl && error?.kind === 'forbidden');
    }

    function showActions(container, error, beforeReload) {
        container.replaceChildren();
        if (!needsRecovery(error)) return;

        const login = document.createElement('a');
        login.href = loginUrl;
        login.target = '_blank';
        login.rel = 'noopener';
        login.textContent = 'Войти снова';
        const reload = document.createElement('button');
        reload.type = 'button';
        reload.textContent = 'Обновить страницу после входа';
        reload.addEventListener('click', () => {
            if (!beforeReload || beforeReload()) location.reload();
        });
        container.append(login, ' · ', reload);
    }

    function saveDraft(key, draft) {
        try {
            sessionStorage.setItem(key, JSON.stringify(draft));
            return true;
        } catch {
            return false;
        }
    }

    function readDraft(key) {
        try {
            return JSON.parse(sessionStorage.getItem(key));
        } catch {
            return null;
        }
    }

    function takeDraft(key) {
        const draft = readDraft(key);
        clearDraft(key);
        return draft;
    }

    function clearDraft(key) {
        try {
            sessionStorage.removeItem(key);
            return true;
        } catch {
            return false;
        }
    }

    function inspectDraft(key) {
        let raw;
        try {
            raw = sessionStorage.getItem(key);
        } catch {
            return {unavailable: true};
        }
        try {
            if (raw === null) return {draft: null};
            const draft = JSON.parse(raw);
            return draft && typeof draft === 'object' && !Array.isArray(draft) ? {draft} : {corrupt: true};
        } catch {
            return {corrupt: true};
        }
    }

    function captureFields(fields) {
        return Array.from(fields, field => field.type === 'checkbox' ? field.checked : field.value);
    }

    function restoreFields(fields, values) {
        if (!Array.isArray(values) || values.length !== fields.length) return;
        Array.from(fields).forEach((field, index) => {
            const value = values[index];
            if (field.type === 'checkbox') {
                field.checked = Boolean(value);
            } else if (field.tagName !== 'SELECT' || Array.from(field.options).some(option => option.value === value)) {
                field.value = value;
            }
        });
    }

    function preserveBeforeReload(key, draft, message) {
        if (saveDraft(key, draft)) return true;
        message.textContent = 'Черновик нельзя сохранить в браузере. Скопируйте введённые значения перед обновлением.';
        return false;
    }

    window.apeRequest = {request, write, refreshSession, needsRecovery, showActions, RequestError,
        saveDraft, readDraft, takeDraft, clearDraft, inspectDraft, captureFields, restoreFields, preserveBeforeReload};
})();
