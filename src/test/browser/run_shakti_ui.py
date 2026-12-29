"""Exercise the real Papers v2 Shakti card on the loopback-only synthetic MVC lab."""

from contextlib import closing
from http.client import HTTPConnection
import json
import os
from pathlib import Path
import tempfile
import time

from run_shakti_facts import firefox


PORT = int(os.environ.get("PAPERS_EDITOR_LAB_PORT", "18084"))
ORIGIN = f"http://127.0.0.1:{PORT}"


def navigate(browser, path):
    browser.command("WebDriver:Navigate", {"url": ORIGIN + path})


def use_window(browser, handle):
    browser.command("WebDriver:SwitchToWindow", {"handle": handle, "focus": True})
    browser.wait_for("return document.visibilityState === 'visible' && document.hasFocus();")


def wait_ready(browser):
    browser.wait_for("""
        const next = document.querySelector('[data-fact-next]');
        return next && !next.hidden && next.getAttribute('aria-disabled') === 'false';
    """)


def snapshot(browser):
    return browser.script("""
        const done = arguments[0];
        const open = indexedDB.open('ape-shakti-facts', 2);
        open.onerror = () => done(null);
        open.onsuccess = () => {
            const db = open.result;
            const tx = db.transaction('rotation', 'readonly');
            const item = tx.objectStore('rotation').get('state');
            tx.oncomplete = () => { done(item.result); db.close(); };
            tx.onabort = () => { done(null); db.close(); };
        };
    """, asynchronous=True)


def wait_idle_record(browser):
    for _ in range(35):
        state = snapshot(browser)
        if state and state["pending"] is None:
            return state
        time.sleep(.04)
    raise AssertionError("Pending Shakti reservation did not clear")


def shown(browser):
    return browser.script("""
        const card = document.querySelector('.pv2-fact');
        return {id: card.dataset.factId, kind: card.dataset.factKind, text: card.querySelector('#factText').textContent};
    """)


def click_next(browser):
    browser.script("document.querySelector('[data-fact-next]').click();")
    wait_ready(browser)


def in_page(browser, source):
    browser.script("""
        const script = document.createElement('script');
        script.textContent = arguments[0];
        document.head.append(script);
        script.remove();
    """, source)


def seed_threshold(browser, count=24, previous=None):
    assert browser.script("""
        const [count, previous, done] = arguments;
        sessionStorage.removeItem('ape.shakti.manual-view');
        const open = indexedDB.open('ape-shakti-facts', 2);
        open.onupgradeneeded = () => open.result.createObjectStore('rotation');
        open.onerror = () => done(false);
        open.onsuccess = () => {
            const db = open.result;
            const tx = db.transaction('rotation', 'readwrite');
            tx.objectStore('rotation').put({
                version: 1, ordinaryCount: count,
                daily: previous ? {kind: 'ordinary', id: previous, day: new Intl.DateTimeFormat('sv-SE', {
                    timeZone: 'Asia/Novosibirsk', year: 'numeric', month: '2-digit', day: '2-digit'
                }).format(new Date())} : null,
                ordinary: {known: [previous || 'SHK-001'], seen: [previous || 'SHK-001'], last: previous || 'SHK-001'},
                special: {known: [], seen: [], last: null}
            }, 'state');
            tx.oncomplete = () => { done(true); db.close(); };
            tx.onabort = () => { done(false); db.close(); };
        };
    """, count, previous, asynchronous=True)


def check_threshold_and_biography(browser):
    navigate(browser, "/login")
    seed_threshold(browser)
    navigate(browser, "/papers")
    wait_ready(browser)
    daily = shown(browser)
    state = snapshot(browser)
    assert daily["kind"] == "ordinary" and state["ordinaryCount"] == 25
    assert state["daily"]["id"] == daily["id"]
    assert browser.script("""
        const source = document.querySelector('[data-fact-source]');
        return source.protocol === 'https:' && source.rel.includes('noopener') &&
            document.querySelector('#factIndex').textContent.includes(' · № ');
    """)
    browser.script("""
        const next = document.querySelector('[data-fact-next]');
        next.click();
        next.click();
    """)
    wait_ready(browser)
    special = shown(browser)
    assert special["kind"] == "special", special
    assert browser.script("""
        return !document.querySelector('[data-fact-comment]').hidden &&
            document.querySelector('[data-fact-quote]').textContent.length > 0;
    """)
    state = snapshot(browser)
    assert state["ordinaryCount"] == 0 and state["special"]["seen"] == [special["id"]]
    click_next(browser)
    manual = shown(browser)
    assert manual["kind"] == "ordinary" and manual["id"] != daily["id"]
    assert snapshot(browser)["ordinaryCount"] == 1

    browser.script("document.querySelector('#about').focus();")
    browser.press_key("\ue007")
    browser.wait_for("return document.querySelector('#dialog').open;")
    browser.escape()
    browser.wait_for("return !document.querySelector('#dialog').open && document.activeElement.id === 'about';")
    assert shown(browser) == manual
    assert snapshot(browser)["ordinaryCount"] == 1
    print("PASS normal/special/normal, fast clicks, HTTPS source, biography, Escape and focus", flush=True)
    return daily


def check_visibility(browser):
    original = shown(browser)
    state = snapshot(browser)
    browser.script("""
        const card = document.querySelector('.pv2-fact');
        card.style.visibility = 'hidden';
        document.querySelector('[data-fact-next]').click();
    """)
    browser.wait_for("return document.querySelector('[data-fact-next]').getAttribute('aria-disabled') === 'true';")
    assert snapshot(browser) == state
    browser.script("document.querySelector('.pv2-fact').style.removeProperty('visibility');")
    wait_ready(browser)

    # Open the real dialog after DOM insertion, before its first paint opportunity.
    browser.script("""
        const text = document.querySelector('#factText');
        const old = text.textContent;
        const observer = new MutationObserver(() => {
            if (text.textContent !== old) {
                observer.disconnect();
                document.querySelector('#about').click();
            }
        });
        observer.observe(text, {childList: true});
        document.querySelector('[data-fact-next]').click();
    """)
    browser.wait_for("return document.querySelector('#dialog').open;")
    restored = wait_idle_record(browser)
    assert restored["ordinaryCount"] == state["ordinaryCount"] and restored["ordinary"] == state["ordinary"]
    assert shown(browser) == original
    browser.escape()
    wait_ready(browser)
    assert shown(browser) == original
    print("PASS hidden text and a modal opening before paint do not count the preview", flush=True)


def check_background_and_contention(browser):
    first = browser.command("WebDriver:GetWindowHandle")["value"]
    second = browser.command("WebDriver:NewWindow", {"type": "tab"})["handle"]
    browser.command("WebDriver:SwitchToWindow", {"handle": second, "focus": True})
    navigate(browser, "/login")
    use_window(browser, second)
    use_window(browser, first)
    wait_ready(browser)
    initial = shown(browser)
    saved = snapshot(browser)
    browser.script("""
        const real = window.fetch;
        const channel = new BroadcastChannel('shakti-slow-local');
        window.shaktiWait = false;
        window.fetch = (...args) => {
            if (String(args[0]).endsWith('/ordinary.json')) {
                window.fetch = real;
                window.shaktiWait = true;
                return new Promise((resolve, reject) => {
                    channel.onmessage = ({data}) => {
                        if (data === 'resume') {
                            channel.close();
                            real(...args).then(resolve, reject);
                        }
                    };
                });
            }
            return real(...args);
        };
        document.querySelector('[data-fact-next]').click();
    """)
    browser.wait_for("return window.shaktiWait;")
    use_window(browser, second)
    browser.script("""
        const channel = new BroadcastChannel('shakti-slow-local');
        channel.postMessage('resume');
        channel.close();
    """)
    time.sleep(.5)
    state = wait_idle_record(browser)
    assert state["ordinaryCount"] == saved["ordinaryCount"] and state["ordinary"] == saved["ordinary"]
    use_window(browser, first)
    wait_ready(browser)
    assert shown(browser) == initial
    assert snapshot(browser)["ordinaryCount"] == saved["ordinaryCount"]

    use_window(browser, second)
    reserved = browser.script("""
        const done = arguments[0];
        import(location.origin + '/js/papers-v2/shakti-lab/rotation.mjs').then(({createShaktiFacts}) => {
            window.shaktiSecond = createShaktiFacts({
                ordinaryUrl: '/js/papers-v2/shakti-lab/ordinary.json',
                specialUrl: '/js/papers-v2/shakti-lab/special.json'
            });
            return window.shaktiSecond.reserveNext();
        }).then(done, error => done({error: error.message}));
    """, asynchronous=True)
    assert reserved.get("status") == "reserved", reserved
    use_window(browser, first)
    click_next(browser)
    assert browser.script("return document.querySelector('[data-fact-status]').textContent;") == "Факт выбирается в другой вкладке."
    assert shown(browser) == initial
    assert snapshot(browser)["ordinaryCount"] == saved["ordinaryCount"]
    use_window(browser, second)
    assert browser.script("""
        const [token, done] = arguments;
        window.shaktiSecond.cancel(token).then(done);
    """, reserved["token"], asynchronous=True)["status"] == "cancelled"
    browser.command("WebDriver:CloseWindow")
    use_window(browser, first)
    wait_ready(browser)
    print("PASS slow response in a background tab and contention with a second tab", flush=True)


def check_storage_and_expiry(browser):
    state = snapshot(browser)
    browser.script("""
        window.savedPut = IDBObjectStore.prototype.put;
        IDBObjectStore.prototype.put = () => { throw new DOMException('Lab failure', 'QuotaExceededError'); };
        document.querySelector('[data-fact-next]').click();
    """)
    wait_ready(browser)
    assert shown(browser)["id"] == "SHK-042" and shown(browser)["kind"] == "fallback"
    assert snapshot(browser) == state
    browser.script("IDBObjectStore.prototype.put = window.savedPut;")
    click_next(browser)
    assert snapshot(browser)["ordinaryCount"] == state["ordinaryCount"] + 1

    original = shown(browser)
    state = snapshot(browser)
    in_page(browser, """
        const text = document.querySelector('#factText');
        const before = text.textContent;
        const nativeNow = Date.now.bind(Date);
        const observer = new MutationObserver(() => {
            if (text.textContent !== before) {
                observer.disconnect();
                Date.now = () => nativeNow() + 31_000;
            }
        });
        observer.observe(text, {childList: true});
        document.querySelector('[data-fact-next]').click();
    """)
    wait_ready(browser)
    assert shown(browser) == original, (original, shown(browser))
    assert snapshot(browser)["ordinaryCount"] == state["ordinaryCount"]
    print("PASS IndexedDB fallback, retry, and reservation expiry before confirmation", flush=True)


def check_navigation_and_editor(browser):
    state = snapshot(browser)
    previous = shown(browser)
    browser.command("WebDriver:Refresh")
    wait_ready(browser)
    assert shown(browser) == previous
    assert snapshot(browser)["ordinaryCount"] == state["ordinaryCount"]

    navigate(browser, "/login")
    browser.script("""
        document.querySelector('[name=username]').value = 'paper-lab';
        document.querySelector('[name=password]').value = arguments[0];
        document.querySelector('form').submit();
    """, os.environ["PAPERS_EDITOR_LAB_PASSWORD"])
    browser.wait_for("return !!document.querySelector('#paperEditor');")
    navigate(browser, "/papersMarksa")
    wait_ready(browser)
    assert browser.script("return document.querySelector('.pv2-tab[aria-current=page]').textContent.includes('Маркса');")
    assert shown(browser) == previous
    assert snapshot(browser)["ordinaryCount"] == state["ordinaryCount"]
    browser.script("""
        const field = document.querySelector('#paperSearch');
        field.value = 'мел';
        field.dispatchEvent(new Event('input', {bubbles: true}));
    """)
    browser.wait_for("return new URL(location.href).searchParams.get('name') === 'мел';")
    assert shown(browser) == previous
    assert snapshot(browser)["ordinaryCount"] == state["ordinaryCount"]
    browser.script("document.querySelector('#stock tr:not([hidden]) [data-edit-paper]').click();")
    browser.wait_for("return document.querySelector('#paperEditor').open && document.activeElement.id === 'paperDelta';")
    browser.escape()
    browser.wait_for("return !document.querySelector('#paperEditor').open;")
    assert snapshot(browser)["ordinaryCount"] == state["ordinaryCount"]
    print("PASS reload, branch switch and the authenticated Papers v2 editor", flush=True)


def check_mobile(browser):
    browser.command("WebDriver:SetWindowRect", {"width": 420, "height": 800})
    browser.script("document.querySelector('.pv2-fact').scrollIntoView({block: 'center'});")
    wait_ready(browser)
    assert browser.script("""
        const card = document.querySelector('.pv2-fact');
        const {left, right} = card.getBoundingClientRect();
        return matchMedia('(max-width: 38rem)').matches && left >= 0 && right <= innerWidth &&
            card.querySelector('[data-fact-next]').getBoundingClientRect().right <= right &&
            card.querySelector('#about').getBoundingClientRect().right <= right;
    """)
    old = snapshot(browser)["ordinaryCount"]
    browser.script("document.querySelector('[data-fact-next]').focus();")
    browser.press_key("\ue007")
    wait_ready(browser)
    assert snapshot(browser)["ordinaryCount"] == old + 1
    assert browser.script("return document.activeElement.matches('[data-fact-next]');")
    print("PASS mobile layout and keyboard activation with focus retained", flush=True)


def check_no_js(browser):
    navigate(browser, "/papers")

    def element(selector):
        found = browser.command("WebDriver:FindElement", {"using": "css selector", "value": selector})["value"]
        return next(iter(found.values()))

    assert browser.command("WebDriver:GetElementAttribute", {
        "id": element("[data-fact-fallback]"), "name": "data-fact-fallback"
    })["value"] == "SHK-042"
    assert "Она защищает глаз от царапин" in browser.command("WebDriver:GetElementText", {
        "id": element("#factText")
    })["value"]
    assert not browser.command("WebDriver:IsElementDisplayed", {"id": element("[data-fact-next]")})["value"]
    assert not browser.command("WebDriver:IsElementDisplayed", {"id": element("[data-fact-loading]")})["value"]
    print("PASS Firefox with JavaScript disabled shows the revised SHK-042", flush=True)


def check_midnight_offscreen(browser):
    browser.command("WebDriver:SetWindowRect", {"width": 1000, "height": 450})
    browser.script("document.querySelector('.pv2-fact').scrollIntoView({block: 'center'});")
    wait_ready(browser)
    state = snapshot(browser)
    in_page(browser, """
        const RealDate = window.Date;
        const nextDay = RealDate.now() + 86_400_000;
        window.Date = class extends RealDate {
            constructor(...values) { super(...(values.length ? values : [nextDay])); }
            static now() { return nextDay; }
        };
        document.querySelector('#stockScroll').scrollIntoView({block: 'start'});
        window.dispatchEvent(new Event('focus'));
    """)
    browser.wait_for("""
        const text = document.querySelector('#factText').getBoundingClientRect();
        return (text.top < 0 || text.bottom > innerHeight) &&
            document.querySelector('[data-fact-next]').getAttribute('aria-disabled') === 'true';
    """)
    assert snapshot(browser)["ordinaryCount"] == state["ordinaryCount"]
    browser.script("document.querySelector('.pv2-fact').scrollIntoView({block: 'center'});")
    wait_ready(browser)
    next = snapshot(browser)
    assert next["daily"]["day"] > state["daily"]["day"]
    assert next["ordinaryCount"] == state["ordinaryCount"] + 1
    print("PASS next Novosibirsk day waits for the card to be readable again", flush=True)


def advance_day(browser):
    in_page(browser, """
        const RealDate = window.Date;
        const nextDay = RealDate.now() + 86_400_000;
        window.Date = class extends RealDate {
            constructor(...values) { super(...(values.length ? values : [nextDay])); }
            static now() { return nextDay; }
        };
        window.dispatchEvent(new Event('focus'));
    """)


def check_clipped_daily(browser):
    navigate(browser, "/login")
    seed_threshold(browser, 4, previous="SHK-042")
    navigate(browser, "/papers")
    wait_ready(browser)
    old = shown(browser)
    assert old["id"] == "SHK-042"
    before = snapshot(browser)
    in_page(browser, """
        const fetchReal = fetch.bind(window);
        window.longLoads = 0;
        window.fetch = async (url, options) => {
            const response = await fetchReal(url, options);
            if (!String(url).endsWith('/ordinary.json')) return response;
            window.longLoads++;
            const doc = await response.json();
            doc.facts.forEach(fact => { fact.text += ' Очень длинный текст.'.repeat(600); });
            return new Response(JSON.stringify(doc));
        };
        window.restoreFactsFetch = () => { window.fetch = fetchReal; };
    """)
    advance_day(browser)
    browser.wait_for("return window.longLoads === 1;")
    wait_ready(browser)
    assert wait_idle_record(browser)["pending"] is None
    time.sleep(1.2)
    assert browser.script("return window.longLoads;") == 1
    assert shown(browser) == old
    assert snapshot(browser)["ordinaryCount"] == before["ordinaryCount"]
    measure = """
        const {x, y, width, height} = document.querySelector('#factText').getBoundingClientRect();
        return [x, y, width, height];
    """
    before_box = browser.script(measure)
    in_page(browser, "window.restoreFactsFetch();")
    window_rect = browser.command("WebDriver:GetWindowRect")
    try:
        browser.command("WebDriver:SetWindowRect", {"width": 1120, "height": 700})
        assert browser.script(measure) != before_box, "The fact text geometry must change before retry"
        browser.wait_for("return document.querySelector('.pv2-fact').dataset.factId !== " + json.dumps(old["id"]) + ";")
        wait_ready(browser)
        confirmed = wait_idle_record(browser)
        assert confirmed["daily"]["day"] > before["daily"]["day"]
        assert confirmed["daily"]["id"] == shown(browser)["id"]
        assert confirmed["ordinaryCount"] == before["ordinaryCount"] + 1
    finally:
        browser.command("WebDriver:SetWindowRect", window_rect)
    print("PASS clipped long daily candidate is restored once and waits for layout change", flush=True)


def check_daily_error(browser, failure):
    navigate(browser, "/login")
    seed_threshold(browser, 4)
    navigate(browser, "/papers")
    wait_ready(browser)
    before = snapshot(browser)
    in_page(browser, """
        const realFetch = fetch.bind(window);
        const realPut = IDBObjectStore.prototype.put;
        let ordinaryLoads = 0;
        window.restoreDaily = () => { window.fetch = realFetch; IDBObjectStore.prototype.put = realPut; };
        if (FAILURE === 'storage') {
            IDBObjectStore.prototype.put = () => { throw new DOMException('Lab failure', 'QuotaExceededError'); };
        } else {
            window.fetch = (url, options) => {
                if (String(url).endsWith('/ordinary.json') &&
                    ++ordinaryLoads === (FAILURE === 'load' ? 1 : 2)) {
                    return Promise.resolve(new Response('', {status: 503}));
                }
                return realFetch(url, options);
            };
        }
    """.replace("FAILURE", json.dumps(failure)))
    advance_day(browser)
    browser.wait_for("return document.querySelector('[data-fact-status]').textContent.includes('Не удалось');")
    wait_ready(browser)
    assert snapshot(browser)["ordinaryCount"] == before["ordinaryCount"]
    in_page(browser, "window.restoreDaily();")
    click_next(browser)
    after = snapshot(browser)
    assert after["daily"]["day"] > before["daily"]["day"]
    assert after["daily"]["id"] == shown(browser)["id"]
    assert after["ordinaryCount"] == before["ordinaryCount"] + 1
    print(f"PASS retry after {failure} failure confirms the daily fact", flush=True)


def check_daily_contention(browser):
    navigate(browser, "/login")
    seed_threshold(browser)
    token = browser.script("""
        const done = arguments[0];
        import(location.origin + '/js/papers-v2/shakti-lab/rotation.mjs').then(({createShaktiFacts}) => {
            window.leaseEngine = createShaktiFacts({ordinaryUrl: '/js/papers-v2/shakti-lab/ordinary.json',
                specialUrl: '/js/papers-v2/shakti-lab/special.json'});
            return window.leaseEngine.reserveNext();
        }).then(done);
    """, asynchronous=True)
    assert token["status"] == "reserved"
    owner = browser.command("WebDriver:GetWindowHandle")["value"]
    waiting = browser.command("WebDriver:NewWindow", {"type": "tab"})["handle"]
    browser.command("WebDriver:SwitchToWindow", {"handle": waiting, "focus": True})
    navigate(browser, "/papers")
    use_window(browser, waiting)
    browser.wait_for("return document.querySelector('[data-fact-status]').textContent.includes('другой вкладке');")
    time.sleep(1.3)
    ordinary_loads = browser.script("""
        return performance.getEntriesByType('resource').filter(entry =>
            new URL(entry.name).pathname.endsWith('/ordinary.json')).length;
    """)
    assert ordinary_loads == 1, f"Busy reservation loaded the ordinary collection {ordinary_loads} times"
    browser.command("WebDriver:CloseWindow")
    use_window(browser, owner)
    browser.script("window.leaseEngine.cancel(arguments[0]).then(arguments[1]);", token["token"], asynchronous=True)
    print("PASS busy daily reservation does not poll the JSON files", flush=True)


def check_navigation_during_confirm(browser):
    navigate(browser, "/papers")
    wait_ready(browser)
    before = snapshot(browser)
    in_page(browser, """
        const fetchReal = fetch.bind(window);
        let loads = 0;
        window.shaktiConfirmStarted = false;
        window.fetch = (url, options) => {
            if (String(url).endsWith('/ordinary.json') && ++loads === 2) {
                window.shaktiConfirmStarted = true;
                return new Promise(() => {});
            }
            return fetchReal(url, options);
        };
        document.querySelector('[data-fact-next]').click();
    """)
    browser.wait_for("return window.shaktiConfirmStarted;")
    navigate(browser, "/papersMarksa")
    wait_ready(browser)
    assert snapshot(browser)["ordinaryCount"] == before["ordinaryCount"]
    browser.command("WebDriver:Refresh")
    wait_ready(browser)
    assert snapshot(browser)["ordinaryCount"] == before["ordinaryCount"]
    print("PASS leaving during confirmation followed by replay does not double-count", flush=True)


def main():
    with closing(HTTPConnection("127.0.0.1", PORT, timeout=5)) as server:
        server.request("GET", "/papers")
        response = server.getresponse()
        if (response.status != 200 or response.getheader("X-APE-Papers-Editor-Lab") != "synthetic" or
                b"data-shakti-module" not in response.read()):
            raise RuntimeError("Expected the synthetic MVC lab with Shakti resources")
    with tempfile.TemporaryDirectory(prefix="ape-shakti-ui-firefox-") as folder, firefox(Path(folder)) as browser:
        browser.command("WebDriver:SetWindowRect", {"width": 1100, "height": 800})
        check_threshold_and_biography(browser)
        check_visibility(browser)
        check_background_and_contention(browser)
        check_storage_and_expiry(browser)
        check_navigation_and_editor(browser)
        check_mobile(browser)
        browser.script("""
            const done = arguments[0];
            fetch('/papers').then(response => response.text()).then(html => {
                const frame = document.createElement('iframe');
                frame.id = 'shaktiMobileFrame';
                frame.style = 'position:fixed; inset:0; width:320px; height:750px; border:0; z-index:100';
                frame.srcdoc = html;
                frame.onload = () => done(true);
                document.body.append(frame);
            });
        """, asynchronous=True)
        browser.command("WebDriver:SwitchToFrame", {"id": 0})
        for width in (320, 420):
            browser.wait_for(f"return innerWidth === {width};")
            # A same-origin srcdoc allows exact CSS widths below Firefox's window minimum.
            browser.script("document.querySelector('[data-fact-next]').hidden = false;")
            assert browser.script("""
                const card = document.querySelector('.pv2-fact');
                const box = card.getBoundingClientRect();
                return box.left >= 0 && box.right <= innerWidth &&
                    [...card.querySelectorAll('button:not([hidden]), a')].every(node =>
                        node.getBoundingClientRect().right <= box.right);
            """)
            browser.command("WebDriver:SwitchToFrame", {"id": None})
            if width == 320:
                browser.script("document.querySelector('#shaktiMobileFrame').style.width = '420px';")
                browser.command("WebDriver:SwitchToFrame", {"id": 0})
        browser.script("document.querySelector('#shaktiMobileFrame').remove();")
        print("PASS card actions fit at 320 and 420 CSS px", flush=True)
        check_midnight_offscreen(browser)
        check_daily_contention(browser)
        check_navigation_during_confirm(browser)
        navigate(browser, "/papers")
        wait_ready(browser)
        check_clipped_daily(browser)
        for failure in ("load", "storage", "confirm"):
            check_daily_error(browser, failure)
    with tempfile.TemporaryDirectory(prefix="ape-shakti-no-js-") as folder, \
            firefox(Path(folder), extra_preferences={"javascript.enabled": False}) as browser:
        check_no_js(browser)


if __name__ == "__main__":
    main()
