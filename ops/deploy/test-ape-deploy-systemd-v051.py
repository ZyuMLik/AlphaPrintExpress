#!/usr/bin/env python3
"""APE Deploy 0.5.1: real isolated systemd/Java trial, LOCAL only, no production access.

Launches exactly one temporary unit ape-deploy-lab-v051.service at 127.0.0.1:18089,
using only synthetic MySQL 127.0.0.1:13309/ape_v2_dev. Refuses an existing unit.
"""
import fcntl
import json
import hashlib
import http.client
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import zipfile

BASE = Path(__file__).resolve().parents[2]
JAR = BASE / 'target/AlphaPrintExpress-1.5.0.jar'
CTRL = Path(__file__).with_name('ape-deploy-v051-systemd-control.sh')
LAUNCHER = Path(__file__).with_name('ape-deploy-v051-java-launch.py')
UNIT = 'ape-deploy-lab-v051.service'
PORT = 18089
DATA_URL = 'jdbc:mysql://127.0.0.1:13309/ape_v2_dev?useSSL=false&serverTimezone=UTC'


def check(ok, message):
    if not ok:
        raise RuntimeError('STOP: ' + message)


def available(port):
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=1):
            return True
    except OSError:
        return False


def call(*args, check_exit=True):
    return subprocess.run(args, check=check_exit, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)


def control(action, root, user):
    result = call('sudo', 'bash', str(CTRL), action, str(root), user)
    if action in ('setup', 'teardown'):
        print(result.stdout.strip(), flush=True)


def active():
    result = call('systemctl', 'is-active', UNIT, check_exit=False)
    return result.returncode == 0 and result.stdout.strip() == 'active'


def systemd_pid():
    result = call('systemctl', 'show', UNIT, '-p', 'MainPID', '--value', check_exit=False)
    value = result.stdout.strip()
    return int(value) if result.returncode == 0 and value.isdecimal() else 0


def health():
    if not active() or not systemd_pid():
        return False
    try:
        connection = http.client.HTTPConnection('127.0.0.1', PORT, timeout=2)
        connection.request('GET', '/papers')
        response = connection.getresponse()
        body = response.read(180000)
        good = response.status == 200 and b'papers-v2.css' in body
        connection.close()
        if not good:
            return False
        connection = http.client.HTTPConnection('127.0.0.1', PORT, timeout=2)
        connection.request('GET', '/api/paperLogs')
        response = connection.getresponse()
        auth = response.status in (401, 302)
        response.read(8192)
        connection.close()
        return auth
    except (OSError, http.client.HTTPException):
        return False


def wait_health(seconds=75):
    until = time.monotonic() + seconds
    good_since = None
    while time.monotonic() < until:
        if health():
            if good_since is None:
                good_since = time.monotonic()
            if time.monotonic() - good_since >= 2:
                return True
        else:
            good_since = None
        time.sleep(0.8)
    return False


def wait_down(seconds=25):
    until = time.monotonic() + seconds
    while time.monotonic() < until:
        if not active() and systemd_pid() == 0 and not available(PORT):
            return True
        time.sleep(0.5)
    return False


def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            h.update(block)
    return h.hexdigest()


def assert_jar():
    check(JAR.is_file() and not JAR.is_symlink() and JAR.stat().st_size > 1024,
          'source JAR missing/invalid')
    with zipfile.ZipFile(JAR) as z:
        manifest = z.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace')
        check(re.search(r'^Implementation-Version: 1\.5\.0\s*$', manifest, re.M),
              'unexpected app version')
        check('BOOT-INF/classes/static/css/papers-v2.css' in z.namelist(),
              'expected APE resources missing')


def write_lab_config(root):
    username = os.environ.get('LAB_DB_USERNAME', '')
    password = os.environ.get('LAB_DB_PASSWORD', '')
    check(bool(username and password), 'missing LAB_DB_* credentials')
    values = {
        'SPRING_DATASOURCE_URL': DATA_URL,
        'SPRING_DATASOURCE_USERNAME': username,
        'SPRING_DATASOURCE_PASSWORD': password,
        'SPRING_JPA_HIBERNATE_DDL_AUTO': 'validate',
        'SPRING_SQL_INIT_MODE': 'never',
        'SPRING_FLYWAY_ENABLED': 'false',
        'APE_REMEMBER_ME_KEY': secrets.token_urlsafe(48),
    }
    path = root / 'lab.json'
    with path.open('x', encoding='utf-8') as stream:
        json.dump(values, stream, ensure_ascii=True)
    path.chmod(0o600)
    # Lab user owns private 0700 directory; never log the contents.
    check(LAUNCHER.is_file() and not LAUNCHER.is_symlink(), 'missing lab Java launcher')
    launcher = root / 'launch.py'
    shutil.copyfile(LAUNCHER, launcher)
    launcher.chmod(0o700)


def switch(root, dest):
    check(dest.is_dir() and dest.parent == root / 'releases' and not dest.is_symlink(),
          'invalid lab release target')
    nextlink = root / '.current.next'
    check(not nextlink.exists() and not nextlink.is_symlink(), 'unexpected switch pending')
    nextlink.symlink_to(dest)
    os.replace(nextlink, root / 'current')


def run():
    check(os.geteuid() != 0, 'run as normal VM user, NOT root')
    check(len(sys.argv) == 1, 'unexpected arguments')
    check(CTRL.is_file() and LAUNCHER.is_file(), 'missing lab systemd helper')
    check(available(13309), 'synthetic MySQL 127.0.0.1:13309 is down')
    check(available(8088) and available(8089), 'existing APE services are not both active')
    check(not available(PORT), 'lab port 18089 already occupied')
    check(call('systemctl', 'show', UNIT, '--property=LoadState', '--value',
               check_exit=False).stdout.strip() in ('not-found', ''), 'lab unit already exists')
    check(shutil.which('sudo') is not None, 'sudo unavailable')
    check(shutil.which('java') is not None, 'java unavailable')
    assert_jar()
    username = os.environ.get('USER') or call('id', '-un').stdout.strip()
    check(bool(re.fullmatch(r'[a-z_][a-z0-9_-]*', username)), 'unsupported lab username')

    lock = Path('/tmp/ape-deploy-systemd-v051.lock')
    with lock.open('a+') as lockfile:
        try:
            fcntl.flock(lockfile, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise RuntimeError('STOP: concurrent lab deployment is running')
        os.umask(0o077)
        root = Path(tempfile.mkdtemp(prefix='ape-deploy-systemd-lab-', dir='/tmp'))
        root.chmod(0o700)
        deployed = False
        cleanup_ok = False
        try:
            releases = root / 'releases'
            releases.mkdir(mode=0o700)
            source_hash = digest(JAR)
            for name, mode in [('base', 'v2'), ('candidate', 'v2'), ('broken', 'INVALID_LAB_VIEW_MODE')]:
                release = releases / name
                release.mkdir(mode=0o700)
                dest = release / 'ape.jar'
                shutil.copyfile(JAR, dest)
                check(digest(dest) == source_hash, 'staged JAR checksum mismatch')
                (release / 'application.properties').write_text('ape.papers.view-mode=' + mode + '\n', encoding='utf-8')
            write_lab_config(root)
            switch(root, releases / 'base')
            print('=== PRIVATE SYSTEMD/SPRING BOOT LAB ===', flush=True)
            print('Synthetic MySQL: 127.0.0.1:13309/ape_v2_dev', flush=True)
            print('Systemd unit: ' + UNIT + ' (NOT ape.service)', flush=True)
            print('Lab HTTP: 127.0.0.1:18089', flush=True)
            control('setup', root, username)
            deployed = True

            control('start', root, username)
            check(wait_health(), 'baseline APE failed HTTP/security checks')
            print('SYSTEMD BASELINE HEALTH: PASS', flush=True)

            control('stop', root, username)
            check(wait_down(), 'old unit/port not fully stopped')
            switch(root, releases / 'candidate')
            control('start', root, username)
            check(wait_health(), 'healthy candidate did not start')
            print('SYSTEMD CANDIDATE SWITCH: PASS', flush=True)

            control('stop', root, username)
            check(wait_down(), 'candidate unit/port not fully stopped')
            switch(root, releases / 'broken')
            control('start', root, username)
            check(not wait_health(seconds=15), 'broken candidate unexpectedly healthy')
            print('SYSTEMD FAULT DETECTED: PASS', flush=True)

            control('stop', root, username)
            check(wait_down(), 'failed unit/port not fully stopped')
            switch(root, releases / 'candidate')
            control('start', root, username)
            check(wait_health(), 'rollback service failed to recover')
            print('SYSTEMD ROLLBACK HTTP: PASS', flush=True)
            check(available(8088) and available(8089), 'existing apps changed during lab')
            print('ORIGINAL 8088/8089 UNTOUCHED: PASS', flush=True)
            print('ALL ISOLATED SYSTEMD LAB TESTS: PASS', flush=True)
        finally:
            if deployed:
                try:
                    control('teardown', root, username)
                    cleanup_ok = True
                except Exception as e:
                    print('WARNING: isolated unit cleanup needs inspection: ' + type(e).__name__, flush=True)
                    print('LAB DIR: ' + str(root), flush=True)
            else:
                cleanup_ok = True
            if cleanup_ok:
                shutil.rmtree(root)
                print('SYSTEMD LAB UNIT AND TEMP FILES: CLEANED', flush=True)


if __name__ == '__main__':
    try:
        run()
    except (RuntimeError, subprocess.CalledProcessError) as exc:
        # No command lines / environment on failed subprocess calls (to avoid secret leakage).
        print('LAB TEST FAILED: ' + (str(exc) if isinstance(exc, RuntimeError) else 'systemd control command failed'), flush=True)
        sys.exit(1)
