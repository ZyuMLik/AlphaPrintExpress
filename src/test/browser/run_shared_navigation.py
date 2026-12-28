"""Check the shared header in Firefox against a disposable loopback APE fixture.

Run with a synthetic H2 app in Papers v2 mode, two printing tariffs, and the five
accounts in USERS. APE_NAV_TEST_PASSWORD is the shared synthetic login password.
"""

import argparse
import base64
from contextlib import contextmanager
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import os
from pathlib import Path
import tempfile
from threading import Thread

from run_shakti_facts import firefox


PAGES = {"/papers": "papers", "/calculator/v2": "calculator", "/prices": "prices"}
MAX_LOGIN = "W" * 255
USERS = {"user": False, "production-manager": False, "admin": True, "production-administrator-long": True,
         MAX_LOGIN: False}
MENU = ".pv2-menu-toggle"
LOGO = ".pv2-brand-logo"
ACCOUNT = ".pv2-login-button"
CALCULATORS = ".pv2-links .pv2-nav-dropdown summary"
MOBILE_LIMIT = 56 * 16  # The fixture uses Firefox's default 16px media-query em.
RESIZE_WIDTHS = (MOBILE_LIMIT - 1, MOBILE_LIMIT, MOBILE_LIMIT + 1, 1024, 1216, 1217, MOBILE_LIMIT - 1)
ERROR_MONITOR = b"""
window.navigationTestErrors = [];
window.addEventListener('error', event => {
    if (event instanceof ErrorEvent) window.navigationTestErrors.push(event.message);
});
window.addEventListener('unhandledrejection', event => {
    window.navigationTestErrors.push(String(event.reason));
});
"""


@contextmanager
def viewport_fixture(app_port):
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path == "/__nav_frame":
                self.send_body(200, "text/html", b'<!doctype html><body style="margin:0"></body>')
                return
            if self.path == "/__nav_errors.js":
                self.send_body(200, "text/javascript", ERROR_MONITOR)
                return
            connection = HTTPConnection("127.0.0.1", app_port, timeout=10)
            try:
                connection.request("GET", self.path, headers={"Cookie": self.headers.get("Cookie", "")})
                response = connection.getresponse()
                mime = response.getheader("Content-Type", "application/octet-stream")
                body = response.read()
                if mime.startswith("text/html"):
                    body = body.replace(b"<head>", b'<head><script src="/__nav_errors.js"></script>', 1)
                self.send_body(response.status, mime, body)
            finally:
                connection.close()

        def send_body(self, status, content_type, body):
            # Keep the fixture frameable independently of the application's frame policy.
            try:
                self.send_response(status)
                self.send_header("Content-Type", content_type)
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
            except (BrokenPipeError, ConnectionResetError):
                # Browsing to the next page can cancel resources still being loaded.
                pass

        def log_message(self, *_):
            pass

    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield f"http://127.0.0.1:{server.server_port}"
        finally:
            server.shutdown()
            thread.join()


def go(browser, url):
    browser.command("WebDriver:Navigate", {"url": url})


def element(browser, selector):
    element = browser.command("WebDriver:FindElement", {"using": "css selector", "value": selector})["value"]
    return next(iter(element.values()))


def click(browser, selector):
    browser.command("WebDriver:ElementClick", {"id": element(browser, selector)})


def login(browser, origin, name, password):
    go(browser, origin + "/login")
    browser.command("WebDriver:DeleteAllCookies")
    if name:
        go(browser, origin + "/login")
        browser.script("""
            document.querySelector('[name=username]').value = arguments[0];
            const password = document.querySelector('[name=password]');
            password.value = arguments[1];
            password.form.submit();
        """, name, password)
        browser.wait_for("return location.pathname !== '/login';")


def open_page(browser, origin, path, width, *, framed=False):
    browser.command("WebDriver:SwitchToFrame", {"id": None})
    if not framed and width == 1360:
        browser.command("WebDriver:SetWindowRect", {"width": 1360, "height": 900})
        go(browser, origin + path)
    else:
        browser.command("WebDriver:SetWindowRect", {"width": 1360, "height": 900})
        go(browser, origin + "/__nav_frame")
        browser.script("""
            const frame = document.createElement('iframe');
            frame.style.cssText = 'display:block;border:0;height:720px;width:' + arguments[0] + 'px';
            frame.src = arguments[1];
            document.body.append(frame);
        """, width, path)
        browser.command("WebDriver:SwitchToFrame", {"id": 0})
    browser.wait_for("return document.readyState === 'complete' && !!document.querySelector('.pv2-nav');")
    assert browser.script("return innerWidth;") == width


def geometry(browser):
    return browser.script("""
        const nodes = [...document.querySelectorAll(arguments[0])];
        return nodes.flatMap(node => {
            const {left, top, right, bottom, width, height} = node.getBoundingClientRect();
            if (!width || !height) return [];
            const topNode = document.elementFromPoint(left + width / 2, top + height / 2);
            return [{left, top, right, bottom, label: node.className,
                hit: !!topNode && node.contains(topNode),
                inViewport: left >= 0 && top >= 0 &&
                    right <= document.documentElement.clientWidth && bottom <= innerHeight}];
        });
    """, f"{MENU}, {LOGO}, {ACCOUNT}, .pv2-links > a, {CALCULATORS}")


def check_controls(browser, narrow, *, links_open=False, check_hits=True):
    visible = geometry(browser)
    assert len(visible) == 2 + narrow + (3 if not narrow or links_open else 0), visible
    assert all(rect["inViewport"] and (rect["hit"] or not check_hits) for rect in visible), visible
    for i, a in enumerate(visible):
        for b in visible[i + 1:]:
            assert (a["right"] <= b["left"] or b["right"] <= a["left"]
                    or a["bottom"] <= b["top"] or b["bottom"] <= a["top"]), visible
    assert browser.script("return document.documentElement.scrollWidth <= document.documentElement.clientWidth;")


def check_account(browser, user):
    result = browser.script("""
        const account = document.querySelector('.pv2-account-menu');
        const panel = account.querySelector('.pv2-nav-panel');
        const name = panel.querySelector('.pv2-account-name');
        const label = account.querySelector('summary span');
        const {left, right, top, bottom} = panel.getBoundingClientRect();
        const range = document.createRange();
        if (name) range.selectNodeContents(name);
        return {
            open: account.open,
            inViewport: left >= 0 && right <= document.documentElement.clientWidth
                && top >= 0 && bottom <= innerHeight,
            noHorizontalOverflow: panel.scrollWidth <= panel.clientWidth &&
                document.documentElement.scrollWidth <= document.documentElement.clientWidth,
            name: name?.textContent.trim() ?? null,
            nameVisible: !!name?.getClientRects().length,
            nameLines: range.getClientRects().length,
            clipped: label.scrollWidth > label.clientWidth && getComputedStyle(label).textOverflow === 'ellipsis'
        };
    """)
    assert result["open"] and result["inViewport"] and result["noHorizontalOverflow"], result
    assert result["name"] == user and result["nameVisible"] == bool(user), result
    if user == MAX_LOGIN:
        assert result["clipped"] and result["nameLines"] > 1, result


def escape_to(browser, selector):
    browser.escape()
    assert browser.script("""
        const control = document.querySelector(arguments[0]);
        return document.activeElement === control && !control.parentElement.open;
    """, selector)


def check(browser, page, user, width, winter):
    narrow = width <= MOBILE_LIMIT
    assert browser.script("return matchMedia('(max-width: 56rem)').matches;") == narrow
    assert browser.script("return document.body.classList.contains('ape-winter');") == winter
    check_controls(browser, narrow)
    assert browser.script("""
        return !document.querySelector('.pv2-nav a[href$="/aboutCompany"]') &&
            [...document.querySelectorAll('#sectionLinks > a')].length === 2;
    """)
    if page == "/prices":
        assert browser.script("return !!document.querySelector('[onclick*=addPaperPrices]');") == USERS.get(user, False)
    if narrow:
        click(browser, MENU)
        assert browser.script("return document.querySelector('#menuToggle').getAttribute('aria-expanded') === 'true';")
        check_controls(browser, narrow, links_open=True)
    click(browser, CALCULATORS)
    assert browser.script("return document.querySelector(arguments[0]).parentElement.open;", CALCULATORS)
    escape_to(browser, CALCULATORS)
    if narrow:
        click(browser, MENU)
        assert browser.script("return document.querySelector('#menuToggle').getAttribute('aria-expanded') === 'false';")
        click(browser, MENU)
        browser.escape()
        assert browser.script("""
            const toggle = document.querySelector('#menuToggle');
            return toggle.getAttribute('aria-expanded') === 'false' && document.activeElement === toggle;
        """)
    click(browser, ACCOUNT)
    check_account(browser, user)
    escape_to(browser, ACCOUNT)
    errors = browser.script("return window.navigationTestErrors;")
    assert errors == [], errors
    href = browser.script("return document.querySelector(arguments[0]).pathname;", LOGO)
    click(browser, LOGO)
    browser.wait_for(f"return location.pathname === {href!r};")


def check_live_resize(browser, origin):
    for page in PAGES:
        for winter in (False, True):
            open_page(browser, origin, page + f"?winter={int(winter)}", RESIZE_WIDTHS[0], framed=True)
            time_origin = browser.script("return performance.timeOrigin;")
            click(browser, ACCOUNT)
            for width in RESIZE_WIDTHS:
                try:
                    browser.command("WebDriver:SwitchToFrame", {"id": None})
                    browser.script("document.querySelector('iframe').style.width = arguments[0] + 'px';", width)
                    browser.command("WebDriver:SwitchToFrame", {"id": 0})
                    browser.wait_for(f"return innerWidth === {width};")
                    assert browser.script("return performance.timeOrigin;") == time_origin
                    narrow = width <= MOBILE_LIMIT
                    assert browser.script("return matchMedia('(max-width: 56rem)').matches;") == narrow
                    check_controls(browser, narrow, check_hits=False)
                    check_account(browser, MAX_LOGIN)
                    escape_to(browser, ACCOUNT)
                    check_controls(browser, narrow)
                    if narrow:
                        click(browser, MENU)
                        check_controls(browser, narrow, links_open=True)
                    click(browser, CALCULATORS)
                    assert browser.script("return document.querySelector(arguments[0]).parentElement.open;", CALCULATORS)
                    escape_to(browser, CALCULATORS)
                    if narrow:
                        click(browser, MENU)
                        check_controls(browser, narrow)
                    click(browser, ACCOUNT)
                except (AssertionError, RuntimeError) as error:
                    raise AssertionError(f"Live resize {page} {width}px winter={int(winter)}: {error}") from error
            escape_to(browser, ACCOUNT)
    print(f"Live resize: {len(PAGES) * 2 * len(RESIZE_WIDTHS)} steps passed", flush=True)


def account_screenshot(browser, target, width):
    click(browser, ACCOUNT)
    if width == 1360:
        image = browser.command("WebDriver:TakeScreenshot", {"full": False})["value"]
        target.write_bytes(base64.b64decode(image))
    else:
        browser.screenshot_frame(target)


def run(app_port, password, screenshots=None):
    if screenshots:
        screenshots.mkdir(parents=True, exist_ok=True)
    with viewport_fixture(app_port) as origin, tempfile.TemporaryDirectory() as profile, \
            firefox(Path(profile), extra_preferences={"layout.css.devPixelsPerPx": "1.0", "ui.prefersReducedMotion": 1}) as browser:
        for user in [None, *USERS]:
            label = "255-character login" if user == MAX_LOGIN else (user or "guest")
            browser.command("WebDriver:SwitchToFrame", {"id": None})
            login(browser, f"http://127.0.0.1:{app_port}", user, password)
            for page, section in PAGES.items():
                for width in (320, 390, 1360):
                    for winter in (False, True):
                        try:
                            open_page(browser, origin, page + f"?winter={int(winter)}", width)
                            check(browser, page, user, width, winter)
                            if screenshots and user == MAX_LOGIN and section == "prices" and width in (390, 1360):
                                open_page(browser, origin, page + f"?winter={int(winter)}", width)
                                account_screenshot(browser, screenshots / f"prices-nav-max-{width}-winter{int(winter)}.png", width)
                        except (AssertionError, RuntimeError) as error:
                            context = f"{page} {width}px winter={int(winter)} user={label}"
                            raise AssertionError(f"{context}: {error}") from error
            print(f"{label}: 18 scenarios passed", flush=True)
        check_live_resize(browser, origin)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("port", type=int, help="HTTP port of the synthetic local app")
    parser.add_argument("--screenshots", type=Path)
    args = parser.parse_args()
    run(args.port, os.environ["APE_NAV_TEST_PASSWORD"], args.screenshots)
