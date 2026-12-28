"""Check the Shakti card effect with Firefox and a loopback resource fixture."""

from http.server import ThreadingHTTPServer
from pathlib import Path
import re
import tempfile
from threading import Event, Thread

from run_shakti_facts import Fixture, firefox
from run_shakti_ui import seed_threshold, wait_ready, in_page, snapshot

RESOURCES = Path(__file__).resolve().parents[2] / "main/resources"
fragments = (RESOURCES / "templates/papers/v2/fragments.html").read_text(encoding="utf-8")


def fragment(name):
    match = re.search(
        rf'<(?P<tag>[a-z][\w-]*)\b[^>]*\bth:fragment="{name}"[^>]*>.*?</(?P=tag)>',
        fragments, re.DOTALL,
    )
    assert match, f"Missing Papers fragment: {name}"
    return match.group()


card = fragment("shaktiFact") + fragment("shaktiDialog")
card = card.replace('th:src="@{/img/papers-v2/shakti-professor.png}"', 'src="/professor.png"')
card = re.sub(r'\bth:[\w-]+="[^"]*"', '', card)
card = card.replace('data-fact-kind="loading"',
                    'data-fact-kind="loading" data-shakti-module="/rotation.mjs" '
                    'data-shakti-ordinary="/ordinary.json" data-shakti-special="/special.json"')


class CardFixture(Fixture):
    def do_GET(self):
        gate = getattr(self.server, "ordinary_gate", None)
        if self.path == "/ordinary.json" and gate is not None:
            self.server.ordinary_requested.set()
            if not gate.wait(10):
                self.send_error(503)
                return
        files = {
            "/card.mjs": ("text/javascript", "static/js/papers-v2/shakti-card.mjs"),
            "/ui.js": ("text/javascript", "static/js/papers-v2/ui.js"),
            "/papers.css": ("text/css", "static/css/papers-v2.css"),
            "/winter.css": ("text/css", "static/css/seasonal-winter.css"),
            "/professor.png": ("image/png", "static/img/papers-v2/shakti-professor.png"),
            "/img/papers-v2/santa-hat.svg": ("image/svg+xml", "static/img/papers-v2/santa-hat.svg"),
        }
        if self.path in ("/card", "/missing-card"):
            mime = "text/html; charset=utf-8"
            module = "/card.mjs" if self.path == "/card" else "/missing.mjs"
            body = (f"""<!doctype html><meta charset="utf-8"><title>Shakti lab</title>
                <link rel="stylesheet" href="/papers.css"><link rel="stylesheet" href="/winter.css">
                <script defer src="/ui.js"></script>
                <script id="shaktiCardModule" type="module" src="{module}"></script>
                <body class="papers-v2" data-theme="base">
                <nav class="pv2-nav"><button id="menuToggle" hidden></button><div id="sectionLinks"></div></nav>
                <main class="pv2-app">""" + card +
                    '<div id="stockScroll"><table></table></div><div id="scrollHint"></div></main>').encode()
        elif self.path in files:
            mime, name = files[self.path]
            body = (RESOURCES / name).read_bytes()
        else:
            return super().do_GET()
        self.send_response(200)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def navigate(browser, origin, path):
    browser.command("WebDriver:Navigate", {"url": origin + path})


def check(browser, origin, reduced, server):
    browser.command("WebDriver:SetWindowRect", {"width": 1100, "height": 900})
    navigate(browser, origin, "/")
    seed_threshold(browser)
    navigate(browser, origin, "/card")
    wait_ready(browser)
    assert browser.script("return matchMedia('(prefers-reduced-motion: reduce)').matches;") == reduced
    assert browser.script("""
        const card = document.querySelector('.pv2-fact');
        return card.dataset.factKind === 'ordinary' && getComputedStyle(card, '::after').animationName === 'none';
    """)
    in_page(browser, """
        window.glints = [];
        document.querySelector('.pv2-fact').addEventListener('animationstart', event => {
            if (event.animationName === 'pv2-fact-golden-glint') window.glints.push(event.pseudoElement);
        });
        document.querySelector('[data-fact-next]').click();
    """)
    wait_ready(browser)
    browser.wait_for("""
        return document.querySelector('.pv2-fact').dataset.factKind === 'special' &&
            getComputedStyle(document.querySelector('.pv2-fact')).borderTopColor === 'rgb(177, 138, 72)';
    """)
    if not reduced:
        browser.wait_for("return window.glints.length === 2;")
        assert sorted(browser.script("return window.glints;")) == ["::after", "::before"]
        assert browser.script("""
            const card = document.querySelector('.pv2-fact');
            return ['::before', '::after'].every(pseudo => {
                const style = getComputedStyle(card, pseudo);
                return style.animationIterationCount === '1' && style.pointerEvents === 'none';
            });
        """)
    browser.wait_for("return !document.querySelector('[data-fact-celebrating]');")
    assert browser.script("""
        const card = document.querySelector('.pv2-fact');
        return getComputedStyle(card, '::after').animationName === 'none' &&
            performance.getEntriesByType('resource').filter(entry => entry.name.endsWith('.json')).length === 8;
    """)
    browser.script("document.querySelector('#about').click();")
    browser.wait_for("return document.querySelector('#dialog').open;")
    browser.escape()
    browser.wait_for("return document.activeElement.id === 'about';")
    before = snapshot(browser)
    if not reduced:
        server.ordinary_requested = Event()
        server.ordinary_gate = Event()
        try:
            browser.command("WebDriver:Refresh")
            assert server.ordinary_requested.wait(5), "The delayed ordinary collection was not requested"
            assert browser.script("""
                const card = document.querySelector('.pv2-fact');
                return card.dataset.factKind === 'loading' && !card.dataset.factId &&
                    document.querySelector('#factText').innerText.trim() ===
                        'Профессор подбирает интересный факт…' &&
                    getComputedStyle(card.querySelector('[data-fact-source]')).visibility === 'hidden';
            """)
        finally:
            server.ordinary_gate.set()
            server.ordinary_gate = None
    else:
        browser.command("WebDriver:Refresh")
    wait_ready(browser)
    assert browser.script("""
        const card = document.querySelector('.pv2-fact');
        return card.dataset.factKind === 'special' && !card.hasAttribute('data-fact-celebrating');
    """)
    assert snapshot(browser) == before
    if not reduced:
        print("PASS delayed startup shows only the placeholder before restoring the special fact", flush=True)
    if not reduced:
        for width in (320, 420):
            fits = browser.script("""
                const [width, done] = arguments;
                const frame = document.createElement('iframe');
                frame.style.cssText = 'position:fixed;inset:0;border:0;width:' + width + 'px;height:650px';
                frame.srcdoc = '<link rel="stylesheet" href="/papers.css"><body class="papers-v2">' +
                    document.querySelector('.pv2-fact').outerHTML + '</body>';
                frame.onload = () => {
                    const card = frame.contentDocument.querySelector('.pv2-fact');
                    const measure = () => JSON.stringify(card.getBoundingClientRect());
                    const before = measure();
                    card.setAttribute('data-fact-celebrating', '');
                    done(frame.contentWindow.innerWidth === width && measure() === before &&
                        card.getBoundingClientRect().right <= width);
                    frame.remove();
                };
                document.body.append(frame);
            """, width, asynchronous=True)
            assert fits, width
    print("PASS reduced motion and static border" if reduced else
          "PASS one glint, replay, biography, network budget and 320/420 CSS px", flush=True)


def check_hat(browser):
    assert browser.script("""
        const portrait = document.querySelector('.pv2-shakti-portrait');
        const hat = portrait.querySelector('.pv2-shakti-hat');
        const fact = document.querySelector('.pv2-fact');
        const text = document.querySelector('#factText');
        const sample = () => {
            const p = portrait.getBoundingClientRect();
            const h = hat.getBoundingClientRect();
            return [(h.x-p.x)/p.width, (h.y-p.y)/p.height, h.width/p.width, h.height/p.height];
        };
        if (getComputedStyle(hat).display !== 'none') return false;
        document.body.classList.add('ape-winter');
        text.textContent = 'Короткий факт.';
        const shortHeight = fact.getBoundingClientRect().height;
        const short = sample();
        text.textContent = ('Длинный многострочный факт о любимых животных. ').repeat(40);
        const longHeight = fact.getBoundingClientRect().height;
        const long = sample();
        return hat.offsetParent === portrait && longHeight > shortHeight && short[2] > 0 &&
            long.every((value, i) => Math.abs(value-short[i]) < 0.001);
    """), "Winter hat should stay fixed relative to the portrait as the fact grows"
    print("PASS winter hat on short and long cards, hidden in the ordinary theme", flush=True)


if __name__ == "__main__":
    with ThreadingHTTPServer(("127.0.0.1", 0), CardFixture) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            for reduced in (False, True):
                with tempfile.TemporaryDirectory(prefix="ape-shakti-glint-") as folder, firefox(
                    Path(folder), extra_preferences={"ui.prefersReducedMotion": int(reduced)}
                ) as browser:
                    origin = f"http://127.0.0.1:{server.server_port}"
                    check(browser, origin, reduced, server)
                    if not reduced:
                        check_hat(browser)
                        navigate(browser, origin, "/missing-card")
                        browser.wait_for("return document.querySelector('.pv2-fact').dataset.factKind === 'fallback';")
                        assert browser.script("""
                            return document.querySelector('.pv2-fact').dataset.factId === 'SHK-042' &&
                                document.querySelector('#factText').innerText.includes('третье веко');
                        """)
                        print("PASS unavailable card module reveals SHK-042", flush=True)
        finally:
            server.shutdown()
            thread.join()
