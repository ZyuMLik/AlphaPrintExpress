"""Check the Prices editor layout in headless Chrome and Firefox on disposable H2.

Run from the repository root after AlphaPrintExpressApplicationTests has produced a
Surefire classpath and Maven has copied the current resources. The tariff write
gate stays closed throughout the test. Uses local Chrome/Chromium and/or Firefox.
"""

import argparse
import base64
from contextlib import contextmanager
import json
import os
from pathlib import Path
import secrets
from select import select
from shutil import which
import signal
import subprocess
from tempfile import TemporaryDirectory
from time import monotonic, sleep
import uuid

from run_prices_agency_editor import CANCEL, INPUTS, PENCIL, SAVE, page, start_fixture
from run_shared_navigation import click, firefox, login, viewport_fixture


USERS = ((None, None), ("user", "3"), ("admin", "1"), ("super", "7"))
WIDTHS = (320, 390, 1360)
MEASURE = """(() => {
    const root = document.documentElement;
    const table = document.querySelector('.prices-scroll[aria-labelledby="prices-agency"]');
    const start = table.scrollLeft;
    table.scrollTo({left: table.scrollWidth, behavior: 'instant'});
    const travel = table.scrollLeft;
    table.scrollTo({left: start, behavior: 'instant'});
    return {viewport: root.clientWidth, document: root.scrollWidth,
            tableViewport: table.clientWidth, tableWidth: table.scrollWidth, tableTravel: travel};
})()"""
FOCUSED_FIELD = """(() => {
    const field = document.activeElement;
    const bounds = field.getBoundingClientRect();
    const scroll = field.closest('.prices-scroll').getBoundingClientRect();
    return bounds.left >= scroll.left && bounds.right <= scroll.right &&
        field.contains(document.elementFromPoint(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2));
})()"""
ALIGN_ACTIONS = """document.querySelector('.prices-agency-actions')
    .scrollIntoView({block: 'center', inline: 'end', behavior: 'instant'})"""
EDITING_CONTEXT = """(() => {
    const context = document.querySelector('[data-agency-context]');
    const rect = context.getBoundingClientRect();
    return context.textContent.includes('Матовая рулонная') && context.textContent.includes('125') &&
        rect.width > 0 && rect.left >= 0 && rect.right <= document.documentElement.clientWidth &&
        rect.top >= 0 && rect.bottom <= innerHeight;
})()"""


class Chrome:
    def __init__(self, process):
        self.process = process
        self.serial = 0
        self.buffer = b""
        self.session = None
        target = self.command("Target.createTarget", url="about:blank")["targetId"]
        self.session = self.command("Target.attachToTarget", targetId=target, flatten=True)["sessionId"]

    def command(self, method, **params):
        self.serial += 1
        message = {"id": self.serial, "method": method, "params": params}
        if self.session:
            message["sessionId"] = self.session
        self.process.stdin.write(json.dumps(message).encode() + b"\0")
        self.process.stdin.flush()
        deadline = monotonic() + 15
        while monotonic() < deadline:
            if b"\0" not in self.buffer:
                ready, _, _ = select([self.process.stdout], [], [], max(0, deadline - monotonic()))
                if not ready:
                    break
                chunk = os.read(self.process.stdout.fileno(), 65536)
                if not chunk:
                    raise RuntimeError(f"Chrome disconnected during {method}")
                self.buffer += chunk
                continue
            raw, self.buffer = self.buffer.split(b"\0", 1)
            reply = json.loads(raw)
            if reply.get("id") != self.serial:
                continue
            if "error" in reply:
                raise RuntimeError(f"Chrome command failed: {method}: {reply['error']['message']}")
            return reply["result"]
        raise RuntimeError(f"Chrome timeout: {method}")

    def evaluate(self, expression):
        reply = self.command("Runtime.evaluate", expression=expression, returnByValue=True)
        if "exceptionDetails" in reply:
            raise RuntimeError(f"Chrome script failed: {reply['exceptionDetails']['text']}")
        return reply["result"].get("value")

    def navigate(self, url):
        previous = self.evaluate("performance.timeOrigin")
        self.command("Page.navigate", url=url)
        self.wait(f"location.href === {json.dumps(url)} && document.readyState === 'complete' && "
                  f"performance.timeOrigin !== {previous}")

    def wait(self, expression):
        for _ in range(120):
            try:
                if self.evaluate(expression):
                    return
            except RuntimeError as error:
                if "context" not in str(error).lower():
                    raise
            sleep(.05)
        raise RuntimeError("Expected Chrome page state was not reached")

    def click(self, selector):
        hit, x, y = self.evaluate(f"""(() => {{
            const node = document.querySelector({json.dumps(selector)});
            node.scrollIntoView({{block: 'center', inline: 'center', behavior: 'instant'}});
            const rect = node.getBoundingClientRect();
            const x = rect.x + rect.width / 2, y = rect.y + rect.height / 2;
            return [node.contains(document.elementFromPoint(x, y)), x, y];
        }})()""")
        assert hit, ("Chrome pointer is obstructed", selector, x, y)
        for event in ("mousePressed", "mouseReleased"):
            self.command("Input.dispatchMouseEvent", type=event, x=x, y=y, button="left", clickCount=1)

    def key(self, key, key_code):
        for event in ("keyDown", "keyUp"):
            self.command("Input.dispatchKeyEvent", type=event, key=key, code=key, windowsVirtualKeyCode=key_code)


@contextmanager
def chrome(profile):
    binary = next((path for name in ("google-chrome", "chromium", "chromium-browser") if (path := which(name))), None)
    if not binary:
        raise RuntimeError("Install Google Chrome or Chromium before running this regression")
    # Chrome's DevTools pipe uses fd 3 for input and fd 4 for output. No debug TCP port is needed.
    command = ["/bin/sh", "-c", 'exec 3<&0 4>&1; exec "$@"', "chrome-pipe",
               binary, "--headless", "--remote-debugging-pipe", f"--user-data-dir={profile}",
               "--no-first-run", "--disable-background-networking", "--disable-component-update",
               "--disable-dev-shm-usage", "--renderer-process-limit=2",
               "--proxy-server=socks5://127.0.0.1:9", "about:blank"]
    with subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                          stderr=subprocess.DEVNULL, start_new_session=True,
                          env={"PATH": os.defpath, "HOME": str(profile), "LANG": "C.UTF-8"}) as process:
        try:
            yield Chrome(process)
        finally:
            if process.poll() is None:
                os.killpg(process.pid, signal.SIGTERM)
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    os.killpg(process.pid, signal.SIGKILL)
                    process.wait()


def chrome_login(browser, origin, name, password):
    browser.command("Network.clearBrowserCookies")
    if name:
        browser.navigate(origin + "/login")
        browser.evaluate(f"""(() => {{
            document.querySelector('[name=username]').value = {json.dumps(name)};
            const password = document.querySelector('[name=password]');
            password.value = {json.dumps(password)};
            password.form.submit();
        }})()""")
        browser.wait("location.pathname !== '/login'")


def check_scroll(dimensions, width):
    assert dimensions["document"] == dimensions["viewport"], dimensions
    if width < 500:
        assert dimensions["tableWidth"] > dimensions["tableViewport"] and dimensions["tableTravel"] > 0, dimensions


def check_editor(evaluate, press_tab, click_element, escape, width, screenshot):
    click_element(PENCIL)
    assert evaluate(f"document.querySelectorAll({json.dumps(INPUTS)}).length") == 7
    active_field = f"[...document.querySelectorAll({json.dumps(INPUTS)})].indexOf(document.activeElement)"
    for index in range(7):
        assert evaluate(active_field) == index, ("Tab did not reach the expected price field", index)
        evaluate("document.activeElement.scrollIntoView({block:'nearest', inline:'nearest', behavior:'instant'})")
        assert evaluate(FOCUSED_FIELD), ("Focused price field is clipped", index)
        if index < 6:
            press_tab()
    evaluate(ALIGN_ACTIONS)
    assert evaluate(f"""[{json.dumps(SAVE)}, {json.dumps(CANCEL)}].every(selector => {{
        const button = document.querySelector(selector);
        const rect = button.getBoundingClientRect();
        return !button.disabled && !!button.querySelector('svg') &&
            button.contains(document.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2));
    }})""")
    if width < 500:
        assert evaluate(EDITING_CONTEXT)
    check_scroll(evaluate(MEASURE), width)
    if screenshot:
        screenshot()
    evaluate(f"""(() => {{
        const field = document.querySelector({json.dumps(INPUTS)});
        field.value = '0';
        field.dispatchEvent(new Event('input', {{bubbles: true}}));
    }})()""")
    click_element(SAVE)
    assert evaluate(active_field) == 0
    assert evaluate("""document.activeElement.getAttribute('aria-invalid') === 'true' &&
        document.querySelector('[data-agency-message]').textContent.includes('Введите целую цену')""")
    click_element(CANCEL)
    assert evaluate(f"document.activeElement.matches({json.dumps(PENCIL)})")
    click_element(PENCIL)
    escape()
    assert evaluate(f"document.activeElement.matches({json.dumps(PENCIL)}) && "
                    f"!document.querySelector({json.dumps(INPUTS)})")


def check_case(evaluate, press_tab, click_element, escape, width, winter, name, screenshot):
    dimensions = evaluate(MEASURE)
    print(f"  {name or 'guest'} {width}px winter={winter}: {dimensions}", flush=True)
    check_scroll(dimensions, width)
    assert evaluate("innerWidth") == width
    assert evaluate("document.body.classList.contains('ape-winter')") == bool(winter)
    assert evaluate(f"!!document.querySelector({json.dumps(PENCIL)})") == (name == "admin")
    assert evaluate("!!document.querySelector('.pv2-account-menu a[href=\"/adminPanel\"]')") == (name == "super")
    if name == "admin":
        assert evaluate("""(() => {
            const label = document.querySelector('.table-header-laminations-agency .visually-hidden');
            return label?.textContent.trim() === 'Действия' &&
                !label.closest('[aria-hidden=true]') && label.getClientRects().length > 0 &&
                getComputedStyle(label).visibility === 'visible';
        })()""")
        check_editor(evaluate, press_tab, click_element, escape, width, screenshot)


def run(browser_name, fixture, profile, screenshots):
    failures = []
    manager = chrome(profile) if browser_name == "chrome" else firefox(
        profile, extra_preferences={"layout.css.devPixelsPerPx": "1.0"})
    with manager as browser, viewport_fixture(int(fixture.port)) as proxy:
        is_chrome = browser_name == "chrome"
        for name, account in USERS:
            if is_chrome:
                chrome_login(browser, fixture.origin, name, fixture.password)
                browser.navigate(fixture.origin + "/api/session-context")
                assert json.loads(browser.evaluate("document.body.textContent"))["accountId"] == account
            else:
                browser.command("WebDriver:SwitchToFrame", {"id": None})
                login(browser, fixture.origin, name, fixture.password)
                found = browser.script("""const done = arguments[0];
                    fetch('/api/session-context').then(response => response.json()).then(data => done(data.accountId));
                """, asynchronous=True)
                assert found == account
            for width in WIDTHS:
                for winter in (0, 1):
                    shot = None
                    if screenshots and name == "admin" and (width, winter) in ((320, 0), (390, 1)):
                        path = screenshots / f"prices-19a-{browser_name}-{width}-{'winter' if winter else 'base'}.png"
                        if is_chrome:
                            def shot():
                                image = browser.command("Page.captureScreenshot", format="png")["data"]
                                path.write_bytes(base64.b64decode(image))
                        else:
                            def shot():
                                browser.screenshot_frame(path)
                    try:
                        if is_chrome:
                            browser.command("Emulation.setDeviceMetricsOverride", width=width, height=800,
                                            deviceScaleFactor=1, mobile=width < 500)
                            browser.navigate(f"{fixture.origin}/prices?winter={winter}")
                            check_case(browser.evaluate, lambda: browser.key("Tab", 9), browser.click,
                                       lambda: browser.key("Escape", 27), width, winter, name, shot)
                        else:
                            page(browser, proxy if width < 500 else fixture.origin, width, winter)
                            check_case(lambda expr: browser.script(f"return ({expr});"),
                                       lambda: browser.press_key("\ue004"), lambda selector: click(browser, selector),
                                       browser.escape, width, winter, name, shot)
                    except (AssertionError, RuntimeError) as error:
                        failures.append((name or "guest", width, winter, str(error)))
        count = len(USERS) * len(WIDTHS) * 2
        print(f"{browser_name}: {count - len(failures)}/{count} passed", flush=True)
    return failures


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--browser", choices=("chrome", "firefox"), action="append",
                        help="Default: run both browsers sequentially")
    parser.add_argument("--screenshots", type=Path, help="Output directory for mobile admin screenshots")
    args = parser.parse_args()
    if args.screenshots:
        args.screenshots.mkdir(parents=True, exist_ok=True)
    failures = []
    for browser in args.browser or ("chrome", "firefox"):
        with TemporaryDirectory(prefix="ape-agency-browser-") as directory, TemporaryDirectory(
                prefix=f"ape-prices-scroll-{browser}-") as profile:
            with start_fixture(Path(directory), uuid.uuid4().hex, secrets.token_urlsafe(24), True) as fixture:
                print(f"{browser}: fixture PID {fixture.process.pid}, verified H2 2.3.232 "
                      f"jdbc:h2:file:{directory}/agency_fixture and seeded tariffs", flush=True)
                failures.extend((browser, *case) for case in run(browser, fixture, Path(profile), args.screenshots))
                assert fixture.jdbc("/prices") == [40, 26, 24, 21, 19, 16, 14]
    for failure in failures:
        print("FAIL", *failure)
    return bool(failures)


if __name__ == "__main__":
    raise SystemExit(main())
