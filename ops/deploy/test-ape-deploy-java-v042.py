#!/usr/bin/env python3
"""APE Deploy 0.4.2 — DIAGNOSTIC REAL Spring Boot on LOCAL synthetic MySQL only.

Does NOT modify or control systemd, the existing 8088/8089 apps,
VPS, proxy, MySQL schema, or repository. Verifies process lifecycle and
atomic release-link rollback using identical 1.5.0 application bytes.
"""
import hashlib
import http.client
import os
import re
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import zipfile
from pathlib import Path

PROJECT = Path(__file__).resolve().parents[2]
JAR = PROJECT / 'target/AlphaPrintExpress-1.5.0.jar'
LAB_HOST = '127.0.0.1'
LAB_DB_PORT = 13309
LAB_HTTP_PORT = 18089
LAB_DB = 'ape_v2_dev'
DATASOURCE = ('jdbc:mysql://127.0.0.1:13309/ape_v2_dev'
              '?useSSL=false&serverTimezone=UTC')


def require(ok, message):
    if not ok:
        raise RuntimeError('STOP: ' + message)


def available(port):
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.settimeout(2)
        return s.connect_ex((LAB_HOST, port)) == 0


def jar_check(path):
    require(path.is_file() and not path.is_symlink() and path.stat().st_size > 1024,
            'missing or invalid 1.5.0 JAR')
    with zipfile.ZipFile(str(path)) as archive:
        names = set(archive.namelist())
        for name in ('META-INF/MANIFEST.MF',
                     'BOOT-INF/classes/templates/papers/v2/index.html',
                     'BOOT-INF/classes/static/css/papers-v2.css'):
            require(name in names, 'missing JAR resource ' + name)
        manifest = archive.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace')
        require(re.search(r'^Implementation-Version: 1\.5\.0\s*$', manifest, re.M),
                'this fixture requires APE 1.5.0')
    h = hashlib.sha256()
    with path.open('rb') as f:
        while True:
            b = f.read(1024 * 1024)
            if not b:
                break
            h.update(b)
    return h.hexdigest()


def probe():
    """No redirects or proxy settings; check actual local app, not a cached page."""
    try:
        con = http.client.HTTPConnection(LAB_HOST, LAB_HTTP_PORT, timeout=1.5)
        con.request('GET', '/papers')
        resp = con.getresponse()
        body = resp.read(180000)
        good_page = resp.status == 200 and b'papers-v2.css' in body
        con.close()
        if not good_page:
            return False
        con = http.client.HTTPConnection(LAB_HOST, LAB_HTTP_PORT, timeout=1.5)
        con.request('GET', '/api/paperLogs')
        resp = con.getresponse()
        authenticated = resp.status in (401, 302)
        resp.read(8192)
        con.close()
        return authenticated
    except (OSError, http.client.HTTPException):
        return False


class Runner:
    def __init__(self, root, username, password):
        self.root = root
        self.releases = root / 'releases'
        self.releases.mkdir(mode=0o700)
        self.link = root / 'ape.jar'
        self.proc = None
        self.log = None
        self.env = dict(os.environ)
        for key in list(self.env):
            if key.startswith(('SPRING_', 'APE_', 'LAB_DB_', 'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS')):
                self.env.pop(key, None)
        # Standalone short-lived remember-me key, never loaded from lab or production.
        # Stable across this harness's start/switch/rollback tests.
        self.env['APE_REMEMBER_ME_KEY'] = secrets.token_urlsafe(48)
        self.env['SPRING_DATASOURCE_URL'] = DATASOURCE
        self.env['SPRING_DATASOURCE_USERNAME'] = username
        self.env['SPRING_DATASOURCE_PASSWORD'] = password
        self.env['SPRING_JPA_HIBERNATE_DDL_AUTO'] = 'validate'
        self.env['SPRING_SQL_INIT_MODE'] = 'never'
        self.env['SPRING_FLYWAY_ENABLED'] = 'false'
        self.env['APE_PAPERS_VIEW_MODE'] = 'v2'
        self.env['APE_PAPERS_WRITE_MODE'] = 'protected'
        self.env['APE_PAPERS_PROTECTED_EDITOR_ENABLED'] = 'true'
        self.env['APE_PAPERS_PROTECTED_EDITOR_LEGACY_WRITERS_DRAINED'] = 'true'

    def switch(self, jar):
        require(jar.is_file() and jar.parent == self.releases,
                'refusing to switch outside LAB releases')
        nxt = self.root / '.ape.jar.next'
        require(not nxt.exists() and not nxt.is_symlink(), 'stale next link')
        nxt.symlink_to(jar)
        os.replace(str(nxt), str(self.link))

    def start(self, inject_failure=False):
        require(self.proc is None and self.link.is_symlink(), 'invalid process state')
        require(not available(LAB_HTTP_PORT), 'test port already occupied')
        self.log = (self.root / 'java-startup.log').open('ab')
        os.chmod(self.root / 'java-startup.log', 0o600)
        cmd = [shutil.which('java') or 'java', '-Xmx384m', '-jar', str(self.link),
               '--server.address=127.0.0.1',
               '--server.port=' + str(LAB_HTTP_PORT),
               '--spring.jpa.hibernate.ddl-auto=validate',
               '--spring.sql.init.mode=never',
               '--spring.flyway.enabled=false',
               '--ape.papers.view-mode=' + ('INVALID-LAB-MODE' if inject_failure else 'v2'),
               '--ape.papers.write-mode=protected',
               '--ape.papers.protected-editor.enabled=true',
               '--ape.papers.protected-editor.legacy-writers-drained=true']
        self.proc = subprocess.Popen(cmd, cwd=str(PROJECT), env=self.env,
                                     stdin=subprocess.DEVNULL,
                                     stdout=self.log, stderr=subprocess.STDOUT,
                                     start_new_session=True, close_fds=True)
        self.log.close()
        self.log = None

    def healthy(self, seconds=55):
        until = time.monotonic() + seconds
        while time.monotonic() < until:
            if self.proc.poll() is not None:
                return False
            if probe():
                return True
            time.sleep(0.5)
        return False

    def diagnose(self):
        """Safe failure summary: no secrets, log lines, JDBC URLs or cookies."""
        print('=== SAFE JAVA LAB DIAGNOSTIC ===', flush=True)
        if self.proc is None:
            print('Java process: not started', flush=True)
        else:
            rc = self.proc.poll()
            print('Java process: ' + ('running' if rc is None else 'exited rc=' + str(rc)), flush=True)

        for path in ('/papers', '/api/paperLogs'):
            try:
                con = http.client.HTTPConnection(LAB_HOST, LAB_HTTP_PORT, timeout=2)
                con.request('GET', path)
                resp = con.getresponse()
                data = resp.read(180000 if path == '/papers' else 8192)
                code = resp.status
                con.close()
                print('HTTP ' + path + ': ' + str(code), flush=True)
                if path == '/papers':
                    print('Papers v2 stylesheet present: ' +
                          str(b'papers-v2.css' in data), flush=True)
            except (OSError, http.client.HTTPException) as exc:
                print('HTTP ' + path + ': unavailable (' +
                      type(exc).__name__ + ')', flush=True)

        logpath = self.root / 'java-startup.log'
        if logpath.exists():
            content = logpath.read_text(encoding='utf-8', errors='replace')
            causes = re.findall(r'Caused by:\s+([A-Za-z_$][\w.$]+)', content)
            causes = list(dict.fromkeys(causes))[-8:]
            print('Exception classes: ' + (', '.join(causes) if causes else 'none found'),
                  flush=True)
            patterns = (
                ('Datasource connection failure', r'Communications link failure|Connection refused'),
                ('Database authentication failure', r'Access denied for user'),
                ('Database schema mismatch', r'Schema-validation|missing table|missing column'),
                ('Invalid app configuration', r'IllegalStateException|APPLICATION FAILED TO START'),
                ('Missing remember-me configuration', r'Could not resolve placeholder.*APE_REMEMBER_ME_KEY|APE_REMEMBER_ME_KEY.*not.*set'),
                ('Bind failure', r'Port .* was already in use|BindException'),
                ('Java memory failure', r'OutOfMemoryError'),
            )
            for label, pattern in patterns:
                if re.search(pattern, content, re.I):
                    print('Detected: ' + label, flush=True)
        else:
            print('Java startup log: not found', flush=True)
        print('=== END SAFE DIAGNOSTIC ===', flush=True)

    def stop(self):
        proc = self.proc
        self.proc = None
        if proc is None:
            return
        if proc.poll() is None:
            try:
                os.killpg(proc.pid, signal.SIGTERM)
            except ProcessLookupError:
                pass
            try:
                proc.wait(timeout=12)
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(proc.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                proc.wait(timeout=5)
        require(not available(LAB_HTTP_PORT), 'lab port remained occupied')


def main():
    require(os.geteuid() != 0, 'never run with sudo/root')
    require(len(sys.argv) == 1, 'this test takes no arguments')
    user = os.environ.get('LAB_DB_USERNAME', '')
    password = os.environ.get('LAB_DB_PASSWORD', '')
    require(bool(user and password), 'lab database credentials missing')
    require(available(LAB_DB_PORT), 'local synthetic MySQL :13309 unavailable')
    require(available(8089), 'existing lab APE :8089 unavailable')
    require(not available(LAB_HTTP_PORT), 'lab Java port :18089 is in use')
    require(shutil.which('java'), 'Java executable unavailable')
    checksum = jar_check(JAR)
    print('=== REAL SPRING BOOT LAB PREFLIGHT ===', flush=True)
    print('Source JAR: AlphaPrintExpress-1.5.0.jar', flush=True)
    print('Local lab: 127.0.0.1:13309/ape_v2_dev', flush=True)
    print('Existing APE :8089: untouched', flush=True)
    print('Private Java test port: 127.0.0.1:18089', flush=True)
    print('No systemd, SSH, VPS or DB writes are performed by the test harness.', flush=True)
    with tempfile.TemporaryDirectory(prefix='ape-deploy-java-lab-', dir='/tmp') as directory:
        root = Path(directory)
        os.chmod(str(root), 0o700)
        lab = Runner(root, user, password)
        old = lab.releases / 'ape-1.5.0-base.jar'
        new = lab.releases / 'ape-1.5.0-next.jar'
        bad = lab.releases / 'ape-1.5.0-fault.jar'
        for f in (old, new, bad):
            shutil.copyfile(str(JAR), str(f))
            require(jar_check(f) == checksum, 'staged release checksum mismatch')
        lab.switch(old)
        try:
            print('=== START ORIGINAL REAL JAVA ===', flush=True)
            lab.start()
            require(lab.healthy(), 'original Spring Boot did not become healthy')
            print('REAL JAVA INITIAL HEALTH: PASS', flush=True)
            lab.stop()
            lab.switch(new)
            lab.start()
            require(lab.healthy(), 'healthy candidate Spring Boot did not become ready')
            print('REAL JAVA HEALTHY SWITCH: PASS', flush=True)
            lab.stop()
            lab.switch(bad)
            lab.start(inject_failure=True)
            require(not lab.healthy(seconds=18),
                    'fault-injected candidate unexpectedly appeared healthy')
            print('REAL JAVA BAD CANDIDATE: DETECTED', flush=True)
            lab.stop()
            lab.switch(new)
            lab.start()
            require(lab.healthy(), 'previous Java failed to recover after rollback')
            print('REAL JAVA ROLLBACK: PASS', flush=True)
            # Verify no stale accidental port in the initial lab APE.
            require(available(8089), 'existing APE :8089 unexpectedly stopped')
            print('ORIGINAL LAB APE UNTOUCHED: PASS', flush=True)
        except Exception:
            lab.diagnose()
            raise
        finally:
            lab.stop()
    print('ALL REAL JAVA LAB TESTS: PASS', flush=True)
    print('LAB JAVA PROCESSES AND FILES: CLEANED', flush=True)


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, OSError, zipfile.BadZipFile) as exc:
        print(str(exc), file=sys.stderr)
        print('REAL JAVA LAB TEST: FAILED; existing 8088/8089 services were not managed.', file=sys.stderr)
        sys.exit(1)
