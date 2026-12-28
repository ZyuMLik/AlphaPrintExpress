"""Test Shakti rotation in two Firefox tabs on a disposable loopback fixture."""

from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
from threading import Thread
import time
from urllib.parse import urlsplit

from run_papers_v2_editor import Firefox


ROTATION = Path(__file__).resolve().parents[2] / "main/resources/static/js/papers-v2/shakti/rotation.mjs"
DRAFTS = Path(__file__).resolve().parents[1] / "resources/shakti-facts"
PAGE = b"""<!doctype html><html><head><meta charset="utf-8"><title>Shakti rotation lab</title>
<script type="module">
import {createShaktiFacts} from '/rotation.mjs';

const query = new URLSearchParams(location.search);
const suite = query.get('suite');
const revised = query.get('edition') === 'revised';
const engine = createShaktiFacts({
    ordinaryUrl: '/ordinary.json',
    specialUrl: '/special.json',
    databaseName: 'ape-shakti-test-' + suite,
    now: () => new Date('2026-11-23T10:00:00Z'),
    random: () => 0,
    fetchResource: async (url, options) => {
        const response = await fetch(url, options);
        if (url === '/ordinary.json' && revised && response.ok) {
            const doc = await response.json();
            return {ok: true, json: async () => ({
                ...doc, revision: 2, facts: [
                    ...doc.facts.slice(2, 4), {...doc.facts[4], id: 'SHK-999'},
                    doc.facts.find(fact => fact.id === 'SHK-042')
                ]
            })};
        }
        return response;
    }
});
const channel = new BroadcastChannel('ape-shakti-test-' + suite);
const results = new Map();
const enqueue = (id, method, args) => results.set(id, engine[method](...args));
channel.onmessage = ({data}) => enqueue(...data);

window.rotationLab = {
    engine, results,
    both(id, method, args) {
        channel.postMessage([id, method, args]);
        enqueue(id, method, args);
    }
};
</script></head><body></body></html>"""


class Fixture(BaseHTTPRequestHandler):
    def do_GET(self):
        path = urlsplit(self.path).path
        if path == "/":
            content = ("text/html; charset=utf-8", PAGE)
        else:
            file = {
                "/rotation.mjs": ("text/javascript", ROTATION),
                "/ordinary.json": ("application/json", DRAFTS / "ordinary.reviewed-draft.json"),
                "/special.json": ("application/json", DRAFTS / "special.reviewed-draft.json"),
            }.get(path)
            if file is None:
                self.send_error(404)
                return
            content = (file[0], file[1].read_bytes())
        mime, body = content
        self.send_response(200)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *_args):
        pass


@contextmanager
def firefox(profile, *, extra_preferences=None):
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        port = reservation.getsockname()[1]
    preferences = {
        "marionette.port": port,
        "browser.startup.page": 0,
        "browser.newtabpage.enabled": False,
        "network.proxy.type": 1,
        "network.proxy.socks": "127.0.0.1",
        "network.proxy.socks_port": 9,
        "network.proxy.socks_remote_dns": True,
        "network.proxy.no_proxies_on": "127.0.0.1",
        "network.trr.mode": 5,
        "toolkit.telemetry.enabled": False,
    }
    preferences.update(extra_preferences or {})
    profile.joinpath("user.js").write_text("".join(
        f"user_pref({json.dumps(key)}, {json.dumps(value)});\n" for key, value in preferences.items()
    ), encoding="utf-8")
    env = {"PATH": os.defpath, "HOME": str(profile), "LANG": "C.UTF-8", "MOZ_CRASHREPORTER_DISABLE": "1"}
    with subprocess.Popen(["firefox", "--headless", "--no-remote", "--marionette", "--profile", profile],
                          env=env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL) as process:
        try:
            for _ in range(150):
                try:
                    connection = socket.create_connection(("127.0.0.1", port), timeout=.2)
                    break
                except OSError:
                    if process.poll() is not None:
                        raise RuntimeError("Firefox exited before Marionette started") from None
                    time.sleep(.1)
            else:
                raise RuntimeError("Firefox Marionette did not start")
            with connection:
                connection.settimeout(40)
                with connection.makefile("rwb") as stream:
                    yield Firefox(stream)
        finally:
            if process.poll() is None:
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def navigate(browser, url):
    browser.command("WebDriver:Navigate", {"url": url})
    browser.wait_for("return Boolean(window.rotationLab);")


def switch(browser, window):
    browser.command("WebDriver:SwitchToWindow", {"handle": window})


def two_tabs(browser, origin, left, right):
    first = browser.command("WebDriver:GetWindowHandle")["value"]
    navigate(browser, origin + "/?" + left)
    second = browser.command("WebDriver:NewWindow", {"type": "tab"})["handle"]
    switch(browser, second)
    navigate(browser, origin + "/?" + right)
    return first, second


def result(browser, method, *args):
    reply = browser.script("""
        const [method, args, done] = arguments;
        window.rotationLab.engine[method](...args).then(done, error => done({error: error.message}));
    """, method, args, asynchronous=True)
    assert "error" not in reply, reply
    return reply


def shows(browser, count, method="reserveNext"):
    reply = browser.script("""
        const [count, method, done] = arguments;
        (async () => {
            const {engine} = window.rotationLab;
            const facts = [];
            for (let i = 0; i < count; i++) {
                const selection = await engine[method]();
                if (selection.status !== 'reserved') {
                    throw new Error('expected reservation, got ' + JSON.stringify(selection));
                }
                const confirmation = await engine.confirm(selection.token);
                if (confirmation.status !== 'confirmed') {
                    throw new Error('expected confirmation, got ' + JSON.stringify(confirmation));
                }
                facts.push(selection);
            }
            return facts;
        })().then(done, error => done({error: error.message}));
    """, count, method, asynchronous=True)
    assert isinstance(reply, list), reply
    return reply


def concurrent(browser, tabs, identifier, action, *args):
    switch(browser, tabs[0])
    browser.script("window.rotationLab.both(arguments[0], arguments[1], arguments[2]);",
                   identifier, action, args)
    results = []
    for tab in tabs:
        switch(browser, tab)
        browser.wait_for("return window.rotationLab.results.has(" + json.dumps(identifier) + ");")
        selected = browser.script("""
            const [identifier, done] = arguments;
            window.rotationLab.results.get(identifier).then(done, error => done({error: error.message}));
        """, identifier, asynchronous=True)
        assert "error" not in selected, selected
        results.append(selected)
    return results


def winner(results):
    assert sorted(item["status"] for item in results) == ["busy", "reserved"], results
    return next(item for item in results if item["status"] == "reserved")


def check_two_tabs(browser, origin):
    tabs = two_tabs(browser, origin, "suite=threshold", "suite=threshold")
    daily = winner(concurrent(browser, tabs, "daily-choice", "reserveDaily"))
    daily_id = daily["fact"]["id"]
    confirms = concurrent(browser, tabs, "daily-confirm", "confirm", daily["token"])
    assert sorted(item["status"] for item in confirms) == ["already-confirmed", "confirmed"]
    counted = shows(browser, 23)
    assert all(selection["kind"] == "ordinary" for selection in counted)
    switch(browser, tabs[0])
    navigate(browser, origin + "/?suite=threshold&office=marksa")
    replay = result(browser, "reserveDaily")
    assert replay["fact"]["id"] == daily_id and replay["status"] == "replay"

    twenty_fifth = winner(concurrent(browser, tabs, "twenty_fifth", "reserveNext"))
    assert twenty_fifth["kind"] == "ordinary"
    assert result(browser, "confirm", twenty_fifth["token"])["status"] == "confirmed"
    special = winner(concurrent(browser, tabs, "special", "reserveNext"))
    assert special["kind"] == "special"
    assert special["fact"]["id"] == "SHK-SP-001" and special["fact"]["shakti_comment"]
    assert result(browser, "confirm", special["token"])["status"] == "confirmed"
    ordinary_ids = {daily_id, *(item["fact"]["id"] for item in counted), twenty_fifth["fact"]["id"]}
    assert len(ordinary_ids) == 25
    print("PASS two tabs reserve, deduplicate confirmation, and serialize confirmed displays 25 and 26",
          flush=True)
    return daily_id, ordinary_ids


def check_revisions(browser, origin):
    first, second = two_tabs(browser, origin, "suite=revision", "suite=revision&edition=revised")
    switch(browser, first)
    assert shows(browser, 1, "reserveDaily")[0]["fact"]["id"] == "SHK-001"
    outstanding = result(browser, "reserveNext")
    assert outstanding["status"] == "reserved" and outstanding["fact"]["id"] == "SHK-002"

    switch(browser, second)
    removed_daily = result(browser, "reserveDaily")
    assert removed_daily["reason"] == "daily-unavailable", removed_daily
    switch(browser, first)
    assert result(browser, "confirm", outstanding["token"])["status"] == "inactive"
    assert result(browser, "reserveNext")["reason"] == "ordinary-unavailable"

    switch(browser, second)
    assert [item["fact"]["id"] for item in shows(browser, 3)] == ["SHK-003", "SHK-004", "SHK-999"]
    print("PASS publication revisions retire a pinned and a reserved ID across two tabs", flush=True)


def check_reopened_profile(browser, origin, daily_id, seen_ordinary):
    navigate(browser, origin + "/?suite=threshold")
    daily = result(browser, "reserveDaily")
    assert daily["fact"]["id"] == daily_id and daily["status"] == "replay"
    first, *rest = shows(browser, 25)
    assert first["kind"] == "ordinary" and first["fact"]["id"] not in seen_ordinary
    assert all(selection["kind"] == "ordinary" for selection in rest)
    next_special = shows(browser, 1)[0]
    assert next_special["fact"]["id"] == "SHK-SP-002"
    print("PASS confirmed daily state, counter and both histories survive Firefox restart", flush=True)


def check_write_failure(browser, origin):
    navigate(browser, origin + "/?suite=write-failure")
    assert shows(browser, 1)[0]["fact"]["id"] == "SHK-001"
    second = result(browser, "reserveNext")
    assert second["fact"]["id"] == "SHK-002"
    failed = browser.script("""
        const [token, done] = arguments;
        (async () => {
            const put = IDBObjectStore.prototype.put;
            IDBObjectStore.prototype.put = () => { throw new DOMException('Test failure', 'QuotaExceededError'); };
            try {
                return await window.rotationLab.engine.confirm(token);
            } finally {
                IDBObjectStore.prototype.put = put;
            }
        })().then(done, error => done({error: error.message}));
    """, second["token"], asynchronous=True)
    assert failed["reason"] == "storage-unavailable" and failed["fact"]["id"] == "SHK-042", failed
    assert result(browser, "reserveNext")["status"] == "busy"
    assert result(browser, "confirm", second["token"])["status"] == "confirmed"
    assert result(browser, "confirm", second["token"])["status"] == "already-confirmed"
    assert shows(browser, 1)[0]["fact"]["id"] == "SHK-003"
    print("PASS a failed write leaves the last durable history intact and confirmation can retry", flush=True)


def check_native_migration(browser, origin):
    navigate(browser, origin + "/?suite=migration")
    seeded = browser.script("""
        const done = arguments[0];
        const request = indexedDB.open('ape-shakti-test-migration', 1);
        request.onupgradeneeded = () => request.result.createObjectStore('rotation');
        request.onerror = () => done(false);
        request.onsuccess = () => {
            const db = request.result;
            db.onversionchange = () => db.close();
            const tx = db.transaction('rotation', 'readwrite');
            tx.objectStore('rotation').put({
                version: 1, ordinaryCount: 24,
                daily: {day: '2099-01-01', kind: 'ordinary', id: 'SHK-001'},
                ordinary: {known: ['SHK-001', 'SHK-002'], seen: ['SHK-001'], last: 'SHK-001'},
                special: {known: ['SHK-SP-001', 'SHK-SP-002'], seen: ['SHK-SP-001'], last: 'SHK-SP-001'}
            }, 'state');
            tx.oncomplete = () => done(true);
            tx.onabort = () => done(false);
        };
    """, asynchronous=True)
    assert seeded
    selection = shows(browser, 1, "reserveDaily")[0]
    assert selection["fact"]["id"] == "SHK-002"
    assert shows(browser, 1)[0]["fact"]["id"] == "SHK-SP-002"
    rejected = browser.script("""
        const done = arguments[0];
        const old = indexedDB.open('ape-shakti-test-migration', 1);
        old.onerror = () => done(old.error.name);
        old.onsuccess = () => { old.result.close(); done('opened'); };
    """, asynchronous=True)
    assert rejected == "VersionError", rejected
    print("PASS native IndexedDB migration preserves history and rejects version 1 writers", flush=True)


def main():
    with ThreadingHTTPServer(("127.0.0.1", 0), Fixture) as server, \
            tempfile.TemporaryDirectory(prefix="ape-shakti-firefox-") as profile:
        thread = Thread(target=server.serve_forever, daemon=True)
        thread.start()
        origin = "http://127.0.0.1:" + str(server.server_address[1])
        try:
            with firefox(Path(profile)) as browser:
                daily_id, ordinary_ids = check_two_tabs(browser, origin)
                check_revisions(browser, origin)
                check_write_failure(browser, origin)
                check_native_migration(browser, origin)
            with firefox(Path(profile)) as browser:
                check_reopened_profile(browser, origin, daily_id, ordinary_ids)
        finally:
            server.shutdown()
            thread.join()


if __name__ == "__main__":
    main()
