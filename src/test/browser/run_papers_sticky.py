"""Verify Papers filters on the synthetic MVC lab using local Chrome and Firefox."""
import argparse
from base64 import b64decode
from contextlib import closing
from http.client import HTTPConnection
import os
from pathlib import Path
from tempfile import TemporaryDirectory

from run_prices_scroll import chrome, chrome_login
from run_shared_navigation import click, firefox, login, viewport_fixture


VIEWPORTS = (
    (1200, 814, True), (390, 760, True),
    (600, 280, False), (560, 266, False), (320, 256, False), (390, 220, False),
    (320, 820, True), (390, 820, True), (1360, 820, True), (820, 390, True),
)
VIEWPORT_SCREENSHOTS = {(1200, 814), (390, 760), (600, 280), (560, 266), (320, 256), (390, 220)}
BOX = """
const panel = document.querySelector('.pv2-filters');
const bounds = panel.getBoundingClientRect();
return {width: innerWidth, height: innerHeight, panel: Math.ceil(bounds.height),
    sticky: getComputedStyle(panel).position === 'sticky', bottom: bounds.bottom,
    padding: parseFloat(getComputedStyle(document.documentElement).scrollPaddingBlockStart),
    overflow: document.documentElement.scrollWidth - document.documentElement.clientWidth};
"""
ROW_VISIBLE = """
const row = document.getElementById(location.hash.slice(1));
const cell = row?.cells[0];
if (!cell) return false;
const rect = cell.getBoundingClientRect();
return cell.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2));
"""
FOCUS_VISIBLE = """
const active = document.activeElement;
const bounds = active.getBoundingClientRect();
return active.matches('button, input, a, [tabindex]') &&
    active.contains(document.elementFromPoint(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2));
"""


def seed(browser, origin, password):
    login(browser, origin, "paper-lab", password)
    browser.command("WebDriver:Navigate", {"url": origin + "/papersMarksa"})
    result = browser.script("""
        const done = arguments[0];
        (async () => {
            const form = document.querySelector('#paperCreate form');
            const fields = new URLSearchParams(new FormData(form));
            for (let i = 1; i <= 28; i++) {
                fields.set('name', 'Бумага для проверки закрепления ' + i);
                fields.set('cell', 'Н-' + i);
                fields.set('density', '150');
                fields.set('officeid', '2');
                const response = await fetch(form.action, {method: 'POST', body: fields});
                if (response.status !== 201) return [i, response.status];
            }
            return [28, 201];
        })().then(done, error => done([String(error)]));
    """, asynchronous=True)
    assert result == [28, 201], result


def matrix(engine, open_page, js, wait, resize, press, screenshot=None):
    for width, height, sticky in VIEWPORTS:
        for winter in (0, 1):
            open_page(width, height, f"/papers?sort=3&winter={winter}")
            if sticky:
                wait("document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
            assert js("return document.body.classList.contains('ape-winter');") == bool(winter)
            js("window.scrollTo({top: 1000, behavior: 'instant'});")
            wait("scrollY > 600")
            if not sticky:
                wait("document.querySelector('.pv2-filters').getBoundingClientRect().bottom < 0")
            result = js(BOX)
            assert (result["width"], result["height"]) == (width, height), result
            assert result["sticky"] == sticky and result["overflow"] <= 0, result
            if sticky:
                assert abs(result["bottom"] - result["panel"]) <= 1, result
                assert result["padding"] >= result["panel"], result
                assert js("""
                    const selectors = ['#paperSearch', '#cellSearch', '[data-office-target="all"]'];
                    return selectors.every(selector => {
                        const field = document.querySelector(selector);
                        const box = field.getBoundingClientRect();
                        return field.contains(document.elementFromPoint(box.x + box.width/2, box.y + box.height/2));
                    });
                """)
            else:
                assert result["padding"] == 0 and result["bottom"] < 0, result
                assert js("""
                    return [...document.querySelectorAll('#stock tr:not([hidden])')].filter(row => {
                        const box = row.cells[0].getBoundingClientRect();
                        return row.contains(document.elementFromPoint(box.x+box.width/2, box.y+box.height/2));
                    }).length >= 2;
                """)
            if screenshot and winter == 1 and (width, height) in VIEWPORT_SCREENSHOTS:
                screenshot(f"papers-{width}x{height}-winter.png")
            js("""
                const rows = document.querySelectorAll('#stock tr[data-paper-id]');
                location.hash = rows[Math.floor(rows.length/2)].id;
            """)
            wait("Boolean(location.hash)")
            wait("Boolean((()=>{" + ROW_VISIBLE + "})())")
            if width <= 390:
                assert js("""
                    const table = document.querySelector('#stockScroll');
                    const pageX = scrollX;
                    table.scrollLeft = 100;
                    const moved = table.scrollLeft > 0;
                    table.scrollLeft = 0;
                    return moved && scrollX === pageX;
                """)
            js("document.querySelector('#paperSearch').focus();")
            press("Tab")
            assert js("return document.activeElement.id === 'cellSearch';") and js(FOCUS_VISIBLE)
            press("Shift+Tab")
            assert js("return document.activeElement.id === 'paperSearch';") and js(FOCUS_VISIBLE)
            print(engine, width, height, winter, result, flush=True)

    open_page(390, 760, "/papers?sort=3&winter=1")
    wait("document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
    js("""
        const search=document.querySelector('#paperSearch');
        search.value='мел 300';
        search.dispatchEvent(new Event('input',{bubbles:true}));
        const cell = document.querySelector('#cellSearch');
        cell.value = 'Б-01';
        cell.dispatchEvent(new Event('input',{bubbles:true}));
    """)
    resize(390, 220)
    wait("!document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
    resize(390, 760)
    wait("document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
    assert js("""
        const url = new URLSearchParams(location.search);
        return url.get('sort') === '3' && url.get('name') === 'мел 300' && url.get('cell') === 'Б-01' &&
            document.querySelector('#paperSearch').value === 'мел 300' &&
            document.querySelector('#cellSearch').value === 'Б-01';
    """)


def refocus_after_resize(engine, open_page, js, wait, resize):
    open_page(390, 340, "/papers?sort=3")
    js("""
        document.documentElement.style.overflowAnchor = 'none';
        const panel = document.querySelector('.pv2-filters');
        const table = document.querySelector('#stockScroll');
        const button = document.createElement('button');
        button.textContent = 'Проверка фокуса';
        document.querySelectorAll('#stock tr')[14].cells[1].prepend(button);
        table.scrollLeft = 48;
        button.focus({preventScroll: true});
        window.resizeProbe = {
            button, table, panel, left: table.scrollLeft,
            transitions: [],
            place(top) {
                window.scrollBy({top: button.getBoundingClientRect().top - top, behavior: 'instant'});
            }
        };
        new MutationObserver(records => records.forEach(record =>
            resizeProbe.transitions.push(record.oldValue === null)
        )).observe(panel, {attributes:true, attributeFilter:['data-sticky'], attributeOldValue:true});
        resizeProbe.place(60);
    """)
    assert js("return !resizeProbe.panel.hasAttribute('data-sticky') && resizeProbe.left > 0;")
    assert js(FOCUS_VISIBLE)
    resize(390, 760)
    wait("resizeProbe.panel.hasAttribute('data-sticky') && (()=>{" + FOCUS_VISIBLE + "})()")
    assert js("return resizeProbe.button.getBoundingClientRect().top >= resizeProbe.panel.getBoundingClientRect().bottom;")
    resize(390, 340)
    wait("!resizeProbe.panel.hasAttribute('data-sticky')")
    js("resizeProbe.place(310); window.visibleScroll = scrollY;")
    assert js(FOCUS_VISIBLE)
    resize(390, 760)
    wait("resizeProbe.panel.hasAttribute('data-sticky')")
    assert js("return scrollY === visibleScroll;")
    assert js(FOCUS_VISIBLE)
    panel_measured = ("Math.ceil(resizeProbe.panel.getBoundingClientRect().height) + 8 === "
                      "parseFloat(document.documentElement.style.getPropertyValue('--pv2-scroll-padding'))")
    js("resizeProbe.panel.style.paddingBlockEnd = '50px';")
    wait(panel_measured)
    assert js("return scrollY === visibleScroll;") and js(FOCUS_VISIBLE)
    js("resizeProbe.panel.style.paddingBlockEnd = '';")
    wait(panel_measured)
    js("""
        const panel = resizeProbe.panel;
        const oldHeight = panel.getBoundingClientRect().height;
        resizeProbe.place(oldHeight + 3);
        panel.style.paddingBlockEnd = '50px';
        // Compensate for normal-flow movement so the growing sticky panel covers the same button.
        resizeProbe.place(oldHeight + 3);
    """)
    wait("(()=>{" + FOCUS_VISIBLE + "})() && resizeProbe.button.getBoundingClientRect().top >= resizeProbe.panel.getBoundingClientRect().bottom")
    assert js("""
        return document.activeElement === resizeProbe.button &&
            resizeProbe.table.scrollLeft === resizeProbe.left &&
            JSON.stringify(resizeProbe.transitions) === '[true,false,true]';
    """)
    print(engine, "PASS sticky reactivation, growth, focus, scroll axes, stable mode", flush=True)


def preserve_position_after_resize(engine, open_page, js, wait, resize, press):
    open_page(390, 340, "/papers?sort=3")
    sticky = "document.querySelector('.pv2-filters').hasAttribute('data-sticky')"
    wait("!" + sticky + " && document.querySelector('#stockScroll').tabIndex === 0")
    js("""
        document.documentElement.style.overflowAnchor = 'none';
        document.querySelector('#cellSearch').focus();
    """)
    for _ in range(5):
        press("Tab")
        if js("return document.activeElement.id === 'stockScroll';"):
            break
    assert js("return document.activeElement.id === 'stockScroll';")
    js("""
        const table = document.querySelector('#stockScroll');
        // Keep the five page steps away from the bottom clamp at the taller viewport.
        const tbody = table.querySelector('tbody');
        for (const row of Array.from(tbody.rows).slice(0, 10)) {
            const extra = row.cloneNode(true);
            extra.removeAttribute('id');
            tbody.append(extra);
        }
    """)
    # Firefox does not dispatch scrollend for keyboard scrolling in this iframe fixture.
    for step in range(1, 6):
        start = js("window.keyTime = performance.now(); return scrollY;")
        press("PageDown")
        try:
            wait(f"scrollY - {start} > innerHeight * 0.8 && performance.now() - keyTime > 750")
        except RuntimeError as error:
            position = js("return [scrollY, document.activeElement.id];")
            raise AssertionError((engine, "PageDown", step, start, position)) from error
    js("window.keyTime = performance.now();")
    press("ArrowRight")
    wait("document.querySelector('#stockScroll').scrollLeft > 0 && performance.now() - keyTime > 750")
    assert js("return scrollY > innerHeight;")

    def snapshot():
        return js("""
            window.resizePosition = [document.activeElement, scrollX, scrollY,
                document.querySelector('#stockScroll').scrollLeft];
            return resizePosition.slice(1);
        """)

    def verify_position(category, mode, before):
        after = js("""
            return [document.activeElement === resizePosition[0], scrollX, scrollY,
                document.querySelector('#stockScroll').scrollLeft];
        """)
        assert after == [True, *before], (engine, category, mode, before, after)

    before = snapshot()
    resize(390, 760)
    wait(sticky)
    verify_position("#stockScroll", "reactivation after PageDown × 5 and ArrowRight", before)

    js("""
        const panel = document.querySelector('.pv2-filters');
        window.modeChanges = [];
        new MutationObserver(records => records.forEach(record =>
            modeChanges.push(record.oldValue === null)
        )).observe(panel, {attributes:true, attributeFilter:['data-sticky'], attributeOldValue:true});
    """)
    for selector in ("#stockScroll", "#paperSearch", "#cellSearch", "#about", "body"):
        assert js("""
            const target = document.querySelector(""" + repr(selector) + """);
            if (target === document.body) document.activeElement.blur();
            else target.focus({preventScroll:true});
            modeChanges.length = 0;
            return document.activeElement === target;
        """)
        before = snapshot()
        resize(390, 340)
        wait("!" + sticky)
        verify_position(selector, "disable", before)
        resize(390, 760)
        wait(sticky)
        verify_position(selector, "reactivate", before)
        js("""
            const panel = document.querySelector('.pv2-filters');
            window.oldPadding = document.documentElement.style.getPropertyValue('--pv2-scroll-padding');
            panel.style.paddingBlockEnd = '50px';
        """)
        wait("document.documentElement.style.getPropertyValue('--pv2-scroll-padding') !== oldPadding")
        assert js("return " + sticky + ";")
        verify_position(selector, "growth", before)
        js("document.querySelector('.pv2-filters').style.paddingBlockEnd = '';")
        wait("document.documentElement.style.getPropertyValue('--pv2-scroll-padding') === oldPadding")
        assert js("return JSON.stringify(modeChanges) === '[false,true]';")
        print(engine, "PASS preserved focus and scroll axes:", selector, flush=True)


def keyboard(engine, go, js, wait, press, click_element):
    go("/papersMarksa?sort=3")
    wait("document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
    js("""
        const rows = document.querySelectorAll('#stock tr[data-paper-id]');
        location.hash = rows[Math.floor(rows.length/2)].id;
    """)
    wait("Boolean((()=>{" + ROW_VISIBLE + "})())")
    anchor = js("return location.hash;")
    button = anchor + " [data-edit-paper]"
    restored = "!document.querySelector('#paperEditor').open && document.activeElement.matches(" + repr(button) + ")"

    def open_editor(label):
        click_element(button)
        try:
            wait("document.activeElement.id === 'paperDelta'")
        except RuntimeError as error:
            diagnostic = js("""
                const dialog = document.querySelector('#paperEditor');
                return {open:dialog.open, message:document.querySelector('#paperEditorMessage').textContent,
                    active:document.activeElement.id || document.activeElement.className};
            """)
            raise AssertionError((engine, label, diagnostic)) from error

    open_editor("before Escape")
    press("Escape")
    wait(restored)
    assert js(FOCUS_VISIBLE)
    for method in ("mouse", "Enter"):
        open_editor(method)
        js("""
            document.querySelector('.pv2-editor-metadata').open = true;
            const name = document.querySelector('#paperEditor [name=name]');
            name.value += ' проверка';
            name.dispatchEvent(new Event('input',{bubbles:true}));
            name.focus();
        """)
        if method == "mouse":
            click_element('#paperEditor button[type=submit]')
        else:
            press(method)
        wait(restored)
        assert js(FOCUS_VISIBLE)
        press("Tab")
        assert js(FOCUS_VISIBLE)
        press("Shift+Tab")
        assert js(FOCUS_VISIBLE)
        assert js("return document.activeElement.matches(':focus-visible');")
    assert js("return new URLSearchParams(location.search).get('sort') === '3';")
    print(engine, "PASS dialog close, mouse/Enter focus restoration, Tab and Shift+Tab", flush=True)

    go("/papersKrilova?sort=3")
    click_element("[data-paper-create]")
    js("""
        const form = document.querySelector('#paperCreate form');
        const fields = form.elements;
        fields.namedItem('name').value = 'Бумага другого филиала для проверки якоря';
        fields.namedItem('cell').value = 'М-004';
        fields.namedItem('officeid').value = '2';
        form.requestSubmit();
    """)
    wait("Boolean(document.querySelector('#paperOperationStatus a[href*=paper-row]'))")
    click_element("#paperOperationStatus a[href*=paper-row]")
    wait("document.readyState === 'complete' && location.pathname === '/papersMarksa' && Boolean(location.hash)")
    wait("Boolean((()=>{" + ROW_VISIBLE + "})())")
    assert js("return document.getElementById(location.hash.slice(1)).textContent.includes('Бумага другого филиала');")
    print(engine, "PASS created paper link opens its branch and exposes the row", flush=True)



def run_chrome(origin, password, screenshots):
    with TemporaryDirectory() as profile, chrome(Path(profile)) as browser:
        def resize(width, height):
            browser.command("Emulation.setDeviceMetricsOverride", width=width, height=height,
                            deviceScaleFactor=1, mobile=False)

        def open_page(width, height, path):
            resize(width, height)
            browser.navigate(origin + path)

        def capture(name):
            png = browser.command("Page.captureScreenshot", format="png")["data"]
            (screenshots / name).write_bytes(b64decode(png))

        def press(key):
            if key == "Shift+Tab":
                for event in ("keyDown", "keyUp"):
                    browser.command("Input.dispatchKeyEvent", type=event, key="Tab", code="Tab",
                                    modifiers=8, windowsVirtualKeyCode=9)
            elif key == "Enter":
                browser.command("Input.dispatchKeyEvent", type="keyDown", key="Enter", code="Enter",
                                windowsVirtualKeyCode=13, text="\r", unmodifiedText="\r")
                browser.command("Input.dispatchKeyEvent", type="keyUp", key="Enter", code="Enter",
                                windowsVirtualKeyCode=13)
            else:
                browser.key(key, {"Tab": 9, "Escape": 27, "PageDown": 34, "ArrowRight": 39}[key])

        js = lambda code: browser.evaluate("(()=>{" + code + "})()")
        matrix("Chrome", open_page, js, browser.wait, resize, press, capture if screenshots else None)
        refocus_after_resize("Chrome", open_page, js, browser.wait, resize)
        preserve_position_after_resize("Chrome", open_page, js, browser.wait, resize, press)
        open_page(390, 760, "/papers")
        browser.command("Emulation.setPageScaleFactor", pageScaleFactor=2.5)
        browser.wait("visualViewport.scale>2 && !document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
        browser.command("Emulation.setPageScaleFactor", pageScaleFactor=1)
        browser.wait("document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
        print("Chrome PASS visual viewport zoom", flush=True)
        resize(1200, 814)
        chrome_login(browser, origin, "paper-lab", password)
        keyboard("Chrome", lambda path: browser.navigate(origin + path), js, browser.wait, press, browser.click)


def run_firefox(port, origin, password):
    with TemporaryDirectory() as profile, firefox(Path(profile)) as browser, viewport_fixture(port) as proxy:
        def frame(width, height, path):
            browser.command("WebDriver:SwitchToFrame", {"id": None})
            browser.command("WebDriver:Navigate", {"url": proxy + "/__nav_frame"})
            browser.script("""
                const [width, height, path] = arguments;
                const frame = document.createElement('iframe');
                Object.assign(frame.style,{width:width+'px',height:height+'px',border:'0'});
                frame.src = path;
                document.body.append(frame);
            """, width, height, path)
            browser.command("WebDriver:SwitchToFrame", {"id": 0})
            wait("document.readyState === 'complete' && Boolean(document.querySelector('.pv2-filters'))")

        def resize(width, height):
            browser.command("WebDriver:SwitchToFrame", {"id": None})
            browser.script("""
                const frame = document.querySelector('iframe');
                frame.style.width = arguments[0]+'px';
                frame.style.height = arguments[1]+'px';
            """, width, height)
            browser.command("WebDriver:SwitchToFrame", {"id": 0})
            wait(f"innerWidth === {width} && innerHeight === {height}")

        def press(key):
            if key == "Shift+Tab":
                browser.command("WebDriver:PerformActions", {"actions": [{
                    "id": "keyboard", "type": "key", "actions": [
                        {"type": "keyDown", "value": "\ue008"}, {"type": "keyDown", "value": "\ue004"},
                        {"type": "keyUp", "value": "\ue004"}, {"type": "keyUp", "value": "\ue008"},
                    ],
                }]})
            else:
                browser.press_key({"Tab": "\ue004", "Enter": "\ue007", "Escape": "\ue00c",
                                   "PageDown": "\ue00f", "ArrowRight": "\ue014"}[key])

        wait = lambda expr: browser.wait_for("return " + expr + ";")
        browser.command("WebDriver:SetWindowRect", {"width": 1360, "height": 900})
        matrix("Firefox", frame, browser.script, wait, resize, press)
        refocus_after_resize("Firefox", frame, browser.script, wait, resize)
        preserve_position_after_resize("Firefox", frame, browser.script, wait, resize, press)
        frame(390, 420, "/papers")
        wait("document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
        browser.script("document.querySelector('.pv2-filters').style.zoom='1.5';")
        wait("!document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
        browser.script("document.querySelector('.pv2-filters').style.zoom='1';")
        wait("document.querySelector('.pv2-filters').hasAttribute('data-sticky')")
        print("Firefox PASS panel size change without viewport resize", flush=True)
        browser.command("WebDriver:SwitchToFrame", {"id": None})
        login(browser, origin, "paper-lab", password)
        keyboard("Firefox", lambda path: browser.command("WebDriver:Navigate", {"url": origin+path}),
                 browser.script, wait, press, lambda selector: click(browser, selector))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--screenshots", type=Path)
    args = parser.parse_args()
    if args.screenshots:
        args.screenshots.mkdir(parents=True, exist_ok=True)
    port = int(os.environ.get("PAPERS_EDITOR_LAB_PORT", "18084"))
    origin = f"http://127.0.0.1:{port}"
    with closing(HTTPConnection("127.0.0.1", port, timeout=5)) as server:
        server.request("GET", "/papers")
        assert server.getresponse().getheader("X-APE-Papers-Editor-Lab") == "synthetic"
    password = os.environ["PAPERS_EDITOR_LAB_PASSWORD"]
    with TemporaryDirectory(prefix="ape-sticky-seed-") as profile, firefox(Path(profile)) as browser:
        seed(browser, origin, password)
    run_chrome(origin, password, args.screenshots)
    run_firefox(port, origin, password)


if __name__ == "__main__":
    main()
