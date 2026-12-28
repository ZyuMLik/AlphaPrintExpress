"""Check a short-lived Papers v2 session in Firefox. Start the MVC lab with
PAPERS_EDITOR_LAB_SYNC_INTERVAL_MS=300000.
"""

from contextlib import closing
from http.client import HTTPConnection
from html.parser import HTMLParser
import os
from pathlib import Path
from urllib.parse import urlencode
import tempfile
import time

from run_shakti_facts import firefox
from run_shakti_ui import PORT, in_page, navigate

PAPER = '#stock [data-paper-id="21"]'
RETRY = '[data-editor-retry]'
FILTERED_CATALOGUE = "/papersMarksa?" + urlencode({"name": "Мелованная", "cell": "Б-01", "sort": 3})
FILTER_STATE = """
    return [location.pathname, location.search, document.querySelector('#paperSearch').value,
        document.querySelector('#cellSearch').value];
"""


def login(browser, account, remember=False):
    navigate(browser, "/login")
    browser.script("""
        document.querySelector('[name=username]').value = arguments[0];
        document.querySelector('[name=password]').value = arguments[1];
        const remember = document.querySelector('[name=remember-me]');
        if (remember) remember.checked = arguments[2];
        document.querySelector('form').submit();
    """, account, os.environ["PAPERS_EDITOR_LAB_PASSWORD"], remember)
    browser.wait_for("return location.pathname !== '/login';")
    navigate(browser, "/papersMarksa")


def editor(browser, delta):
    browser.script("document.querySelector(arguments[0] + ' [data-edit-paper]').click();", PAPER)
    browser.wait_for("return document.activeElement.id === 'paperDelta';")
    browser.script("""
        const input = document.querySelector('#paperDelta');
        input.value = arguments[0];
        input.dispatchEvent(new Event('input', {bubbles: true}));
    """, delta)


def observe_writes(browser):
    in_page(browser, """
        const real = fetch.bind(window);
        window.appliedCommands = [];
        window.sessionReads = 0;
        window.dropPaperReceipt = false;
        window.fetch = async (input, init) => {
            const path = new URL(input, location.href).pathname;
            if (path === '/api/session-context') window.sessionReads++;
            if (path !== '/api/papers-v2/21' || init?.method !== 'PUT') return real(input, init);
            const result = await real(input, init);
            window.appliedCommands.push([init.headers['Idempotency-Key'], init.body, result.status]);
            if (window.dropPaperReceipt && result.ok) {
                window.dropPaperReceipt = false;
                throw new TypeError('Synthetic response loss');
            }
            return result;
        };
    """)


def submit(browser):
    browser.script("document.querySelector('#paperEditor [type=submit]').click();")


def sheets(browser):
    return browser.script("""
        fetch('/api/papers/21', {cache: 'no-store'}).then(r => r.json()).then(p => arguments[0](p.sheets));
    """, asynchronous=True)


class CatalogueInterval(HTMLParser):
    def __init__(self):
        super().__init__()
        self.values = []

    def handle_starttag(self, tag, attrs):
        attributes = dict(attrs)
        if "data-catalogue-url" in attributes:
            self.values.append(attributes.get("data-catalogue-interval"))


def check_lab_interval(html, timeout):
    parser = CatalogueInterval()
    parser.feed(html)
    if parser.values != ["300000"]:
        raise SystemExit(
            f"Incompatible session lab: timeout {timeout}s, rendered catalogue interval "
            f"{parser.values!r}. Start the lab with PAPERS_EDITOR_LAB_SYNC_INTERVAL_MS=300000."
        )


def main():
    timeout = int(os.environ["PAPERS_EDITOR_LAB_SESSION_SECONDS"])
    assert 0 < timeout <= 15, "Use an explicitly shortened, synthetic lab session"
    with closing(HTTPConnection("127.0.0.1", PORT, timeout=5)) as server:
        server.request("GET", "/papers")
        response = server.getresponse()
        assert response.status == 200 and response.getheader("X-APE-Papers-Editor-Lab") == "synthetic"
        check_lab_interval(response.read().decode("utf-8"), timeout)
    with tempfile.TemporaryDirectory(prefix="ape-session-firefox-") as folder, firefox(Path(folder)) as browser:
        login(browser, "paper-lab")
        navigate(browser, FILTERED_CATALOGUE)
        filters = browser.script(FILTER_STATE)
        editor(browser, "2")
        observe_writes(browser)
        before = sheets(browser)
        time.sleep(timeout + 1.2)
        submit(browser)
        browser.wait_for("return !document.querySelector('[data-editor-login]').hidden;")
        refused = browser.script("return window.appliedCommands[0];")
        assert refused[2] == 403 and sheets(browser) == before
        assert browser.script("return document.querySelector('#paperDelta').value;") == "2"
        assert browser.script(FILTER_STATE) == filters

        login(browser, "paper-lab-other")
        assert browser.script("return document.querySelector('#paperEditorRecovery').hidden;")
        assert sheets(browser) == before
        login(browser, "paper-lab")
        navigate(browser, FILTERED_CATALOGUE)
        assert browser.script(FILTER_STATE) == filters
        assert sheets(browser) == before
        observe_writes(browser)
        browser.script("document.querySelector('#paperEditorRecovery button').click();")
        browser.wait_for("""
            const retry = document.querySelector('[data-editor-retry]');
            return !retry.hidden && !retry.disabled;
        """)
        browser.script("document.querySelector(arguments[0]).click();", RETRY)
        browser.wait_for("return !document.querySelector('#paperEditor').open;")
        resumed = browser.script("return window.appliedCommands;")
        assert [command[:2] for command in resumed] == [refused[:2]]
        assert sheets(browser) == before + 2
        print("PASS expired session, draft isolated from a second admin, original command sent explicitly", flush=True)

        login(browser, "paper-lab-super")
        unauthorized = browser.script("""
            fetch('/api/papers-v2/21', {headers: {Accept: 'application/json'}})
                .then(response => arguments[0](response.status));
        """, asynchronous=True)
        assert unauthorized == 403
        print("PASS authenticated account without editor role receives 403", flush=True)

        login(browser, "paper-lab", remember=True)
        editor(browser, "3")
        observe_writes(browser)
        before = sheets(browser)
        time.sleep(timeout + 1.2)
        submit(browser)
        browser.wait_for("return document.querySelector('#paperEditorMessage').textContent.includes('Токен защиты формы обновлён');")
        assert browser.script("return window.appliedCommands.length === 1 && window.sessionReads === 1;")
        assert sheets(browser) == before
        browser.script("window.dropPaperReceipt = true; document.querySelector(arguments[0]).click();", RETRY)
        browser.wait_for("return document.querySelector('#paperEditorMessage').textContent.includes('Результат сохранения неизвестен');")
        assert sheets(browser) == before + 3
        browser.script("document.querySelector(arguments[0]).click();", RETRY)
        browser.wait_for("return !document.querySelector('#paperEditor').open;")
        commands = browser.script("return window.appliedCommands;")
        assert [command[2] for command in commands] == [403, 200, 200]
        assert all(command[:2] == commands[0][:2] for command in commands)
        assert sheets(browser) == before + 3
        print("PASS remember-me, fresh token read once, lost receipt replays the same command exactly once in DB", flush=True)


if __name__ == "__main__":
    main()
