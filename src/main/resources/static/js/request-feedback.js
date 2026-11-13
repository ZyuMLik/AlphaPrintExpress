(() => {
    const loginUrl = document.currentScript?.dataset.loginUrl ?? '/login';
    const messages = {
        unauthorized: 'Для продолжения войдите снова.',
        forbidden: 'Сервер отклонил запрос. Возможно, у вас недостаточно прав или устарел токен защиты формы.',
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

    async function request(url, options = {}, {timeout = 15000, empty = false} = {}) {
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
                throw new RequestError(response.status === 401 ? 'unauthorized' : 'forbidden', response.status);
            }
            const type = response.headers.get('content-type')?.split(';')[0].trim().toLowerCase();
            if (!response.ok) {
                let problem;
                if (type === 'application/problem+json') {
                    problem = await response.json();
                }
                signal.throwIfAborted();
                throw new RequestError('http', response.status, problem);
            }
            if (empty && response.status === 204) return {status: response.status};
            if (type !== 'application/json') {
                throw new RequestError(type === 'text/html' ? 'html' : 'invalid', response.status);
            }
            const data = await response.json();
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

    function needsRecovery(error) {
        return ['unauthorized', 'forbidden', 'redirect'].includes(error?.kind);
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
        } catch {
            // Storage can be unavailable in this tab.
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

    window.apeRequest = {request, needsRecovery, showActions, RequestError,
        saveDraft, readDraft, takeDraft, clearDraft, captureFields, restoreFields, preserveBeforeReload};
})();
