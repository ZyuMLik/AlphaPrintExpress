"""Exercise Papers v2 in Firefox against the synthetic editor lab on loopback."""

import argparse
import base64
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import time
from urllib.parse import urlencode
from urllib.request import urlopen


BASE = "http://127.0.0.1:" + str(int(os.environ.get("PAPERS_EDITOR_LAB_PORT", "18083")))
CATALOGUE = "/lab/papers-v2"
FILTERED = CATALOGUE + "?" + urlencode({"officeId": 2, "name": "мел 300", "cell": "Б"})
SCENARIOS = Path(__file__).resolve().parents[1] / "js/papersV2Editor.browser.js"
CATALOGUE_SCENARIOS = SCENARIOS.with_name("papersV2Catalogue.browser.js")
OPERATION_SCENARIOS = SCENARIOS.with_name("papersV2Operations.browser.js")


class Firefox:
    def __init__(self, stream):
        self.stream = stream
        self.serial = 0
        self.receive()
        self.command("WebDriver:NewSession", {"capabilities": {"alwaysMatch": {}}})

    def receive(self):
        size = bytearray()
        while (byte := self.stream.read(1)) != b":":
            if not byte:
                raise RuntimeError("Firefox disconnected")
            size.extend(byte)
        return json.loads(self.stream.read(int(size)))

    def command(self, name, params=None):
        self.serial += 1
        message = json.dumps([0, self.serial, name, params or {}]).encode()
        self.stream.write(str(len(message)).encode() + b":" + message)
        self.stream.flush()
        _, serial, error, result = self.receive()
        if serial != self.serial or error:
            raise RuntimeError(f"Firefox command failed: {name} ({error and error.get('error')})")
        return result

    def navigate(self, path):
        self.command("WebDriver:Navigate", {"url": BASE + path})

    def script(self, source, *args, asynchronous=False):
        method = "ExecuteAsyncScript" if asynchronous else "ExecuteScript"
        return self.command("WebDriver:" + method, {
            "script": source, "args": args, "newSandbox": False, "sandbox": None,
        })["value"]

    def login(self, username="paper-lab", ready="#paperEditor"):
        self.navigate("/login")
        self.script("""
            document.querySelector('[name=username]').value = arguments[0];
            document.querySelector('[name=password]').value = arguments[1];
            document.querySelector('form').submit();
        """, username, os.environ["PAPERS_EDITOR_LAB_PASSWORD"])
        self.wait_for(f"return !!document.querySelector({json.dumps(ready)});")

    def wait_for(self, source, attempts=100):
        for _ in range(attempts):
            if self.script(source):
                return
            time.sleep(.05)
        raise RuntimeError("Expected browser state was not reached")

    def press_key(self, key):
        self.command("WebDriver:PerformActions", {"actions": [{
            "type": "key", "id": "keyboard", "actions": [
                {"type": "keyDown", "value": key},
                {"type": "keyUp", "value": key},
            ],
        }]})

    def escape(self):
        self.press_key("\ue00c")

    def screenshot(self, path, selector):
        element = self.command("WebDriver:FindElement", {
            "using": "css selector", "value": selector,
        })["value"]
        image = self.command("WebDriver:TakeScreenshot", {
            "id": next(iter(element.values())), "full": False,
        })["value"]
        path.write_bytes(base64.b64decode(image))

    def screenshot_frame(self, path):
        self.command("WebDriver:SwitchToFrame", {"id": None})
        self.screenshot(path, "iframe")
        self.command("WebDriver:SwitchToFrame", {"id": 0})

    def run(self, phase, scenarios=SCENARIOS):
        # Inject into the page realm so the scenario can observe fetch from the real editor.
        source = "(" + scenarios.read_text(encoding="utf-8") + ")"
        result = self.script("""
            const [scenario, phase, done] = arguments;
            const test = document.createElement('script');
            const event = 'ape-editor-test-finished';
            window.addEventListener(event, ({detail}) => done(JSON.parse(detail)), {once: true});
            test.textContent = '(' + scenario + ')(' + JSON.stringify({phase}) + ').then(' +
                'checks => window.dispatchEvent(new CustomEvent(' + JSON.stringify(event) +
                ', {detail: JSON.stringify({checks})})), ' +
                'error => window.dispatchEvent(new CustomEvent(' + JSON.stringify(event) +
                ', {detail: JSON.stringify({error: error.message})})));';
            document.head.append(test);
        """, source, phase, asynchronous=True)
        if "error" in result:
            raise AssertionError(phase + " — " + result["error"])
        for check in result["checks"]:
            print("OK", check, flush=True)


def check_server_search_without_scripts(browser):
    assert browser.script("""
        const done = arguments[arguments.length - 1];
        fetch(location.href).then(response => response.text()).then(html => {
            const frame = document.createElement('iframe');
            frame.setAttribute('sandbox', 'allow-same-origin');
            frame.srcdoc = html;
            frame.onload = () => {
                const page = frame.contentDocument;
                const form = page.querySelector('[data-live-search]');
                done(form.method === 'get' && new URL(form.action).pathname === location.pathname &&
                    form.elements.name.type === 'search' && form.elements.cell.type === 'search' &&
                    form.querySelector('.pv2-search-submit').type === 'submit' &&
                    [...form.querySelectorAll('[data-clear-search]')].every(button => button.hidden) &&
                    [...page.querySelectorAll('#stock tr:not([hidden])')].map(row => row.dataset.paperId).join() === '21');
                frame.remove();
            };
            document.body.append(frame);
        });
    """, asynchronous=True), "Server search fallback is missing"
    print("OK серверный GET-поиск и скрытые крестики при отключённых скриптах", flush=True)


def check_search_clear(browser):
    browser.navigate(FILTERED + "&sort=4")
    browser.wait_for("return !document.querySelector('[data-clear-search=name]').hidden;")
    browser.script("""
        window.searchClearSameDocument = true;
        document.querySelector('[data-sort=sheets] button').click();
    """)
    button = browser.command("WebDriver:FindElement", {
        "using": "css selector", "value": '[data-clear-search="name"]',
    })["value"]
    browser.command("WebDriver:ElementClick", {"id": next(iter(button.values()))})
    assert browser.script("""
        const params = new URLSearchParams(location.search);
        const name = document.querySelector('#paperSearch');
        const cell = document.querySelector('#cellSearch');
        return window.searchClearSameDocument && document.activeElement === name && name.value === '' &&
            cell.value === 'Б' && !params.has('name') && params.get('cell') === 'Б' &&
            params.get('officeId') === '2' && params.get('sort') === '4' &&
            document.querySelector('[data-clear-search=name]').hidden &&
            !document.querySelector('[data-clear-search=cell]').hidden &&
            [...document.querySelectorAll('#stock tr:not([hidden])')].map(row => row.dataset.paperId).join() === '24,21,23';
    """)
    browser.script("""
        const name = document.querySelector('#paperSearch');
        name.value = 'мел 300';
        name.dispatchEvent(new Event('input', {bubbles: true}));
        document.querySelector('#cellSearch').focus();
    """)
    browser.press_key("\ue004")
    browser.wait_for("return document.activeElement.dataset.clearSearch === 'cell';")
    browser.press_key("\ue007")
    assert browser.script("""
        const params = new URLSearchParams(location.search);
        const cell = document.querySelector('#cellSearch');
        return window.searchClearSameDocument && document.activeElement === cell && cell.value === '' &&
            document.querySelector('#paperSearch').value === 'мел 300' &&
            !params.has('cell') && params.get('name') === 'мел 300' &&
            params.get('officeId') === '2' && params.get('sort') === '4' &&
            document.querySelector('[data-sort=sheets]').getAttribute('aria-sort') === 'ascending' &&
            document.querySelector('[data-clear-search=cell]').hidden &&
            [...document.querySelectorAll('#stock tr:not([hidden])')].map(row => row.dataset.paperId).join() === '21';
    """)
    print("OK очистка поисков кликом и с клавиатуры, фокус, таблица и URL без перезагрузки", flush=True)


def check_mvc_routes(browser):
    for path, ids in {"/": "24,23,22,21,12,11", "/papers": "24,23,22,21,12,11",
                      "/papersKrilova": "22,12,11", "/papersMarksa": "24,23,21"}.items():
        browser.navigate(path)
        assert browser.script("""
            return [...document.querySelectorAll('#stock tr:not([hidden])')]
                .map(row => row.dataset.paperId).join() === arguments[0] &&
                !document.querySelector('a[href*="/lab/papers-v2"], .pv2-notice') &&
                !!document.querySelector('[data-catalogue-refresh]:not([hidden])');
        """, ids), path
    browser.navigate("/searchPapers?name=100&sort=0")
    assert browser.script("""
        const field = document.querySelector('#paperSearch');
        const result = () => [...document.querySelectorAll('#stock tr:not([hidden])')]
            .map(row => row.dataset.paperId).join();
        if (result() !== '' || !document.querySelector('.pv2-tab[href*="searchMode=legacy"]')) return false;
        field.dispatchEvent(new Event('input'));
        return result() === '24,11' && new URLSearchParams(location.search).get('searchMode') === 'v2';
    """), "Old bookmark and new density search must stay distinct"
    browser.command("WebDriver:Refresh")
    browser.wait_for("return [...document.querySelectorAll('#stock tr:not([hidden])')].length === 2;")
    interval = browser.script("return Number(document.querySelector('[data-catalogue-url]').dataset.catalogueInterval);")
    if interval <= 5000:
        browser.wait_for("return !document.querySelector('[data-catalogue-updated]').hidden;", attempts=160)
        print("OK автоматическая синхронизация рабочего каталога без нажатия кнопки", flush=True)
    browser.script("document.querySelector('#about').click();")
    browser.wait_for("return document.querySelector('#dialog').open;")
    browser.escape()
    browser.wait_for("return !document.querySelector('#dialog').open;")
    print("OK рабочие MVC-маршруты, два филиала, старый URL поиска, восстановление V2 и модальное окно Шакти", flush=True)


def check_search_clear_layout(browser, width, screenshots):
    browser.script("document.querySelector('iframe').style.width = arguments[0] + 'px';", width)
    browser.command("WebDriver:SwitchToFrame", {"id": 0})
    browser.wait_for(f"return innerWidth === {width};")
    assert browser.script("""
        const controls = Array.from(document.querySelectorAll('[data-clear-search]'));
        return controls.length === 2 && controls.every(button => {
            const field = document.getElementById(button.getAttribute('aria-controls'));
            field.value = 'Длинный поисковый запрос'.repeat(6);
            field.dispatchEvent(new Event('input', {bubbles: true}));
            const input = field.getBoundingClientRect();
            const cross = button.getBoundingClientRect();
            const wrapper = button.parentElement.getBoundingClientRect();
            return field.type === 'text' && field.getAttribute('role') === 'searchbox' &&
                button.type === 'button' && button.getAttribute('aria-label').startsWith('Очистить поиск') &&
                !button.hidden && input.right <= cross.left && cross.right <= wrapper.right &&
                cross.top >= wrapper.top && cross.bottom <= wrapper.bottom &&
                button.contains(document.elementFromPoint(cross.x + cross.width / 2, cross.y + cross.height / 2));
        });
    """)
    if screenshots:
        browser.script("""
            for (const [id, value] of [['paperSearch', 'мел 300'], ['cellSearch', 'Б-01']]) {
                const field = document.getElementById(id);
                field.value = value;
                field.dispatchEvent(new Event('input', {bubbles: true}));
            }
        """)
        browser.screenshot_frame(screenshots / f"search-clear-{width}.png")
    browser.command("WebDriver:SwitchToFrame", {"id": None})
    print(f"OK {width}px, крестики внутри полей и не перекрывают длинный текст", flush=True)


def check_catalogue_indicator(browser, width, screenshots):
    height = 650 if width == 1440 else 780
    browser.script("""
        const frame = document.querySelector('iframe');
        frame.style.width = arguments[0] + 'px';
        frame.style.height = arguments[1] + 'px';
    """, width, height)
    browser.command("WebDriver:SwitchToFrame", {"id": 0})
    browser.wait_for(f"return innerWidth === {width} && innerHeight === {height};")
    browser.script("""
        const done = arguments[arguments.length - 1];
        requestAnimationFrame(() => requestAnimationFrame(() => done(true)));
    """, asynchronous=True)
    before = browser.script("""
        const search = document.querySelector('#paperSearch');
        for (const input of [search, document.querySelector('#cellSearch')]) {
            input.value = '';
            input.dispatchEvent(new Event('input', {bubbles: true}));
        }
        const table = document.querySelector('#stockScroll');
        table.scrollLeft = 80;
        window.scrollTo(0, 55);
        search.focus({preventScroll: true});
        document.querySelector('[data-catalogue-refresh]').click();
        return [table.scrollLeft, window.scrollY];
    """)
    browser.wait_for("return !document.querySelector('[data-catalogue-refresh]').hasAttribute('aria-disabled') && "
                     "!document.querySelector('[data-catalogue-updated]').hidden;")
    after = browser.script("""
        const table = document.querySelector('#stockScroll');
        return [table.scrollLeft, window.scrollY, document.activeElement.id];
    """)
    assert after == [*before, "paperSearch"], (before, after)
    assert before[1] > 0, before
    if width == 390:
        assert before[0] > 0, before
    if screenshots:
        browser.script("document.querySelector('#stockScroll').scrollLeft = 0; window.scrollTo(0, 0);")
        browser.screenshot_frame(screenshots / f"catalogue-sync-{width}.png")
    browser.command("WebDriver:SwitchToFrame", {"id": None})
    browser.script("document.querySelector('iframe').style.height = '780px';")
    print(f"OK {width}px, ручное обновление, время, прокрутка и фокус", flush=True)


def check_layout(browser, width, screenshots):
    browser.script("""
        const frame = document.querySelector('iframe');
        frame.style.width = arguments[0] + 'px';
        frame.style.height = '780px';
    """, width)
    browser.command("WebDriver:SwitchToFrame", {"id": 0})
    browser.wait_for(f"return innerWidth === {width};")
    browser.wait_for("""
        const image = document.querySelector('.pv2-editor-shakti img');
        return image.complete && image.naturalWidth > 0;
    """)
    browser.script("document.querySelector('[data-paper-id=\"21\"] button').click();")
    browser.wait_for("return document.activeElement.id === 'paperDelta';")
    geometry = browser.script("""
        const dialog = document.querySelector('#paperEditor');
        const bounds = dialog.getBoundingClientRect();
        const panel = dialog.querySelector('.pv2-editor-panel');
        const panelBounds = panel.getBoundingClientRect();
        const stock = panel.querySelector('.pv2-editor-stock').getBoundingClientRect();
        const deltaInput = dialog.querySelector('#paperDelta');
        const delta = deltaInput.getBoundingClientRect();
        const saveButton = dialog.querySelector('[type=submit]');
        const save = saveButton.getBoundingClientRect();
        const title = dialog.querySelector('h2').getBoundingClientRect();
        const close = dialog.querySelector('.pv2-editor-close');
        const shakti = dialog.querySelector('.pv2-editor-shakti');
        const portrait = shakti.querySelector('img').getBoundingClientRect();
        const remark = shakti.querySelector('p');
        const remarkBounds = remark.getBoundingClientRect();
        const remarkStyle = getComputedStyle(remark);
        const marks = ['::before', '::after'].map(mark => getComputedStyle(remark, mark));
        const backdrop = getComputedStyle(dialog, '::backdrop');
        const phrase = remark.textContent;
        const fitsLongRemarks = ['Сейчас проверим твою математику.', 'Запасы сами себя не посчитают.',
            'Главное — без лишних списаний.'].every(text => {
            remark.textContent = text;
            return remark.clientHeight <= 3 * parseFloat(remarkStyle.lineHeight) + 1 &&
                remark.getBoundingClientRect().bottom <= panelBounds.top;
        });
        remark.textContent = phrase;
        shakti.hidden = true;
        const undecoratedHeight = panel.getBoundingClientRect().height;
        shakti.hidden = false;
        const canClick = element => {
            const box = element.getBoundingClientRect();
            return document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2) === element;
        };
        return {width: panelBounds.width, height: panelBounds.height, undecoratedHeight,
            fits: bounds.left >= 0 && bounds.right <= innerWidth && bounds.bottom <= innerHeight &&
                panel.scrollWidth <= panel.clientWidth,
            deltaWidth: delta.width, deltaHeight: delta.height,
            aligned: delta.left > stock.left && delta.right <= stock.right && save.left === stock.left,
            clickable: [deltaInput, close, saveButton].every(canClick),
            pageCovered: document.documentElement.clientWidth === innerWidth,
            decoration: !shakti.hidden && shakti.getAttribute('aria-hidden') === 'true' &&
                getComputedStyle(shakti).pointerEvents === 'none' &&
                portrait.left >= 0 && portrait.right <= innerWidth && portrait.top >= 0 &&
                portrait.bottom > panelBounds.top &&
                portrait.bottom < Math.min(title.top, close.getBoundingClientRect().top) &&
                backdrop.backgroundImage === 'none' && backdrop.backgroundColor === 'rgba(10, 29, 65, 0.75)' &&
                (innerWidth === 320 ? remarkStyle.display === 'none' :
                    remarkStyle.display !== 'none' && remarkStyle.backgroundColor === 'rgba(0, 0, 0, 0)' &&
                    remarkStyle.fontFamily.replaceAll('"', '').startsWith('Trebuchet MS, Calibri, Carlito, Noto Sans') &&
                    remarkStyle.fontFamily !== getComputedStyle(dialog.querySelector('h2')).fontFamily &&
                    marks.every(mark => mark.content === '""' && mark.borderBlockEndStyle === 'solid' &&
                        parseFloat(mark.borderBlockEndWidth) > 0 && mark.pointerEvents === 'none') &&
                    remarkBounds.left >= 0 && remarkBounds.right <= innerWidth &&
                    remarkBounds.bottom <= panelBounds.top && fitsLongRemarks),
            phrase,
            headers: Array.from(document.querySelectorAll('#stockScroll th'), th => getComputedStyle(th).textAlign)};
    """)
    assert geometry["fits"] and geometry["aligned"] and geometry["decoration"] and geometry["phrase"], geometry
    assert geometry["pageCovered"], geometry
    assert geometry["clickable"] and geometry["height"] == geometry["undecoratedHeight"], geometry
    assert 350 <= geometry["height"] <= 365 if width > 320 else geometry["height"] <= 440
    assert 110 <= geometry["deltaWidth"] <= 120 and geometry["deltaHeight"] < 40, geometry
    assert round(geometry["width"]) == min(424, width - 50), geometry
    assert geometry["headers"] == ["center", "left", "center", "center", "center", "center"]
    if screenshots:
        browser.screenshot_frame(screenshots / f"editor-{width}.png")

    browser.escape()
    browser.wait_for("return !document.querySelector('#paperEditor').open;")
    browser.wait_for('return !!document.activeElement.closest(\'[data-paper-id="21"]\');')
    print(f"OK {width}px, окно {geometry['width']:.0f}×{geometry['height']:.0f}px, "
          f"поле {geometry['deltaWidth']:.0f}×{geometry['deltaHeight']:.0f}px, «{geometry['phrase']}», Escape и возврат фокуса",
          flush=True)

    if width == 390:
        browser.script("document.querySelector('[data-paper-id=\"21\"] button').click();")
        browser.wait_for("return document.activeElement.id === 'paperDelta';")
        assert browser.script("return document.querySelector('.pv2-editor-shakti p').textContent;") != geometry["phrase"]
        field = browser.command("WebDriver:FindElement", {
            "using": "css selector", "value": "#paperDelta",
        })["value"]
        browser.command("WebDriver:ElementSendKeys", {"id": next(iter(field.values())), "text": "+2"})
        assert browser.script("return !document.querySelector('#paperEditor [type=submit]').disabled;")
        browser.escape()
        browser.wait_for("return document.querySelector('#paperEditor').open && "
                         "!document.querySelector('[data-editor-close-warning]').hidden;")
        browser.escape()
        browser.wait_for("return document.querySelector('[data-editor-close-warning]').hidden;")
        assert browser.script("""
            return document.querySelector('#paperEditor').open && document.activeElement.id === 'paperDelta' &&
                document.activeElement.value === '+2';
        """), "Escape must return focus to the draft field"
        browser.script("""
            const delta = document.querySelector('#paperDelta');
            delta.value = '';
            delta.dispatchEvent(new Event('input', {bubbles: true}));
        """)
        browser.script("document.querySelector('.pv2-editor-metadata').open = true;")
        if screenshots:
            browser.screenshot_frame(screenshots / "editor-390-expanded.png")
        browser.command("WebDriver:SwitchToFrame", {"id": None})
        browser.script("document.querySelector('iframe').style.height = '440px';")
        browser.command("WebDriver:SwitchToFrame", {"id": 0})
        browser.wait_for("return innerHeight === 440;")
        assert browser.script("""
            const panel = document.querySelector('.pv2-editor-panel');
            const title = panel.querySelector('h2');
            title.textContent = 'Дизайнерская бумага ' + 'сверхдлинноеназвание'.repeat(9);
            panel.scrollTop = panel.scrollHeight;
            const save = panel.querySelector('[type=submit]');
            const bounds = save.getBoundingClientRect();
            return title.scrollWidth <= title.clientWidth && panel.scrollWidth <= panel.clientWidth &&
                panel.scrollHeight > panel.clientHeight && panel.scrollTop > 0 &&
                bounds.bottom <= panel.getBoundingClientRect().bottom &&
                document.elementFromPoint(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2) === save;
        """)
        browser.command("WebDriver:SwitchToFrame", {"id": None})
        browser.script("document.querySelector('iframe').style.width = '320px';")
        browser.command("WebDriver:SwitchToFrame", {"id": 0})
        browser.wait_for("return innerWidth === 320;")
        assert browser.script("""
            const shakti = document.querySelector('.pv2-editor-shakti');
            const panel = document.querySelector('.pv2-editor-panel');
            return getComputedStyle(shakti.querySelector('p')).display === 'none' &&
                shakti.querySelector('img').getBoundingClientRect().width > 0 &&
                panel.scrollWidth <= panel.clientWidth;
        """)
        browser.script("document.querySelector('.pv2-editor-close').click();")
        browser.wait_for("return !document.querySelector('#paperEditor').open;")
        print("OK длинное название, прокрутка характеристик, Escape с черновиком и скрытая реплика на 320px", flush=True)

    browser.command("WebDriver:SwitchToFrame", {"id": None})


def load_operations_frame(browser, sync_interval=None):
    browser.navigate("/papersMarksa")
    browser.script("""
        const [interval, done] = arguments;
        fetch(location.href).then(response => response.text()).then(html => {
            const frame = document.createElement('iframe');
            frame.srcdoc = interval ?
                html.replace(/data-catalogue-interval="[0-9]+"/, 'data-catalogue-interval="' + interval + '"') : html;
            frame.style = 'position:fixed; inset:0; width:390px; height:720px; border:0';
            frame.onload = () => done(true);
            document.body.replaceChildren(frame);
        });
    """, sync_interval, asynchronous=True)


def check_stock_toolbar(browser, screenshots):
    load_operations_frame(browser, sync_interval=300000)
    button_bounds = """
        const {x, y, width, height} = document.querySelector('[data-catalogue-refresh]').getBoundingClientRect();
        const toolbar = document.querySelector('.pv2-stock-toolbar').getBoundingClientRect();
        return [x - toolbar.x, y - toolbar.y, width, height];
    """
    def assert_button_bounds(width, phase, baseline):
        actual = browser.script(button_bounds)
        # Relative y subtracts two DOMRects. Firefox differed by 0.00003052 CSS px.
        # Keep x and both dimensions exact and allow less than 1/10000 CSS px on y.
        assert (actual[0] == baseline[0] and actual[2:] == baseline[2:] and
                abs(actual[1] - baseline[1]) < 0.0001), (width, phase, baseline, actual)

    for width in (390, 1440):
        browser.script("document.querySelector('iframe').style.width = arguments[0] + 'px';", width)
        browser.command("WebDriver:SwitchToFrame", {"id": 0})
        browser.wait_for(f"return innerWidth === {width};")
        if width == 390:
            browser.script("""
                const test = document.createElement('script');
                test.textContent = `
                    (() => {
                        const fetchNormally = window.fetch.bind(window);
                        let armed = false;
                        document.addEventListener('test:arm-refresh-error', () => { armed = true; });
                        window.fetch = (url, options) => {
                            if (!armed || new URL(url, document.baseURI).pathname !== '/api/papers') {
                                return fetchNormally(url, options);
                            }
                            armed = false;
                            return new Promise(resolve => {
                                document.addEventListener('test:complete-refresh-error',
                                    () => resolve(new Response(null, {status: 500})), {once: true});
                            });
                        };
                    })();
                `;
                document.head.append(test);
            """)
        previous = browser.script("""
            document.querySelector('.pv2-stock-toolbar').scrollIntoView({block: 'center'});
            document.querySelector('[data-catalogue-refresh]').focus({preventScroll: true});
            return document.querySelector('[data-catalogue-updated]').dateTime;
        """)
        baseline = browser.script(button_bounds)
        browser.press_key("\ue007")
        browser.wait_for("return document.querySelector('[data-catalogue-updated]').dateTime !== " +
                         json.dumps(previous) + ";")
        assert browser.script("""
            const toolbar = document.querySelector('.pv2-stock-toolbar').getBoundingClientRect();
            const actions = document.querySelector('.pv2-stock-actions').getBoundingClientRect();
            const sync = document.querySelector('.pv2-catalogue-sync').getBoundingClientRect();
            const time = document.querySelector('[data-catalogue-updated]');
            const button = document.activeElement.getBoundingClientRect();
            const sameLine = actions.top < sync.bottom && sync.top < actions.bottom;
            return sameLine === (innerWidth === 1440) &&
                [actions, sync].every(group => group.left >= toolbar.left && group.right <= toolbar.right) &&
                /^Обновлено в [0-9]{2}:[0-9]{2}$/.test(time.textContent) &&
                time.getBoundingClientRect().right <= button.left && Math.abs(button.right - sync.right) < 1 &&
                document.activeElement.matches('[data-catalogue-refresh]');
        """), width
        assert_button_bounds(width, "success", baseline)
        if screenshots:
            browser.screenshot_frame(screenshots / f"stock-toolbar-{width}.png")

        browser.script("document.dispatchEvent(new Event('test:arm-refresh-error'));")
        browser.press_key("\ue007")
        browser.wait_for("""
            return document.querySelector('[data-catalogue-refresh]').hasAttribute('aria-disabled') &&
                getComputedStyle(document.querySelector('[data-catalogue-progress]')).visibility === 'visible' &&
                getComputedStyle(document.querySelector('[data-catalogue-updated]')).visibility === 'hidden' &&
                document.querySelector('[data-catalogue-message]').textContent.includes('Обновляем');
        """)
        assert_button_bounds(width, "loading", baseline)
        if screenshots:
            browser.screenshot_frame(screenshots / f"stock-toolbar-loading-{width}.png")

        browser.script("document.dispatchEvent(new Event('test:complete-refresh-error'));")
        browser.wait_for("""
            const message = document.querySelector('[data-catalogue-message]');
            const toolbar = document.querySelector('.pv2-stock-toolbar');
            return message.textContent.includes('Сервер не смог выполнить запрос. Обновите каталог вручную.') &&
                !toolbar.contains(message) && message.getBoundingClientRect().top >= toolbar.getBoundingClientRect().bottom &&
                getComputedStyle(document.querySelector('[data-catalogue-updated]')).visibility === 'visible';
        """)
        assert_button_bounds(width, "error", baseline)
        if screenshots:
            browser.screenshot_frame(screenshots / f"stock-toolbar-error-{width}.png")

        browser.press_key("\ue007")
        browser.wait_for("return !document.querySelector('[data-catalogue-message]').textContent;")
        assert_button_bounds(width, "recovered", baseline)
        browser.command("WebDriver:SwitchToFrame", {"id": None})
        print(f"OK {width}px, положение и размер кнопки при успехе, загрузке, ошибке и повторном обновлении", flush=True)


def check_operation_layout(browser, dialog, opener, ready, screenshot_name, screenshots):
    load_operations_frame(browser)
    for width in (390, 900, 1440):
        browser.script("document.querySelector('iframe').style.width = arguments[0] + 'px';", width)
        browser.command("WebDriver:SwitchToFrame", {"id": 0})
        browser.wait_for(f"return innerWidth === {width};")
        if dialog == "#paperDelete":
            browser.script("""
                const trigger = document.querySelector(arguments[0]);
                trigger.scrollIntoView({block: 'center'});
                trigger.focus({preventScroll: true});
            """, opener)
            browser.press_key("\ue007")
            browser.wait_for("return document.activeElement.matches('[data-paper-delete]');")
            browser.wait_for("""
                const menu = document.querySelector('[data-paper-menu]:popover-open');
                if (!menu) return false;
                const bounds = menu.getBoundingClientRect();
                const button = menu.previousElementSibling;
                const trigger = button.getBoundingClientRect();
                const name = button.parentElement.querySelector('span').getBoundingClientRect();
                const center = (trigger.top + trigger.bottom) / 2;
                return bounds.left >= -1 && bounds.right <= innerWidth + 1 &&
                    trigger.left >= name.right - 1 && center >= name.top - 1 && center <= name.bottom + 1 &&
                    (Math.abs(bounds.top - trigger.bottom) <= 7 || Math.abs(bounds.bottom - trigger.top) <= 7);
            """)
            if screenshots and width in (390, 1440):
                browser.screenshot_frame(screenshots / f"stock-row-menu-{width}.png")
            browser.escape()
            browser.wait_for("return !document.querySelector('[data-paper-menu]:popover-open') && "
                             "document.activeElement.matches('[data-paper-menu-toggle]');")
            browser.press_key("\ue00d")
            browser.wait_for("return document.activeElement.matches('[data-paper-delete]');")
            browser.press_key("\ue007")
        else:
            browser.script("document.querySelector(arguments[0]).focus();", opener)
            browser.press_key("\ue007")
        browser.wait_for(ready)
        geometry = browser.script("""
            const dialog = document.querySelector(arguments[0]);
            const rect = dialog.getBoundingClientRect();
            const scroll = dialog.querySelector('.pv2-journal-scroll');
            const button = dialog.querySelector('[data-operation-close]');
            const close = button.getBoundingClientRect();
            const danger = dialog.querySelector('.pv2-operation-danger');
            const primary = dialog.querySelector('.pv2-operation-primary');
            const actionStyle = danger ? getComputedStyle(danger).color === 'rgb(255, 255, 255)' :
                !primary || getComputedStyle(primary).backgroundImage !== 'none';
            let journalScroll = true;
            if (scroll && innerWidth === 390) {
                scroll.scrollLeft = 120;
                journalScroll = scroll.scrollLeft > 0;
                scroll.scrollLeft = 0;
            }
            const page = document.documentElement;
            return {fits: dialog.open && rect.left >= 0 && rect.right <= innerWidth && rect.bottom <= innerHeight,
                dialogWidths: [dialog.scrollWidth, dialog.clientWidth], pageWidths: [page.scrollWidth, page.clientWidth],
                canClose: button.contains(document.elementFromPoint(close.x + close.width / 2, close.y + close.height / 2)),
                journalScroll, actionStyle};
        """, dialog)
        if screenshots:
            browser.screenshot_frame(screenshots / f"{screenshot_name}-{width}.png")
        assert geometry["fits"] and geometry["canClose"] and geometry["journalScroll"] and geometry["actionStyle"] and all(
            widths[0] <= widths[1] for widths in (geometry["dialogWidths"], geometry["pageWidths"])
        ), (dialog, width, geometry)
        browser.escape()
        browser.wait_for(f"return !document.querySelector({json.dumps(dialog)}).open;")
        browser.wait_for(f"return document.activeElement.matches({json.dumps(opener)});")
        browser.command("WebDriver:SwitchToFrame", {"id": None})
        print(f"OK {width}px, {screenshot_name}, прокрутка внутри окна, Escape и возврат фокуса", flush=True)


def check_catalogue_operations(browser, screenshots):
    browser.navigate("/papersMarksa?" + urlencode({"name": "проверка", "cell": "Z-", "sort": "2"}))
    browser.run("create", OPERATION_SCENARIOS)
    browser.run("journal", OPERATION_SCENARIOS)
    browser.navigate("/api/paperLogs?view=page")
    assert browser.script("""
        return document.querySelector('h1')?.textContent === 'Журнал операций' &&
            document.querySelector('table')?.textContent.includes('Проверка 4В матовая') &&
            !document.querySelector('script');
    """)
    print("OK HTML-страница журнала без JavaScript", flush=True)
    check_stock_toolbar(browser, screenshots)
    check_operation_layout(browser, "#paperCreate", "[data-paper-create]",
                           "return document.querySelector('#paperCreate').open;", "add-paper", screenshots)
    check_operation_layout(browser, "#paperJournal", "[data-paper-journal]",
                           "return !document.querySelector('[data-journal-results]').hidden;", "paper-journal", screenshots)
    browser.navigate("/papersMarksa")
    browser.script("document.querySelector('.pv2-account-menu form').requestSubmit();")
    browser.wait_for("return !document.querySelector('#paperCreate, #paperDelete, #paperJournal');")
    browser.login("paper-lab-super", "#paperDelete")
    check_operation_layout(browser, "#paperDelete", "[data-paper-menu-toggle]",
                           "return !document.querySelector('[data-delete-details]').hidden;", "delete-paper", screenshots)
    browser.navigate("/papersMarksa")
    browser.run("delete", OPERATION_SCENARIOS)
    browser.run("journal", OPERATION_SCENARIOS)


def main():
    global BASE, CATALOGUE, FILTERED
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--screenshots", type=Path, help="Save Firefox screenshots to this directory")
    parser.add_argument("--mvc", action="store_true", help="Use the production MVC catalogue routes on the synthetic lab")
    options = parser.parse_args()
    if options.mvc:
        BASE = "http://127.0.0.1:" + str(int(os.environ.get("PAPERS_EDITOR_LAB_PORT", "18084")))
        CATALOGUE = "/papers"
        FILTERED = CATALOGUE + "?" + urlencode({"officeId": 2, "name": "мел 300", "cell": "Б"})
    screenshots = options.screenshots
    if screenshots:
        screenshots.mkdir(parents=True, exist_ok=True)
    with urlopen(BASE + CATALOGUE, timeout=5) as response:
        if response.headers.get("X-APE-Papers-Editor-Lab") != "synthetic":
            raise RuntimeError("Expected Papers v2 test catalogue on loopback")
    if not os.environ.get("PAPERS_EDITOR_LAB_PASSWORD"):
        raise RuntimeError("Supply the separate lab password through the environment")

    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        port = reservation.getsockname()[1]
    with tempfile.TemporaryDirectory(prefix="ape-editor-firefox-") as profile:
        Path(profile, "user.js").write_text(f'user_pref("marionette.port", {port});\n')
        with subprocess.Popen(
                ["firefox", "--headless", "--no-remote", "--marionette", "--profile", profile],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL) as process:
            try:
                for _ in range(150):
                    try:
                        connection = socket.create_connection(("127.0.0.1", port), timeout=.2)
                        break
                    except OSError:
                        if process.poll() is not None:
                            raise RuntimeError("Firefox exited before Marionette started")
                        time.sleep(.1)
                else:
                    raise RuntimeError("Firefox Marionette did not start")
                with connection:
                    connection.settimeout(40)
                    with connection.makefile("rwb") as stream:
                        browser = Firefox(stream)
                        browser.navigate(CATALOGUE)
                        assert browser.script("""
                            return !document.querySelector('#paperEditor, [data-edit-paper], [data-paper-create], ' +
                                '[data-paper-delete], [data-paper-journal]');
                        """)
                        print("OK гостевой каталог без редактора", flush=True)
                        if options.mvc:
                            check_mvc_routes(browser)
                        browser.login()
                        browser.navigate(FILTERED)
                        check_server_search_without_scripts(browser)
                        check_search_clear(browser)
                        browser.navigate(FILTERED)
                        browser.command("WebDriver:SetWindowRect", {"width": 1500, "height": 860})
                        browser.script("""
                            const done = arguments[arguments.length - 1];
                            fetch(location.href).then(response => response.text()).then(html => {
                            const frame = document.createElement('iframe');
                            // The srcdoc viewport cannot rewrite its URL. The real page tests that separately.
                            frame.srcdoc = html.replace('<head>', '<head><script>history.replaceState = () => {};</script>');
                            frame.style = 'position:fixed; inset:0; width:390px; height:780px; border:0';
                            frame.onload = () => done(true);
                            document.body.replaceChildren(frame);
                            });
                        """, asynchronous=True)
                        for width in (320, 390, 900, 1440):
                            check_layout(browser, width, screenshots)
                        for width in (390, 1440):
                            check_search_clear_layout(browser, width, screenshots)
                        for width in (390, 1440):
                            check_catalogue_indicator(browser, width, screenshots)
                        browser.navigate(FILTERED)
                        browser.run("main")
                        browser.navigate(CATALOGUE + "?officeId=1")
                        browser.run("untracked")
                        browser.run("move-pending")
                        browser.navigate(CATALOGUE + "?officeId=2")
                        browser.run("move-resume")
                        browser.navigate(FILTERED)
                        browser.run("redirect")
                        browser.navigate(FILTERED)
                        browser.run("expire")
                        browser.login()
                        browser.navigate(FILTERED)
                        browser.run("resume")
                        browser.navigate(FILTERED)
                        browser.run("catalogue-sync", CATALOGUE_SCENARIOS)
                        if options.mvc:
                            check_catalogue_operations(browser, screenshots)
                        browser.command("WebDriver:DeleteSession")
            finally:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


if __name__ == "__main__":
    main()
