"""Run classic calculators in Chrome and Firefox with external networking blocked.

Run from the repository root after AlphaPrintExpressApplicationTests has produced a
Surefire classpath and Maven has copied the current resources. Uses disposable H2.
"""
from contextlib import contextmanager
from http.client import HTTPConnection
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import secrets
from tempfile import TemporaryDirectory
from threading import Thread
from urllib.parse import parse_qsl, urlsplit

from run_prices_agency_editor import start_fixture
from run_prices_scroll import chrome
from run_shakti_facts import firefox


PAGES = {
    "prices": ("/calculatorPrices", "/api/calculatorPricesResult"),
    "brochures": ("/calculatorPricesBrochures", "/calculatorPricesResultBrochures"),
    "cutting": ("/calculatorCutting", "/calculatorCuttingResult"),
}
PROBE = Path(__file__).with_name("classic_calculators.js").read_text()
ERROR_MONITOR = b"""<script>
window.calcErrors = [];
addEventListener('error', event => { if (event instanceof ErrorEvent) calcErrors.push(event.message); });
addEventListener('unhandledrejection', event => calcErrors.push(String(event.reason)));
</script>"""


@contextmanager
def observe_requests(app_port):
    writes = []
    failures = set()
    result_paths = {path for _, path in PAGES.values()}
    hop_headers = {"content-length", "transfer-encoding", "connection", "server", "date"}

    class Forward(BaseHTTPRequestHandler):
        def do_GET(self):
            self.relay()

        def do_POST(self):
            self.relay()

        def relay(self):
            route = urlsplit(self.path)
            length = int(self.headers.get("Content-Length", 0))
            request_body = self.rfile.read(length)
            headers = {k: v for k, v in self.headers.items()
                       if k.lower() not in {"host", "connection", "accept-encoding"}}
            upstream = HTTPConnection("127.0.0.1", app_port, timeout=12)
            try:
                if route.path in failures:
                    failures.remove(route.path)
                    status, response_headers, body = 500, (), b"synthetic error"
                else:
                    upstream.request(self.command, self.path, request_body or None, headers)
                    response = upstream.getresponse()
                    status, response_headers, body = response.status, response.getheaders(), response.read()
            finally:
                upstream.close()

            if route.path in result_paths:
                is_json = self.headers.get("Content-Type", "").startswith("application/json")
                values = (json.loads(request_body) if is_json else
                          dict(parse_qsl(request_body.decode() if length else route.query, keep_blank_values=True)))
                csrf_present = bool(self.headers.get("X-CSRF-TOKEN")) if is_json else bool(values.pop("_csrf", None))
                writes.append((route.path, self.command, status, csrf_present, values))
            if b"<head>" in body:
                body = body.replace(b"<head>", b"<head>" + ERROR_MONITOR, 1)
            self.send_response(status)
            for key, value in response_headers:
                if key.lower() not in hop_headers:
                    self.send_header(key, value)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            try:
                self.wfile.write(body)
            except (BrokenPipeError, ConnectionResetError):
                pass

        def log_message(self, *_):
            pass

    with ThreadingHTTPServer(("127.0.0.1", 0), Forward) as server:
        thread = Thread(target=server.serve_forever)
        thread.start()
        try:
            yield f"http://127.0.0.1:{server.server_port}", writes, failures
        finally:
            server.shutdown()
            thread.join()


def check(engine, go, js, wait, proxy):
    origin, writes, failures = proxy
    for kind, (page, result) in PAGES.items():
        go(origin + page)
        expected = js(PROBE + f"\nreturn exercise({json.dumps(kind)});")
        start = len(writes)
        js("document.querySelector('form[action*=calculator] button[type=submit]').click();")
        if kind == "prices":
            wait("document.querySelector('.price-result').innerText.includes('Стоимость тиража') "
                 "&& !document.getElementById('result').disabled")
            summary = js("return document.querySelector('.price-result').innerText;")
            assert "6 шт" in summary and "17 л" in summary and "1 240,00 руб" in summary.replace("\u00a0", " "), summary
            assert "12,40 руб" in summary
        elif kind == "brochures":
            wait("location.pathname === '/calculatorPricesResultBrochures' && document.readyState === 'complete'")
            summary = js("return document.body.innerText;")
            assert "Стоимость тиража - 964,00 руб" in summary and "120.50 руб" in summary, summary
        else:
            wait("location.pathname === '/calculatorCuttingResult' && document.readyState === 'complete'")
            assert "8 шт" in js("return document.body.innerText;") and "Потребуется 13 л" in js("return document.body.innerText;")
        assert len(writes) == start + 1
        route, method, status, csrf, values = writes[-1]
        assert (route, method, status, csrf) == (result, "GET" if kind == "cutting" else "POST", 200, kind != "cutting")
        assert values == expected, (kind, values, expected)
        assert js("return window.calcErrors;") == []
        print(engine, kind, "PASS handlers, submitted values and control calculation", flush=True)

    go(origin + "/calculatorPrices")
    failures.add(PAGES["prices"][1])
    start = len(writes)
    js("document.getElementById('result').click();")
    wait("document.getElementById('calculatorRequestStatus').textContent.includes('Данные формы сохранены') "
         "&& !document.getElementById('result').disabled")
    assert len(writes) == start + 1 and writes[-1][2] == 500
    assert js("return document.getElementById('widthProduct').value;") == "210"
    assert js("return window.calcErrors;") == []
    go(origin + "/calculatorPricesBrochures")
    js("""const form = document.querySelector('form[action*=calculator]');
          form.querySelector('[name=_csrf]').remove();
          form.querySelector('button[type=submit]').click();""")
    wait("location.pathname === '/calculatorPricesResultBrochures' && document.readyState === 'complete'")
    assert writes[-1][2:4] == (403, False)
    go(origin + "/calculatorCutting")
    start = len(writes)
    js("""document.getElementById('widthProduct').value = '1';
          document.querySelector('form[action*=calculator] button[type=submit]').click();""")
    assert js("return document.getElementById('widthProduct').validity.rangeUnderflow;") and len(writes) == start
    print(engine, "PASS error handling, CSRF rejection and invalid form", flush=True)


def main():
    with TemporaryDirectory(prefix="ape-agency-browser-") as directory, start_fixture(
        Path(directory), secrets.token_hex(16), secrets.token_urlsafe(24), True, classic_calculators=True
    ) as fixture, observe_requests(int(fixture.port)) as proxy:
        with TemporaryDirectory(prefix="ape-classic-chrome-") as profile, chrome(Path(profile)) as browser:
            browser.command("Network.enable")
            browser.command("Network.setBlockedURLs", urls=["*cdnjs.cloudflare.com*"])
            check("Chrome", browser.navigate,
                  lambda source: browser.evaluate("(() => {" + source + "})()"), browser.wait, proxy)
        with TemporaryDirectory(prefix="ape-classic-firefox-") as profile, firefox(Path(profile)) as browser:
            check("Firefox", lambda url: browser.command("WebDriver:Navigate", {"url": url}),
                  browser.script, lambda expression: browser.wait_for("return " + expression + ";"), proxy)


if __name__ == "__main__":
    main()
