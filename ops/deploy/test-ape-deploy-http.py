#!/usr/bin/env python3
"""APE Deploy 0.3: isolated real loopback HTTP/process lifecycle rehearsal.

A toy HTTP process, not Java or systemd. No SSH, Docker, MySQL or production.
"""
import hashlib
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
FIXTURE = HERE / 'ape-http-fixture.py'


def require(ok, message):
    if not ok:
        raise AssertionError(message)


def make_candidate(path, version, schema_change=False):
    with zipfile.ZipFile(str(path), 'w') as z:
        meta = ('Manifest-Version: 1.0\nImplementation-Version: {}\n'
                'APE-Schema-Change: {}\n').format(version, 'yes' if schema_change else 'no')
        z.writestr('META-INF/MANIFEST.MF', meta)
        z.writestr('BOOT-INF/classes/templates/papers/v2/index.html', '<p>lab</p>')
        z.writestr('BOOT-INF/classes/static/css/papers-v2.css', '.test{}')
    return hashlib.sha256(path.read_bytes()).hexdigest()


def inspect_candidate(jar, wanted_sha):
    require(re.fullmatch('[a-f0-9]{64}', wanted_sha) is not None, 'invalid checksum format')
    require(jar.is_file() and not jar.is_symlink(), 'invalid candidate')
    require(hashlib.sha256(jar.read_bytes()).hexdigest() == wanted_sha, 'checksum mismatch')
    with zipfile.ZipFile(str(jar)) as z:
        names = set(z.namelist())
        for entry in ('META-INF/MANIFEST.MF',
                      'BOOT-INF/classes/templates/papers/v2/index.html',
                      'BOOT-INF/classes/static/css/papers-v2.css'):
            require(entry in names, 'missing release resource')
        manifest = z.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace')
        require('APE-Schema-Change: no' in manifest, 'schema-changing release rejected')
        m = re.search(r'^Implementation-Version:\s*([^\r\n]+)', manifest, re.M)
        require(m is not None, 'version missing')
        version = m.group(1).strip()
        require(re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+', version) is not None, 'unsafe version')
    return version


class Lab:
    def __init__(self, root):
        self.root = root
        self.releases = root / 'releases'
        self.link = root / 'ape.jar'
        self.proc = None
        self.releases.mkdir()
        (root / '.ape-deploy-http-lab').touch()
        require(str(root).startswith('/tmp/ape-deploy-http-lab-'), 'unsafe fixture location')

    def switch(self, jar):
        require(jar.parent == self.releases and jar.is_file(), 'candidate outside releases')
        tmp = self.root / '.ape.jar.next'
        require(not tmp.exists() and not tmp.is_symlink(), 'temporary link collision')
        tmp.symlink_to(jar)
        os.replace(str(tmp), str(self.link))

    def stop(self):
        if self.proc is not None:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=4)
            except subprocess.TimeoutExpired:
                self.proc.kill()
                self.proc.wait(timeout=4)
            self.proc = None
        portfile = self.root / '.port'
        if portfile.exists():
            portfile.unlink()

    def start(self):
        require(self.proc is None, 'process already running')
        self.proc = subprocess.Popen(
            [sys.executable, str(FIXTURE), '--root', str(self.root)],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            close_fds=True)

    def healthy(self):
        # A real HTTP probe with bounded startup polling; 401 is a valid auth response.
        portfile = self.root / '.port'
        for _ in range(30):
            if self.proc is None or self.proc.poll() is not None:
                return False
            if portfile.is_file():
                try:
                    port = int(portfile.read_text().strip())
                    url = 'http://127.0.0.1:{}'.format(port)
                    with urllib.request.urlopen(url + '/papers', timeout=0.5) as response:
                        data = response.read()
                        if response.status != 200 or b'papers-v2.css' not in data:
                            return False
                    try:
                        urllib.request.urlopen(url + '/api/paperLogs', timeout=0.5)
                        return False  # unexpected public API access
                    except urllib.error.HTTPError as err:
                        return err.code == 401
                except (OSError, ValueError, urllib.error.URLError):
                    pass
            time.sleep(0.1)
        return False

    def deploy(self, candidate, checksum):
        require(self.link.is_symlink(), 'active release is not symlink')
        old = self.link.resolve(strict=True)
        require(old.parent == self.releases, 'unexpected old release')
        version = inspect_candidate(candidate, checksum)
        new = self.releases / ('ape-' + version + '.jar')
        require(not new.exists(), 'release already staged')
        require(self.healthy(), 'existing release unhealthy; stop')
        # Atomic staging + switch; no DB operations or real systemd.
        temp = self.releases / ('.staged-' + version)
        require(not temp.exists(), 'staged path collision')
        temp.write_bytes(candidate.read_bytes())
        require(hashlib.sha256(temp.read_bytes()).hexdigest() == checksum, 'staged checksum mismatch')
        os.replace(str(temp), str(new))
        self.stop()
        self.switch(new)
        try:
            self.start()
            if not self.healthy():
                raise RuntimeError('candidate failed HTTP/process health')
        except Exception:
            self.stop()
            self.switch(old)
            self.start()
            require(self.healthy(), 'CRITICAL: previous app not healthy after rollback')
            print('REAL HTTP LAB ROLLBACK: PASS')
            return False
        return True


def main():
    require(os.geteuid() != 0, 'do not run this fixture as root')
    require(FIXTURE.is_file(), 'missing HTTP fixture')
    print('=== LIVE LOOPBACK HTTP + PROCESS REHEARSAL ===', flush=True)
    with tempfile.TemporaryDirectory(prefix='ape-deploy-http-lab-', dir='/tmp') as d:
        root = Path(d)
        lab = Lab(root)
        try:
            jars = {}
            sums = {}
            for version in ('1.5.0', '1.5.1', '1.5.2', '1.5.3', '1.5.4'):
                jars[version] = root / ('candidate-' + version + '.jar')
                sums[version] = make_candidate(jars[version], version, schema_change=(version == '1.5.4'))
            base = lab.releases / 'ape-1.5.0.jar'
            base.write_bytes(jars['1.5.0'].read_bytes())
            lab.switch(base)
            lab.start()
            require(lab.healthy(), 'initial HTTP service failed to start')
            print('REAL HTTP INITIAL HEALTH: PASS')

            require(lab.deploy(jars['1.5.1'], sums['1.5.1']), 'valid candidate was rejected')
            require(lab.link.resolve() == lab.releases / 'ape-1.5.1.jar', 'bad active version')
            print('REAL HTTP HEALTHY DEPLOY: PASS')

            require(not lab.deploy(jars['1.5.2'], sums['1.5.2']), 'HTTP 503 accepted')
            require(lab.link.resolve() == lab.releases / 'ape-1.5.1.jar', 'rollback not switched')
            print('REAL HTTP 503 ROLLBACK: PASS')

            require(not lab.deploy(jars['1.5.3'], sums['1.5.3']), 'process crash accepted')
            require(lab.link.resolve() == lab.releases / 'ape-1.5.1.jar', 'crash rollback not switched')
            print('PROCESS CRASH ROLLBACK: PASS')

            try:
                lab.deploy(jars['1.5.4'], sums['1.5.4'])
                raise AssertionError('migration release accepted')
            except AssertionError as err:
                require(str(err) == 'schema-changing release rejected', 'unexpected migration test error')
            require(lab.healthy(), 'migration refusal damaged service')
            print('SCHEMA-CHANGING RELEASE REFUSAL: PASS')

            try:
                lab.deploy(jars['1.5.4'], '0' * 64)
                raise AssertionError('wrong hash accepted')
            except AssertionError as err:
                require(str(err) == 'checksum mismatch', 'unexpected hash test error')
            print('WRONG CHECKSUM REFUSAL: PASS')
            print('ALL REAL-HTTP LAB TESTS: PASS')
        finally:
            lab.stop()
    print('LAB HTTP PROCESS AND TEMP FILES: CLEANED')


if __name__ == '__main__':
    main()
