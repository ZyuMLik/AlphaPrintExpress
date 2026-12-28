"""Run Firefox regressions on a disposable H2 fixture owned by this process.

Run Maven tests first to generate a Surefire report with the local test classpath.
"""

import argparse
import json
from contextlib import ExitStack, contextmanager
import os
from pathlib import Path
import re
import secrets
import subprocess
import tempfile
from time import monotonic, sleep
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener, urlopen
from http.cookiejar import CookieJar
from urllib.parse import unquote, urlencode, urlsplit
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import Thread
import uuid
import xml.etree.ElementTree as ET

from run_shared_navigation import (PAGES, USERS, check as check_navigation, check_live_resize, click, firefox,
                                   login, open_page, viewport_fixture)


PENCIL = '[data-agency-edit="11"]'
SAVE = '.prices-agency-action--save'
CANCEL = '.prices-agency-action--cancel'
INPUTS = '.prices-agency-editing input'
RELOAD = '[data-agency-reload]'
NOTICE = '[data-agency-message]'


def page(browser, origin, width=1360, winter=0):
    open_page(browser, origin, f'/prices?winter={winter}', width)
    assert browser.script("return document.body.classList.contains('ape-winter')") == bool(winter)


def fill(browser, start):
    browser.script("""
        document.querySelectorAll(arguments[0]).forEach((input,i) => {
            input.value = String(arguments[1]+i);
            input.dispatchEvent(new Event('input',{bubbles:true}));
        });
    """, INPUTS, start)


def values(browser):
    return browser.script("return [...document.querySelectorAll(arguments[0])].map(input=>Number(input.value));", INPUTS)


def notice(browser, text):
    browser.wait_for(f"return document.querySelector('{NOTICE}').textContent.includes({text!r});")


def buttons(browser, save_disabled, cancel_disabled):
    assert browser.script("""
        const [save,cancel] = document.querySelectorAll('.prices-agency-actions button');
        return save.disabled===arguments[0] && cancel.disabled===arguments[1];
    """, save_disabled, cancel_disabled)


def persisted_prices(browser, expected):
    actual = browser.script("""
        const [pencil, done] = arguments;
        fetch(location.href,{cache:'no-store'}).then(response => response.text()).then(html => {
            const row = new DOMParser().parseFromString(html, 'text/html').querySelector(pencil).closest('tr');
            done([...row.querySelectorAll('[data-agency-price]')].map(cell=>Number(cell.textContent)));
        }).catch(error=>done(String(error)));
    """, PENCIL, asynchronous=True)
    assert actual == expected, (expected, actual)


def fault(browser, phase):
    # Let the real app process the PUT before losing its response in the "after" cases.
    browser.script("""
        const phase = arguments[0];
        const fetchOriginal = window.fetch;
        window.putAttempts = 0;
        window.finishedWrite = false;
        window.fetch = async (url, options) => {
            if (options?.method !== 'PUT') return fetchOriginal(url, options);
            window.putAttempts++;
            if (phase !== 'before') {
                const response = await fetchOriginal(url, options);
                if (response.status !== 200) return response;
            }
            window.finishedWrite = true;
            if (phase === 'pending') return new Promise(() => {});
            throw new TypeError('Synthetic lost PUT response');
        };
    """, phase)


def count_puts(browser):
    browser.script("""
        window.originalFetch = window.fetch;
        window.putAttempts = 0;
        window.fetch = (url, options) => {
            if (options?.method === 'PUT') window.putAttempts++;
            return window.originalFetch(url, options);
        };
    """)


def open_editor(browser):
    click(browser, PENCIL)
    browser.wait_for(f"return !!document.querySelector('{INPUTS}');")


def refresh(browser):
    browser.command('WebDriver:Refresh')
    browser.wait_for(f"return !!document.querySelector('{INPUTS}');")


def price_range(start):
    return list(range(start, start + 7))


def check_layout(browser, origin, proxy):
    for winter in (0, 1):
        for width in (320, 390, 1360):
            page(browser, proxy if width < 500 else origin, width, winter)
            open_editor(browser)
            assert browser.script("""
                const actions = document.querySelector('.prices-agency-actions');
                actions.scrollIntoView({block:'center', inline:'nearest'});
                const [save,cancel] = [...actions.children].map(button=>button.getBoundingClientRect());
                return save.right<cancel.left && save.top===cancel.top && save.left>=0 &&
                    cancel.right<=document.documentElement.clientWidth &&
                    document.documentElement.scrollWidth===document.documentElement.clientWidth;
            """), (width, winter)
            click(browser, CANCEL)
            assert browser.script("return document.activeElement.matches(arguments[0]);", PENCIL)
    print('OK 6 layouts across both themes, native cancel and returned focus', flush=True)


def check_shared_header(browser, fixture, proxy):
    for user in [None, *USERS]:
        browser.command('WebDriver:SwitchToFrame', {'id': None})
        login(browser, fixture.origin, user, fixture.password)
        for route in PAGES:
            for width in (320, 390, 1360):
                for winter in (False, True):
                    open_page(browser, proxy, route + f'?winter={int(winter)}', width)
                    check_navigation(browser, route, user, width, winter)
    check_live_resize(browser, proxy)
    print('OK 108 shared navigation scenarios on Papers, Calculator and Prices', flush=True)


def check_keyboard_reload(browser, origin):
    page(browser, origin)
    count_puts(browser)
    open_editor(browser)
    fill(browser, 71)
    browser.press_key('\ue007')  # Enter in the first field.
    assert browser.script('return window.putAttempts===0;')
    refresh(browser)
    assert values(browser) == price_range(71)
    browser.script("document.querySelectorAll(arguments[0])[6].focus();", INPUTS)
    browser.press_key('\ue004')  # Tab to the native Save button.
    assert browser.script("return document.activeElement.matches(arguments[0]);", SAVE)
    browser.press_key('\ue007')
    notice(browser, 'Тарифы сохранены')
    persisted_prices(browser, price_range(71))
    open_editor(browser)
    fill(browser, 72)
    browser.script("document.querySelectorAll(arguments[0])[6].focus();", INPUTS)
    browser.press_key('\ue004')
    browser.press_key('\ue00d')  # Space on the Save button.
    notice(browser, 'Тарифы сохранены')
    persisted_prices(browser, price_range(72))
    browser.command('WebDriver:Refresh')
    browser.wait_for(f"return !!document.querySelector('{PENCIL}');")
    assert not browser.script("return !!document.querySelector(arguments[0]);", INPUTS)
    print('OK field Enter, refresh, explicit Enter/Space activation and draft cleanup', flush=True)


def check_lost_responses(browser, fixture):
    baseline = price_range(72)
    for phase, draft in [('before', 81), ('after', 91), ('pending', 101)]:
        page(browser, fixture.origin)
        open_editor(browser)
        fill(browser, draft)
        fault(browser, phase)
        click(browser, SAVE)
        browser.wait_for('return window.finishedWrite;')
        buttons(browser, True, True)
        if phase != 'pending':
            notice(browser, 'Результат сохранения не подтверждён')
            click(browser, CANCEL)
            browser.escape()
            assert values(browser) == price_range(draft)
            assert browser.script('return window.putAttempts===1;')
        if phase != 'before':
            baseline = price_range(draft)
        assert fixture.jdbc('/prices') == baseline
        unsent_key = browser.script("""
            const actor = document.querySelector('[data-agency-api]').dataset.actorInstance;
            return JSON.parse(sessionStorage.getItem('ape.prices.agency.' + actor)).operation.id;
        """)
        refresh(browser)
        count_puts(browser)
        buttons(browser, True, True)
        click(browser, RELOAD)
        if phase == 'before':
            notice(browser, 'Операция закрыта без записи')
            buttons(browser, False, False)
            assert fixture.jdbc('/prices') == baseline
            assert browser.script('return window.putAttempts===0;')
            browser.script("""
                const fetchRecorded = window.fetch;
                window.nextOperation = null;
                window.fetch = (url, options) => {
                    if (options?.method === 'PUT') window.nextOperation = options.headers['Idempotency-Key'];
                    return fetchRecorded(url, options);
                };
            """)
            click(browser, SAVE)
            notice(browser, 'Тарифы сохранены')
            assert browser.script('return window.putAttempts===1 && window.nextOperation!==arguments[0];', unsent_key)
            baseline = price_range(draft)
            print(f'OK C: unsent operation closed, explicit save with new UUID, JDBC {baseline}', flush=True)
        else:
            notice(browser, 'Тарифы сохранены')
            assert not values(browser)
        assert fixture.jdbc('/prices') == baseline
    print('OK lost request, lost successful response and reload while waiting for the response', flush=True)


def check_race(browser, fixture):
    baseline = fixture.jdbc('/prices')
    open_page(browser, fixture.origin, '/prices?fixtureStorageFault=on&winter=0', 1360)
    open_editor(browser)
    fill(browser, 171)
    browser.script("window.name = 'ape-fixture-storage-fault';")
    holder = fixture.jdbc('/lock')
    try:
        browser.script("""
            const realFetch = window.fetch;
            window.captureApplied = null;
            window.fetch = (url, options) => {
                if (options?.method === 'PUT') window.captureApplied = {url, headers:options.headers, body:options.body};
                return realFetch(url, options);
            };
        """)
        click(browser, SAVE)
        applied = browser.script('return window.captureApplied;')
        waiting = fixture.until('/wait/' + str(holder), bool)
        with urlopen(fixture.origin + '/prices?fixtureStorageFault=on', timeout=5) as response:
            assert b'fixtureReadFailures' in response.read(), 'Fixture did not inject storage fault'
        browser.command('WebDriver:Refresh')
        browser.wait_for("return document.readyState==='complete';")
        assert browser.script("return new URL(location.href).searchParams.get('fixtureStorageFault')==='on';")
        try:
            notice(browser, 'Хранилище черновика временно недоступно')
        except RuntimeError as failure:
            details = browser.script("return [window.fixtureReadFailures ?? null, document.querySelector(arguments[0]).textContent];", NOTICE)
            raise AssertionError(f'Storage fault was not observed: {details!r}') from failure
        # Force the listener as well as trying the disabled button: neither can start an edit.
        click(browser, PENCIL)
        browser.script("document.querySelector(arguments[0]).dispatchEvent(new MouseEvent('click'));", PENCIL)
        click(browser, RELOAD)
        notice(browser, 'Хранилище черновика временно недоступно')
        browser.script("document.querySelector(arguments[0]).dispatchEvent(new MouseEvent('click'));", PENCIL)
        assert not values(browser)
        saved = browser.script("""
            const actor = document.querySelector('[data-agency-api]').dataset.actorInstance;
            return JSON.parse(window.fixtureReadDraft('ape.prices.agency.' + actor)).operation;
        """)
        assert saved['id'] == applied['headers']['Idempotency-Key']
        assert saved['body'] == json.loads(applied['body'])
        assert browser.script('return window.fixtureReadFailures===2 && window.fixtureWrites.length===0;')
        click(browser, RELOAD)
        buttons(browser, True, True)
        browser.script("window.name = '';")
        click(browser, CANCEL)
        browser.escape()
        click(browser, SAVE)
        assert values(browser) == price_range(171)
        assert fixture.jdbc('/prices') == baseline
        assert fixture.jdbc('/wait/' + str(holder)) == waiting
        click(browser, RELOAD)
        fixture.until('/active-reconcile', lambda count: count > 0)
        writes = browser.script('return window.fixtureWrites;')
        assert len(writes) == 1 and writes[0][:2] == ['POST', saved['id']]
        assert json.loads(writes[0][2]) == saved['body']
        buttons(browser, True, True)
    finally:
        fixture.jdbc('/release')
    notice(browser, 'Тарифы сохранены')
    assert fixture.jdbc('/prices') == price_range(171)
    assert rendered_prices(browser) == price_range(171)
    print(f'OK G-01: read denied twice while PUT waited, original UUID/body verified, only POST, HTML/JDBC {price_range(171)}', flush=True)
    return applied


def rendered_prices(browser):
    return browser.script("""
        return [...document.querySelector(arguments[0]).closest('tr').querySelectorAll('[data-agency-price]')]
            .map(cell=>Number(cell.textContent));
    """, PENCIL)


def delayed_put(browser):
    browser.script("""
        const realFetch = window.fetch;
        window.fixtureNativeFetch = realFetch;
        window.capturePut = null;
        window.fetch = (url, options) => {
            if (options?.method !== 'PUT') return realFetch(url, options);
            window.capturePut = {url, headers:options.headers, body:options.body};
            return Promise.reject(new TypeError('Synthetic controlled delay before server arrival'));
        };
    """)


def deliver(browser, request, method='PUT'):
    return browser.script("""
        const [request, method, done] = arguments;
        const path = new URL(request.url, location.href).pathname;
        fetch(path + (method==='POST'?'/operations/reconcile':''), {
            method, headers:request.headers, body:request.body
        }).then(async response => done([response.status, (await response.json()).operation?.state]))
          .catch(error => done(String(error)));
    """, request, method, asynchronous=True)


def close_before_put(browser, fixture):
    page(browser, fixture.origin)
    open_editor(browser)
    fill(browser, 181)
    delayed_put(browser)
    click(browser, SAVE)
    notice(browser, 'Результат сохранения не подтверждён')
    pending = browser.script('return window.capturePut;')
    click(browser, RELOAD)
    notice(browser, 'Операция закрыта без записи')
    browser.script('window.fetch = window.fixtureNativeFetch;')
    response = deliver(browser, pending)
    assert response == [409, 'CLOSED'], response
    browser.escape()
    assert fixture.jdbc('/prices') == price_range(171)
    print('OK POST wins before PUT reaches the server, late PUT rejected', flush=True)
    return pending


def update_as_peer(fixture, start):
    client = build_opener(HTTPCookieProcessor(CookieJar()))
    context_url = fixture.origin + '/api/session-context'
    with client.open(context_url, timeout=5) as response:
        context = json.load(response)
    form = urlencode({'username': 'admin-b', 'password': fixture.password, '_csrf': context['csrfToken']}).encode()
    with client.open(fixture.origin + '/login', data=form, timeout=5) as response:
        assert response.status == 200
    with client.open(context_url, timeout=5) as response:
        context = json.load(response)
        assert context['accountId'] == '2'
    tiers = ('from1', 'from10', 'from25', 'from50', 'from100', 'from250', 'from500')
    payload = {'original': dict(zip(tiers, fixture.jdbc('/prices'))), 'updated': dict(zip(tiers, price_range(start)))}
    request = Request(fixture.origin + '/api/prices/lamination/agency/11',
                      data=json.dumps(payload).encode(), method='PUT', headers={
                          'Content-Type': 'application/json',
                          context['csrfHeader']: context['csrfToken'],
                          'X-APE-Expected-Account': context['accountId'],
                          'X-APE-Expected-Account-Instance': context['accountInstanceUuid'],
                          'X-APE-Tariff-Instance': '00000002-0000-4000-8000-00000000000b',
                          'X-APE-Operation-Format': '1', 'Idempotency-Key': str(uuid.uuid4()),
                      })
    with client.open(request, timeout=5) as response:
        assert json.load(response)['operation']['state'] == 'APPLIED'


def check_conflicts(browser, fixture):
    page(browser, fixture.origin)
    open_editor(browser)
    fill(browser, 110)
    for draft, use_rebase in [(120, False), (130, True), (140, False)]:
        update_as_peer(fixture, draft)
        click(browser, SAVE)
        notice(browser, 'Другой сотрудник')
        buttons(browser, True, False)
        persisted_prices(browser, price_range(draft))
        if use_rebase:
            click(browser, '[data-agency-rebase]')
            assert values(browser) == price_range(110)
        elif draft == 120:
            click(browser, CANCEL)
        else:
            browser.escape()
        if not use_rebase:
            open_editor(browser)
            assert values(browser) == price_range(draft)
            fill(browser, 110)
    browser.escape()
    print('OK real 409, cancel, Escape, reopen, rebase and repeated conflict', flush=True)


def check_account(browser, origin, password):
    page(browser, origin)
    open_editor(browser)
    fill(browser, 160)
    login(browser, origin, 'admin-b', password)
    page(browser, origin)
    assert not browser.script("return !!document.querySelector(arguments[0]);", INPUTS)
    login(browser, origin, 'admin', password)
    page(browser, origin)
    browser.wait_for(f"return !!document.querySelector('{INPUTS}');")
    assert values(browser) == price_range(160)
    click(browser, CANCEL)
    print('OK account-scoped draft survives switching away and back', flush=True)


class Fixture:
    def __init__(self, process, marker, password, probe, app_port, monitor):
        self.process = process
        self.marker = marker
        self.password = password
        self.probe = probe
        self.origin = f'http://127.0.0.1:{app_port}'
        self.port = app_port
        self.monitor = f'http://127.0.0.1:{monitor}'

    def jdbc(self, command):
        request = Request(self.monitor + command, headers={'X-Fixture-Probe': self.probe})
        with urlopen(request, timeout=5) as response:
            return json.load(response)

    def until(self, command, condition):
        until = monotonic() + 8
        while monotonic() < until:
            value = self.jdbc(command)
            if condition(value):
                return value
            sleep(.025)
        raise AssertionError((command, value))


@contextmanager
def start_fixture(directory, marker, password, initial, legacy_classes=None, *, classic_calculators=False):
    report = next(Path('target/surefire-reports').glob('TEST-*AlphaPrintExpressApplicationTests*.xml'), None)
    if not report:
        raise RuntimeError('Run the isolated Maven context test first')
    cp = next(node.attrib['value'] for node in ET.parse(report).find('properties') if node.get('name') == 'java.class.path')
    if legacy_classes is not None:
        cp = os.pathsep.join([str(legacy_classes), *(entry for entry in cp.split(os.pathsep) if entry.endswith('.jar'))])
    source = Path(__file__).with_name('AgencyPricesFixture.java').resolve()
    log = directory / ('first.log' if initial else 'restarted.log')
    probe = secrets.token_urlsafe(24)
    with log.open('wb') as output:
        process = subprocess.Popen(['/usr/bin/java', '-Xmx320m', '-XX:+UseSerialGC', '-XX:ActiveProcessorCount=2',
                                    '-Dspring.devtools.restart.enabled=false', '-cp', cp, str(source),
                                    str(directory), marker, *(['classic-calculators'] if classic_calculators else [])],
                                   stdout=output, stderr=subprocess.STDOUT,
                                   env={'PATH': os.defpath, 'HOME': str(directory), 'LANG': 'C.UTF-8',
                                        'APE_AGENCY_FIXTURE_PASSWORD': password, 'APE_AGENCY_FIXTURE_PROBE': probe})
        try:
            deadline = monotonic() + 45
            while monotonic() < deadline:
                if process.poll() is not None:
                    raise RuntimeError(log.read_text()[-3200:])
                found = re.search(r'APE_AGENCY_FIXTURE ([a-f0-9]+) (\d+) (\d+) (\d+)', log.read_text())
                if found:
                    break
                sleep(.1)
            else:
                raise RuntimeError('Fixture did not attest its identity')
            tag, pid, port, monitor = found.groups()
            assert tag == marker and int(pid) == process.pid
            fixture = Fixture(process, marker, password, probe, port, monitor)
            assert fixture.jdbc('/pid') == process.pid
            with urlopen(fixture.origin + '/prices', timeout=5) as page_response:
                assert marker in page_response.read().decode()
            if initial:
                assert fixture.jdbc('/prices') == [40, 26, 24, 21, 19, 16, 14]
                assert fixture.jdbc('/standard') == fixture.jdbc('/prices')
                assert fixture.jdbc('/neighbor') == [45, 29, 25, 22, 20, 17, 15]
            yield fixture
        finally:
            process.terminate()
            try:
                process.wait(timeout=12)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()


def csrf(browser):
    return browser.script("""
        return {[document.querySelector('meta[name="_csrf_header"]').content]:
            document.querySelector('meta[name="_csrf"]').content};
    """)


@contextmanager
def closed_ingress(backend):
    class Gateway(BaseHTTPRequestHandler):
        def delegate(self):
            length = int(self.headers.get('Content-Length', '0'))
            body = self.rfile.read(length) if length else None
            headers = {key: value for key, value in self.headers.items()
                       if key.lower() not in {'host', 'connection', 'content-length'}}
            request = Request(backend.origin + self.path, data=body, headers=headers, method=self.command)
            try:
                response = urlopen(request, timeout=5)
            except HTTPError as denied:
                response = denied
            with response:
                payload = response.read()
                self.send_response(response.status)
                self.send_header('Content-Type', response.headers['Content-Type'])
                self.send_header('Content-Length', str(len(payload)))
                self.end_headers()
                self.wfile.write(payload)

        do_GET = delegate

        def do_PUT(self):
            path = unquote(urlsplit(self.path).path)
            if path.startswith('/api/prices/lamination/agency/'):
                self.send_response(503)
                self.send_header('Cache-Control', 'no-store')
                self.end_headers()
            else:
                self.delegate()

        do_POST = do_PUT

        def log_message(self, *_):
            pass

    with ThreadingHTTPServer(('127.0.0.1', 0), Gateway) as server:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            yield f'http://127.0.0.1:{server.server_port}'
        finally:
            server.shutdown()
            thread.join()


def restore_fixture(directory, restored):
    h2 = next(Path.home().glob('.m2/repository/com/h2database/h2/2.3.232/h2-2.3.232.jar'), None)
    if h2 is None:
        raise RuntimeError('The pinned H2 fixture driver is not installed')
    subprocess.run(['/usr/bin/java', '-cp', str(h2), 'org.h2.tools.Restore', '-file',
                    str(directory / 'before-writes.zip'), '-dir', str(restored)], check=True,
                   env={'PATH': os.defpath, 'HOME': str(restored), 'LANG': 'C.UTF-8'})


def assert_ingress_closed(proxy, marker):
    with urlopen(proxy + '/prices', timeout=5) as response:
        assert marker in response.read().decode()
    with urlopen(proxy + '/calculator/v2', timeout=5) as response:
        assert response.status == 200 and b'calculator-v2' in response.read()
    for method, suffix in [('PUT', ''), ('POST', '/operations/reconcile')]:
        request = Request(proxy + '/api/prices/lamination/agency/11' + suffix, data=b'{}', method=method)
        try:
            urlopen(request, timeout=5).close()
            raise AssertionError('The outside write gate accepted a modifying request')
        except HTTPError as denied:
            assert denied.code == 503 and denied.headers['Cache-Control'] == 'no-store'


def check_lost_journal(browser, directory, marker, password, pending, applied):
    with tempfile.TemporaryDirectory(prefix='ape-agency-browser-restored-') as name:
        restored = Path(name)
        restore_fixture(directory, restored)
        with start_fixture(restored, marker, password, False) as fixture, closed_ingress(fixture) as proxy:
            assert fixture.jdbc('/journal-count') == 0
            assert fixture.jdbc('/prices') == [40, 26, 24, 21, 19, 16, 14]
            assert_ingress_closed(proxy, marker)
            login(browser, fixture.origin, 'admin', password)
            page(browser, fixture.origin)
            for request in [applied, pending]:
                request['headers'].update(csrf(browser))
                assert deliver(browser, request) == [503, None]
                assert deliver(browser, request, 'POST') == [503, None]
            assert fixture.jdbc('/journal-count') == 0
            print('OK restored pre-write backup missing APPLIED/CLOSED stays closed at backend and test ingress', flush=True)


def check_legacy(directory, marker, password, legacy_classes):
    with tempfile.TemporaryDirectory(prefix='ape-agency-browser-legacy-') as name:
        restored = Path(name)
        restore_fixture(directory, restored)
        with start_fixture(restored, marker, password, False, legacy_classes) as fixture, closed_ingress(fixture) as proxy:
            listeners = []
            for table in ('/proc/net/tcp', '/proc/net/tcp6'):
                for line in Path(table).read_text().splitlines()[1:]:
                    columns = line.split()
                    address, port = columns[1].split(':')
                    if int(port, 16) == int(fixture.port) and columns[3] == '0A':
                        listeners.append(address)
            assert listeners and set(listeners) <= {'0100007F', '0000000000000000FFFF00000100007F'}, listeners
            assert_ingress_closed(proxy, marker)
            assert fixture.jdbc('/journal-count') == 0
            assert fixture.jdbc('/prices') == [40, 26, 24, 21, 19, 16, 14]
            print('OK legacy application behind closed ingress; backend listens only on loopback', flush=True)


def stop_blocked_writer(browser, snapshot, marker, password):
    with tempfile.TemporaryDirectory(prefix='ape-agency-browser-stopped-') as name:
        target = Path(name)
        restore_fixture(snapshot, target)
        with start_fixture(target, marker, password, False) as fixture:
            login(browser, fixture.origin, 'admin', password)
            page(browser, fixture.origin)
            fixture.jdbc('/allow')
            open_editor(browser)
            fill(browser, 211)
            holder = fixture.jdbc('/lock')
            click(browser, SAVE)
            fixture.until('/wait/' + str(holder), bool)
            draft = browser.script("""
                const id = document.querySelector('[data-agency-api]').dataset.actorInstance;
                return JSON.parse(sessionStorage.getItem('ape.prices.agency.' + id));
            """)
            assert draft['operation']
            fixture.process.kill()
            fixture.process.wait(timeout=10)
        with start_fixture(target, marker, password, False) as fresh:
            assert fresh.jdbc('/journal-count') == 0
            assert fresh.jdbc('/prices') == [40, 26, 24, 21, 19, 16, 14]
        print('OK stopping an attested blocked writer rolls back its operation and tariff', flush=True)


def main(legacy_classes, shared_navigation, check_shutdown):
    marker = uuid.uuid4().hex
    password = secrets.token_urlsafe(24)
    with tempfile.TemporaryDirectory(prefix='ape-agency-browser-') as name, tempfile.TemporaryDirectory() as profile:
        directory = Path(name)
        with firefox(Path(profile), extra_preferences={'layout.css.devPixelsPerPx': '1.0'}) as browser:
            with start_fixture(directory, marker, password, True) as fixture, viewport_fixture(int(fixture.port)) as proxy:
                origin = fixture.origin
                fixture.jdbc('/backup')
                login(browser, origin, 'admin', password)
                check_layout(browser, origin, proxy)
                page(browser, origin)
                open_editor(browser)
                fill(browser, 67)
                click(browser, SAVE)
                notice(browser, 'Результат сохранения не подтверждён')
                assert fixture.jdbc('/prices') == [40, 26, 24, 21, 19, 16, 14]
                fixture.jdbc('/allow')
                click(browser, RELOAD)
                notice(browser, 'Операция закрыта без записи')
                browser.escape()
                check_keyboard_reload(browser, origin)
                check_lost_responses(browser, fixture)
                applied = check_race(browser, fixture)
                pending = close_before_put(browser, fixture)
                check_conflicts(browser, fixture)
                check_account(browser, origin, password)
                if shared_navigation:
                    check_shared_header(browser, fixture, proxy)
                assert fixture.jdbc('/standard') == [40, 26, 24, 21, 19, 16, 14]
                assert fixture.jdbc('/neighbor') == [45, 29, 25, 22, 20, 17, 15]
            with start_fixture(directory, marker, password, False) as restarted:
                login(browser, restarted.origin, 'admin', password)
                page(browser, restarted.origin)
                pending['headers'].update(csrf(browser))
                assert deliver(browser, pending) == [503, None]
                restarted.jdbc('/allow')
                assert deliver(browser, pending) == [409, 'CLOSED']
                assert deliver(browser, pending, 'POST') == [200, 'CLOSED']
                assert restarted.jdbc('/prices') == price_range(140)
                print('OK AT-10 JVM restart leaves writing closed and retains the CLOSED operation', flush=True)
            check_lost_journal(browser, directory, marker, password, pending, applied)
            if legacy_classes is not None:
                check_legacy(directory, marker, password, legacy_classes)
            if check_shutdown:
                stop_blocked_writer(browser, directory, marker, password)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--legacy-classes', type=Path, help='Compiled baseline HEAD classes for the rollback topology')
    parser.add_argument('--skip-shared-navigation', action='store_true', help='Skip the separate 108-scenario navigation matrix')
    parser.add_argument('--stop-blocked-writer', action='store_true', help='Crash a blocked writer in an extra disposable fixture')
    options = parser.parse_args()
    main(options.legacy_classes.resolve(strict=True) if options.legacy_classes else None,
         not options.skip_shared_navigation, options.stop_blocked_writer)
