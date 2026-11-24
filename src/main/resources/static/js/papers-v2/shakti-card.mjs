const card = document.querySelector('.pv2-fact[data-shakti-module]');
const manualKey = 'ape.shakti.manual-view';

if (card) {
    try {
        const {createShaktiFacts, dayKey} = await import(card.dataset.shaktiModule);
        const engine = createShaktiFacts({
            ordinaryUrl: card.dataset.shaktiOrdinary,
            specialUrl: card.dataset.shaktiSpecial,
            // Bound both fetch and body reads so the card can recover from a stalled lab route.
            fetchResource: (url, options) => fetch(url, {...options, signal: AbortSignal.timeout(8_000)})
        });
        mount(card, engine, dayKey);
    } catch {
        card.dispatchEvent(new Event('shakti:startup-error'));
    }
}

function mount(card, engine, dayKey) {
    const heading = card.querySelector('[data-fact-heading]');
    const text = card.querySelector('#factText');
    const index = card.querySelector('#factIndex');
    const source = card.querySelector('[data-fact-source]');
    const comment = card.querySelector('[data-fact-comment]');
    const quote = card.querySelector('[data-fact-quote]');
    const next = card.querySelector('[data-fact-next]');
    const status = card.querySelector('[data-fact-status]');
    const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
    const fallbackText = text.querySelector('[data-fact-fallback]');
    const fallback = {
        id: fallbackText.dataset.factFallback, kind: 'fallback', heading: heading.textContent,
        text: fallbackText.textContent, index: index.textContent, source: source.href, comment: ''
    };
    const loading = {...fallback, id: '', kind: 'loading', text: text.querySelector('[data-fact-loading]').textContent};
    const idle = {...loading, text: 'Прокрутите страницу или нажмите «Ещё факт», чтобы показать факт.'};
    let settled = loading;
    let rendered;
    let active;
    let confirmedDay;
    let failedDay;
    let clipped;
    let retryTimer;
    let retryAt = 0;
    let leftPage = false;
    let visibilityFrame;

    function render(view) {
        if (view !== rendered) {
            card.removeAttribute('data-fact-celebrating');
        }
        const url = safeSource(view.source);
        heading.textContent = view.heading;
        text.textContent = view.text;
        index.textContent = view.index;
        quote.textContent = view.comment;
        comment.hidden = !view.comment;
        source.hidden = !url;
        if (url) {
            source.href = url;
        } else {
            source.removeAttribute('href');
        }
        if (view.id) {
            card.dataset.factId = view.id;
        } else {
            delete card.dataset.factId;
        }
        card.dataset.factKind = view.kind;
        rendered = view;
    }

    function viewOf({kind, fact}) {
        const special = kind === 'special';
        return {
            id: fact.id, kind, heading: special ? 'Особый факт от Шакти' : 'Факт от Шакти',
            text: fact.text, index: fact.category + ' · № ' + fact.id.replace(/^SHK-(SP-)?/, ''),
            source: fact.source_url, comment: special ? fact.shakti_comment : ''
        };
    }

    function canShow() {
        if (leftPage || document.visibilityState !== 'visible' || !document.hasFocus() ||
            document.querySelector('dialog[open]')) {
            return false;
        }
        const bounds = text.getBoundingClientRect();
        const viewport = window.visualViewport;
        const left = viewport?.offsetLeft ?? 0;
        const top = viewport?.offsetTop ?? 0;
        const right = left + (viewport?.width ?? document.documentElement.clientWidth);
        const bottom = top + (viewport?.height ?? document.documentElement.clientHeight);
        if (!bounds.width || !bounds.height || bounds.left < left || bounds.top < top ||
            bounds.right > right || bounds.bottom > bottom) {
            return false;
        }
        for (let element = text; element; element = element.parentElement) {
            const style = getComputedStyle(element);
            if (style.visibility !== 'visible' || Number(style.opacity) === 0 || element.inert) {
                return false;
            }
        }
        // Geometry alone allows text beneath an overlay. Sample inside the readable block.
        return [.1, .5, .9].every(x => [.15, .85].every(y => text.contains(document.elementFromPoint(
            bounds.left + bounds.width * x, bounds.top + bounds.height * y))));
    }

    function release(task) {
        if (task.token && !task.releasing) {
            task.releasing = engine.cancel(task.token).catch(() => {});
        }
        return task.releasing;
    }

    function geometry() {
        const box = text.getBoundingClientRect();
        const viewport = window.visualViewport;
        return [box.x, box.y, box.width, box.height, viewport?.offsetLeft, viewport?.offsetTop,
            viewport?.width ?? innerWidth, viewport?.height ?? innerHeight].join(':');
    }

    function discard() {
        if (!active || active.cancelled) {
            return;
        }
        active.cancelled = true;
        active.stopWaiting?.();
        if (active.preview) {
            if (settled === loading) settled = idle;
            render(settled);
            if (canShow()) {
                // Restoring a shorter fact itself fires observers. That is not a new opportunity.
                clipped = {day: active.day, geometry: geometry()};
            }
        }
        status.textContent = '';
        release(active);
    }

    function reevaluate(explicit = false, layout = false) {
        if (!canShow()) {
            next.setAttribute('aria-disabled', 'true');
            discard();
            return;
        }
        if (active) {
            return;
        }
        if (rendered !== settled) {
            render(settled);
        }
        const day = dayKey(new Date());
        if (confirmedDay === day || (!explicit && (failedDay === day ||
            (clipped?.day === day && (!layout || clipped.geometry === geometry()))))) {
            next.setAttribute('aria-disabled', 'false');
            if (explicit && confirmedDay === day) {
                begin('manual', day);
            }
            return;
        }
        const delay = retryAt - Date.now();
        if (delay > 0) {
            clearTimeout(retryTimer);
            retryTimer = setTimeout(() => reevaluate(), delay);
            return;
        }
        clipped = undefined;
        failedDay = undefined;
        begin('daily', day);
    }

    function atNextFrame() {
        if (visibilityFrame === undefined) {
            visibilityFrame = requestAnimationFrame(() => {
                visibilityFrame = undefined;
                reevaluate(false, true);
            });
        }
    }

    function begin(mode, day) {
        const task = {mode, day};
        active = task;
        if (settled === idle) {
            settled = loading;
            render(settled);
        }
        next.setAttribute('aria-disabled', 'true');
        status.textContent = settled === loading ? '' : 'Загружаем факт…';
        run(task);
    }

    function handleFailure(result) {
        if (result.fact) {
            settled = viewOf(result);
        } else if (result.status === 'unavailable') {
            settled = {...loading, kind: 'unavailable', text: 'Факт временно недоступен.', index: '', source: ''};
        } else if (result.status === 'fallback' || settled === loading || settled === idle) {
            settled = fallback;
        }
        if (rendered !== settled) {
            render(settled);
        }
        status.textContent = result.status === 'expired' ? 'Время показа истекло. Попробуйте ещё раз.' :
            'Не удалось показать новый факт. Попробуйте ещё раз.';
    }

    async function run(task) {
        try {
            const selection = await (task.mode === 'daily' ? engine.reserveDaily(lastManualView()) : engine.reserveNext());
            task.token = selection.token;
            if (task.cancelled || !canShow()) {
                discard();
                return;
            }
            if (selection.status === 'busy') {
                status.textContent = 'Факт выбирается в другой вкладке.';
                if (task.mode === 'daily') {
                    retryAt = selection.retryAt;
                }
                return;
            }
            if (selection.status === 'replay') {
                confirmedDay = task.day;
                settled = viewOf(selection);
                render(settled);
                status.textContent = '';
                return;
            }
            if (selection.status !== 'reserved') {
                if (task.mode === 'daily') failedDay = task.day;
                handleFailure(selection);
                return;
            }
            if (Date.now() >= selection.expiresAt) {
                if (task.mode === 'daily') failedDay = task.day;
                handleFailure({status: 'expired'});
                return;
            }

            const view = viewOf(selection);
            task.preview = true;
            render(view);
            if (!canShow()) {
                discard();
                return;
            }
            if (!await waitForPaint(task, selection.expiresAt) || !canShow() ||
                task.cancelled || Date.now() >= selection.expiresAt ||
                (task.mode === 'daily' && task.day !== dayKey(new Date()))) {
                if (!canShow()) {
                    discard();
                } else if (!task.cancelled) {
                    if (task.mode === 'daily') failedDay = task.day;
                    handleFailure({status: 'expired'});
                }
                return;
            }

            const confirmation = await engine.confirm(task.token);
            if (confirmation.status === 'confirmed' || confirmation.status === 'already-confirmed') {
                task.confirmed = true;
                if (task.mode === 'daily') confirmedDay = task.day;
                else keepManualView({day: task.day, kind: view.kind, id: view.id});
                settled = view;
                if (confirmation.status === 'confirmed' && view.kind === 'special' &&
                    rendered === view && !task.cancelled && !reducedMotion.matches && canShow()) {
                    card.setAttribute('data-fact-celebrating', '');
                }
                status.textContent = '';
            } else if (!task.cancelled) {
                if (task.mode === 'daily') failedDay = task.day;
                handleFailure(confirmation);
            }
        } catch {
            if (!task.cancelled) {
                if (task.mode === 'daily') failedDay = task.day;
                handleFailure({status: 'fallback', fact: null});
            }
        } finally {
            if (!task.confirmed) {
                await release(task);
            }
            active = undefined;
            reevaluate();
        }
    }

    next.addEventListener('click', () => reevaluate(true));
    card.addEventListener('animationend', event => {
        if (event.target === card && event.animationName === 'pv2-fact-golden-glint') {
            card.removeAttribute('data-fact-celebrating');
        }
    });
    reducedMotion.addEventListener('change', () => card.removeAttribute('data-fact-celebrating'));
    render(settled);
    status.textContent = '';
    next.hidden = false;
    card.dispatchEvent(new Event('shakti:mounted'));

    const intersection = new IntersectionObserver(() => reevaluate(), {threshold: [0, 1]});
    intersection.observe(text);
    const dialogVisibility = new MutationObserver(() => reevaluate());
    const cardVisibility = new MutationObserver(() => reevaluate(false, true));
    for (const dialog of document.querySelectorAll('dialog')) {
        dialogVisibility.observe(dialog, {attributes: true, attributeFilter: ['open']});
    }
    for (let element = card; element; element = element.parentElement) {
        cardVisibility.observe(element, {attributes: true, attributeFilter: ['hidden', 'style', 'class', 'inert']});
    }
    document.addEventListener('visibilitychange', () => reevaluate());
    window.addEventListener('focus', () => reevaluate());
    window.addEventListener('blur', discard);
    window.addEventListener('pagehide', () => {
        leftPage = true;
        discard();
        clearTimeout(retryTimer);
    });
    window.addEventListener('pageshow', () => {
        leftPage = false;
        reevaluate();
    });
    document.addEventListener('scroll', atNextFrame, {passive: true, capture: true});
    window.addEventListener('resize', atNextFrame);
    window.visualViewport?.addEventListener('resize', atNextFrame);
    window.visualViewport?.addEventListener('scroll', atNextFrame);
    setInterval(() => {
        if (confirmedDay !== dayKey(new Date())) {
            reevaluate();
        }
    }, 15_000);
    reevaluate();
}

function lastManualView() {
    try {
        return JSON.parse(sessionStorage.getItem(manualKey));
    } catch {
        return null;
    }
}

function keepManualView(view) {
    try {
        sessionStorage.setItem(manualKey, JSON.stringify(view));
    } catch {
        // Rotation is durable even when this tab cannot retain its last manual view.
    }
}

function safeSource(value) {
    try {
        const url = new URL(value);
        return url.protocol === 'https:' && !url.username && !url.password ? url.href : '';
    } catch {
        return '';
    }
}

function waitForPaint(task, expiresAt) {
    return new Promise(resolve => {
        let frame;
        const finish = painted => {
            cancelAnimationFrame(frame);
            clearTimeout(timer);
            task.stopWaiting = undefined;
            resolve(painted);
        };
        task.stopWaiting = () => finish(false);
        const timer = setTimeout(task.stopWaiting, Math.max(0, expiresAt - Date.now()));
        frame = requestAnimationFrame(() => {
            frame = requestAnimationFrame(() => finish(true));
        });
    });
}
