#!/usr/bin/env python3
"""APE Deploy 0.6, LOCAL systemd/JVM crash-recovery lab. NOT a production deployer.

For a deliberately private MySQL 5.7 synthetic schema only. State is retained across
controller SIGKILL and can be recovered with --recover. No DB writes/migrations.
"""
import contextlib
import fcntl
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import signal
import socket
import stat
import subprocess
import sys
import time
import zipfile

LAB_UNIT = 'ape-deploy-lab-v06.service'
PORT = 18089
DB_PORT = 13309
DB_URL = 'jdbc:mysql://127.0.0.1:13309/ape_v2_dev?useSSL=false&serverTimezone=UTC'
ROOT = Path.home() / '.local/state/ape-deploy-v06-lab'
HERE = Path(__file__).resolve().parent
BASE = HERE.parents[1]
JAR = BASE / 'target/AlphaPrintExpress-1.5.0.jar'
LAUNCHER = HERE / 'ape-deploy-v06-launch.py'
CONTROL = HERE / 'ape-deploy-v06-control.sh'
VALID_PHASES = {'idle', 'prepared', 'stopped', 'switching', 'switched', 'starting', 'reverting', 'restarting'}
RELEASES = {'base', 'good', 'broken'}


def ensure(value, explanation):
    if not value:
        raise RuntimeError('STOP: ' + explanation)


def run(*args, okay=True):
    return subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, check=okay)


def service(action):
    res = run('sudo', 'bash', str(CONTROL), action, str(ROOT), os.environ['USER'])
    if action in ('setup', 'teardown'):
        print(res.stdout.strip(), flush=True)


def unit_state():
    r = run('systemctl', 'show', LAB_UNIT, '-p', 'ActiveState', '-p', 'MainPID',
            '--no-pager', okay=False)
    vals = dict(x.split('=', 1) for x in r.stdout.splitlines() if '=' in x)
    try:
        pid = int(vals.get('MainPID', '0'))
    except ValueError:
        pid = 0
    return vals.get('ActiveState', 'unknown'), pid


def is_listening(port):
    try:
        with socket.create_connection(('127.0.0.1', port), timeout=1):
            return True
    except OSError:
        return False


def listener_pids(port):
    # Match the actual listening owner, not merely an HTTP 200 from an unrelated process.
    listing = run('ss', '-H', '-ltnp', '( sport = :' + str(port) + ' )', okay=False)
    if listing.returncode != 0:
        return set()
    lines = [line for line in listing.stdout.splitlines() if line.strip()]
    if len(lines) != 1:
        return set()
    line = lines[0]
    loopback = (f'127.0.0.1:{port}' in line or
                f'[::ffff:127.0.0.1]:{port}' in line)
    if not loopback:
        return set()
    return {int(value) for value in re.findall(r'pid=(\d+)', line)}


def local_get(path, max_body=200000):
    connection = http.client.HTTPConnection('127.0.0.1', PORT, timeout=2)
    try:
        connection.request('GET', path)
        response = connection.getresponse()
        return response.status, response.read(max_body + 1)
    finally:
        connection.close()


def healthy():
    state, pid = unit_state()
    if state != 'active' or pid <= 0 or listener_pids(PORT) != {pid}:
        return False
    try:
        code, body = local_get('/papers')
        if code != 200 or b'papers-v2.css' not in body:
            return False
        api, body = local_get('/api/papers')
        if api != 200 or len(body) > 200000:
            return False
        try:
            if not isinstance(json.loads(body.decode('utf-8')), (list, dict)):
                return False
        except (ValueError, UnicodeDecodeError):
            return False
        protected, _ = local_get('/api/paperLogs', max_body=2048)
        # Spring Security permits either 302 (HTML login) or 401 (REST entrypoint).
        return protected in (302, 401)
    except (OSError, http.client.HTTPException):
        return False


def wait_healthy(seconds=75, stable_for=2):
    deadline = time.monotonic() + seconds
    since = None
    while time.monotonic() < deadline:
        ok = healthy()
        if ok and since is None:
            since = time.monotonic()
        if ok and time.monotonic() - since >= stable_for:
            return True
        if not ok:
            since = None
        time.sleep(0.75)
    return False


def wait_down(seconds=30):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        state, pid = unit_state()
        if state != 'active' and pid == 0 and not is_listening(PORT):
            return True
        time.sleep(0.5)
    return False


def fsync_dir(directory):
    fd = os.open(str(directory), os.O_RDONLY | getattr(os, 'O_DIRECTORY', 0))
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def sha256(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def atomic_json(path, payload):
    temp = path.with_name('.' + path.name + '.' + secrets.token_hex(6))
    data = json.dumps(payload, sort_keys=True, separators=(',', ':')).encode('utf-8') + b'\n'
    try:
        fd = os.open(str(temp), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, 'wb') as file:
            file.write(data)
            file.flush()
            os.fsync(file.fileno())
        os.replace(str(temp), str(path))
        fsync_dir(path.parent)
    finally:
        if temp.exists():
            temp.unlink()


def append_audit(event, **details):
    record = {'event': event, 'utc_epoch': int(time.time()), **details}
    fd = os.open(str(ROOT / 'events.jsonl'), os.O_WRONLY | os.O_CREAT | os.O_APPEND, 0o600)
    with os.fdopen(fd, 'ab') as file:
        file.write((json.dumps(record, sort_keys=True) + '\n').encode())
        file.flush()
        os.fsync(file.fileno())


def state_file():
    return ROOT / 'operation.json'


def read_state():
    with state_file().open('r', encoding='utf-8') as inp:
        state = json.load(inp)
    ensure(state.get('schema') == 1, 'unknown journal schema')
    ensure(state.get('phase') in VALID_PHASES, 'unknown deployment phase')
    for key in ('previous', 'candidate'):
        ensure(state.get(key) in RELEASES | {None}, 'unsafe release name in journal')
    return state


def phase(what, **updates):
    current = read_state()
    current.update(updates)
    current['phase'] = what
    atomic_json(state_file(), current)
    append_audit('phase', phase=what, previous=current.get('previous'),
                 candidate=current.get('candidate'))


@contextlib.contextmanager
def locked(nonblock=False):
    fd = os.open(str(ROOT / 'controller.lock'), os.O_RDWR | os.O_CREAT, 0o600)
    try:
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | (fcntl.LOCK_NB if nonblock else 0))
        except BlockingIOError:
            raise RuntimeError('STOP: concurrent deployment refused (lock busy)')
        yield
    finally:
        os.close(fd)


def release_dir(name):
    ensure(name in RELEASES, 'invalid release name')
    return ROOT / 'releases' / name


def validate_release(name):
    place = release_dir(name)
    jar = place / 'ape.jar'
    meta = place / 'metadata.json'
    ensure(place.is_dir() and not place.is_symlink(), 'release directory missing')
    ensure(jar.is_file() and not jar.is_symlink() and meta.is_file(), 'invalid release files')
    with meta.open('r', encoding='utf-8') as stream:
        data = json.load(stream)
    ensure(data.get('version') == '1.5.0', 'unknown lab version')
    ensure(data.get('migration_policy') == 'no-schema-change', 'migration policy not safe')
    ensure(re.fullmatch('[a-f0-9]{64}', str(data.get('sha256', ''))) is not None,
           'bad checksum metadata')
    ensure(sha256(jar) == data['sha256'], 'released JAR checksum changed')
    return data['sha256']


def current_release():
    link = ROOT / 'current'
    ensure(link.is_symlink(), 'active release is not a symlink')
    raw = os.readlink(str(link))
    matches = [name for name in RELEASES if raw == str(release_dir(name))]
    ensure(len(matches) == 1, 'active symlink points outside known releases')
    validate_release(matches[0])
    return matches[0]


def switch(name):
    validate_release(name)
    link = ROOT / 'current'
    temporary = ROOT / ('.current.next.' + secrets.token_hex(8))
    temporary.symlink_to(release_dir(name))
    try:
        os.replace(str(temporary), str(link))
        fsync_dir(ROOT)
    finally:
        if temporary.is_symlink():
            temporary.unlink()


def recover_locked():
    current = read_state()
    if current['phase'] == 'idle':
        ensure(wait_healthy(10), 'idle journal but app not healthy: manual review')
        return
    old = current['previous']
    ensure(old in RELEASES, 'cannot recover: no known compatible baseline')
    # Both releases are the SAME real 1.5.0 JAR and config cannot change DB schema.
    validate_release(old)
    phase('reverting')
    service('stop')
    ensure(wait_down(), 'rollback failed to stop isolated service (STOP)')
    switch(old)
    phase('restarting')
    service('start')
    if not wait_healthy():
        append_audit('rollback-failed', previous=old)
        raise RuntimeError('ROLLBACK FAILED: Java did not recover; manual inspection needed')
    ensure(current_release() == old, 'rollback link mismatch')
    phase('idle', previous=None, candidate=None, result='rollback_verified')
    append_audit('rollback-verified', release=old)


def deploy(candidate, crash_at=None):
    with locked():
        journal = read_state()
        ensure(journal['phase'] == 'idle', 'unfinished deployment: run --recover')
        ensure(candidate in ('base', 'good', 'broken'), 'candidate not allowed')
        previous = current_release()
        validate_release(candidate)
        ensure(healthy(), 'baseline not healthy; do not proceed')
        phase('prepared', previous=previous, candidate=candidate, result=None)
        try:
            service('stop')
            ensure(wait_down(), 'previous process/port not fully stopped')
            phase('stopped')
            maybe_kill(crash_at, 'stopped')
            phase('switching')
            switch(candidate)
            phase('switched')
            maybe_kill(crash_at, 'switched')
            phase('starting')
            service('start')
            maybe_kill(crash_at, 'started')
            ensure(wait_healthy(18 if candidate == 'broken' else 75),
                   'new version not healthy')
            ensure(current_release() == candidate, 'candidate link mismatch')
            phase('idle', previous=None, candidate=None, result='committed')
            append_audit('committed', release=candidate)
            print('SYSTEMD DEPLOY VERIFIED: ' + candidate, flush=True)
            return 0
        except Exception as exc:
            print('EXPECTED/ACTUAL DEPLOY FAILURE: ' + type(exc).__name__, flush=True)
            try:
                recover_locked()
                print('SYSTEMD ROLLBACK VERIFIED', flush=True)
                return 2
            except Exception as rollback_exc:
                print('ROLLBACK FAILED: ' + type(rollback_exc).__name__, flush=True)
                return 3


def maybe_kill(chosen, stage):
    if chosen == stage:
        print('FAULT INJECTION: SIGKILL controller after ' + stage, flush=True)
        os.kill(os.getpid(), signal.SIGKILL)


def publish_immutable(name, source, expected_hash, view):
    place = release_dir(name)
    place.mkdir(mode=0o700)  # Fails if version already published.
    dest = place / 'ape.jar'
    # Exclusive creation: no overwriting a published release by reusing its name.
    descriptor = os.open(str(dest), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o400)
    with os.fdopen(descriptor, 'wb') as output, source.open('rb') as inp:
        for data in iter(lambda: inp.read(1024 * 1024), b''):
            output.write(data)
        output.flush()
        os.fsync(output.fileno())
    ensure(sha256(dest) == expected_hash, 'staged SHA mismatch')
    (place / 'application.properties').write_text('ape.papers.view-mode=' + view + '\n')
    atomic_json(place / 'metadata.json', {
        'version': '1.5.0', 'sha256': expected_hash,
        'migration_policy': 'no-schema-change',
    })
    fsync_dir(place)
    fsync_dir(place.parent)


def check_source():
    ensure(JAR.is_file() and not JAR.is_symlink() and JAR.stat().st_size > 1000000,
           'expected lab JAR unavailable')
    with zipfile.ZipFile(JAR) as zipped:
        manifest = zipped.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace')
        versions = re.findall(r'^Implementation-Version: ([^\r\n]+)', manifest, re.M)
        ensure(versions == ['1.5.0'], 'unexpected or ambiguous JAR implementation version')
        ensure('BOOT-INF/classes/static/css/papers-v2.css' in zipped.namelist(),
               'not an APE Papers v2 JAR')
    return sha256(JAR)


def prepare():
    ensure(os.geteuid() != 0, 'run as normal VM user')
    ensure(os.environ.get('USER') == os.environ.get('LOGNAME'), 'unexpected lab login user')
    ensure(not ROOT.exists() and not ROOT.is_symlink(), 'previous lab exists: use --recover or --cleanup')
    ensure(is_listening(8088) and is_listening(8089), 'working local APE services absent')
    ensure(is_listening(DB_PORT), 'synthetic Docker MySQL not listening')
    ensure(not is_listening(PORT), 'private lab port occupied')
    ensure(run('systemctl', 'show', LAB_UNIT, '-p', 'LoadState', '--value', okay=False).stdout.strip()
           in ('not-found', ''), 'lab unit already exists')
    ensure(bool(os.environ.get('LAB_DB_USERNAME') and os.environ.get('LAB_DB_PASSWORD')),
           'LAB_DB credentials missing')
    checksum = check_source()
    ensure(LAUNCHER.is_file() and CONTROL.is_file(), 'lab helper missing')
    ROOT.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    ROOT.mkdir(mode=0o700)
    (ROOT / 'releases').mkdir(mode=0o700)
    for name, view in [('base', 'v2'), ('good', 'v2'), ('broken', 'NOT_A_VALID_VIEW_MODE')]:
        publish_immutable(name, JAR, checksum, view)
    shutil.copy2(LAUNCHER, ROOT / 'launch.py')
    (ROOT / 'launch.py').chmod(0o700)
    config = {
        'SPRING_DATASOURCE_URL': DB_URL,
        'SPRING_DATASOURCE_USERNAME': os.environ['LAB_DB_USERNAME'],
        'SPRING_DATASOURCE_PASSWORD': os.environ['LAB_DB_PASSWORD'],
        'SPRING_JPA_HIBERNATE_DDL_AUTO': 'validate',
        'SPRING_SQL_INIT_MODE': 'never', 'SPRING_FLYWAY_ENABLED': 'false',
        'APE_REMEMBER_ME_KEY': secrets.token_urlsafe(48),
    }
    atomic_json(ROOT / 'lab.json', config)
    atomic_json(state_file(), {'schema': 1, 'phase': 'idle', 'previous': None,
                               'candidate': None, 'result': 'prepared'})
    switch('base')
    service('setup')
    service('start')
    ensure(wait_healthy(), 'baseline failed, run --cleanup after inspection')
    print('SYSTEMD BASELINE HTTP + API: PASS', flush=True)


def minimal_child_env():
    env = os.environ.copy()
    for key in list(env):
        if key.startswith(('LAB_DB_', 'SPRING_', 'APE_')) or key in ('MYSQL_PWD',):
            env.pop(key, None)
    return env


def invoke(mode, *extra):
    return subprocess.run([sys.executable, str(Path(__file__).resolve()), mode, *extra],
                          env=minimal_child_env(), check=False)


def full_test():
    prepared = False
    try:
        prepare()
        prepared = True
        with locked():
            probe = invoke('--probe-lock')
            ensure(probe.returncode == 75, 'lock did not reject parallel deploy')
        print('PARALLEL DEPLOY REFUSAL: PASS', flush=True)
        ensure(invoke('--op', 'good').returncode == 0, 'healthy switch failed')
        ensure(current_release() == 'good' and wait_healthy(7), 'healthy switch not verified')
        print('HEALTHY SYSTEMD SWITCH: PASS', flush=True)
        bad = invoke('--op', 'broken')
        ensure(bad.returncode == 2 and current_release() == 'good' and healthy(),
               'failed candidate did not rollback')
        print('INVALID CANDIDATE ROLLBACK: PASS', flush=True)
        for location in ('stopped', 'switched', 'started'):
            before = current_release()
            other = 'base' if before == 'good' else 'good'
            crashed = invoke('--op', other, '--crash-at', location)
            ensure(crashed.returncode == -signal.SIGKILL,
                   'SIGKILL scenario did not terminate controller')
            ensure(read_state()['phase'] != 'idle', 'missing persisted crash phase')
            if location in ('switched', 'started'):
                ensure(current_release() == other and before != other,
                       'fault was not injected after a real pointer switch')
            ensure(invoke('--recover').returncode == 0, 'crash recovery failed')
            ensure(current_release() == before and healthy() and read_state()['phase'] == 'idle',
                   'previous healthy release not restored')
            print('SIGKILL AFTER ' + location.upper() + ': RECOVERY PASS', flush=True)
        with locked():
            saved = sha256(release_dir('good') / 'ape.jar')
            try:
                publish_immutable('good', JAR, saved, 'v2')
            except FileExistsError:
                pass
            else:
                raise RuntimeError('immutable version overwrite was accepted')
            ensure(saved == sha256(release_dir('good') / 'ape.jar'), 'release bytes changed')
        print('IMMUTABLE RELEASE REUSE: REFUSED', flush=True)
        ensure(is_listening(8088) and is_listening(8089), 'preexisting APE affected')
        print('ORIGINAL 8088/8089 UNTOUCHED: PASS', flush=True)
        print('ALL APE DEPLOY 0.6 SYSTEMD TESTS: PASS', flush=True)
    finally:
        if prepared:
            print('=== CLEANUP ISOLATED LAB ===', flush=True)
            cleanup()
        elif ROOT.exists():
            print('LAB PREPARE INCOMPLETE: inspect, then run --cleanup', flush=True)


def cleanup():
    ensure(ROOT.is_dir() and not ROOT.is_symlink(), 'lab directory not found')
    with locked():
        ensure(read_state()['phase'] == 'idle', 'unfinished operation: run --recover first')
        service('teardown')
        ensure(not is_listening(PORT), 'private port still occupied; refuse deletion')
    shutil.rmtree(ROOT)
    print('ISOLATED SYSTEMD UNIT AND TEMP FILES: CLEANED', flush=True)


def main():
    ensure(os.geteuid() != 0, 'run as non-root VM user')
    ensure(len(sys.argv) in (2, 3, 5), 'bad number of arguments')
    action = sys.argv[1]
    if action == '--run' and len(sys.argv) == 2:
        full_test()
    elif action == '--recover' and len(sys.argv) == 2:
        with locked():
            recover_locked()
            print('PERSISTED CRASH RECOVERY: PASS', flush=True)
    elif action == '--cleanup' and len(sys.argv) == 2:
        cleanup()
    elif action == '--status' and len(sys.argv) == 2:
        print('JOURNAL PHASE:', read_state()['phase'])
        print('CURRENT RELEASE:', current_release())
        print('SERVICE HEALTHY:', healthy())
    elif action == '--probe-lock' and len(sys.argv) == 2:
        try:
            with locked(nonblock=True):
                return 76
        except RuntimeError:
            return 75
    elif action == '--op':
        ensure(len(sys.argv) in (3, 5), 'wrong deployment arguments')
        candidate = sys.argv[2]
        crash = None
        if len(sys.argv) == 5:
            ensure(sys.argv[3] == '--crash-at' and sys.argv[4] in ('stopped', 'switched', 'started'),
                   'invalid crash marker')
            crash = sys.argv[4]
        return deploy(candidate, crash)
    else:
        raise RuntimeError('Usage: --run | --status | --recover | --cleanup')
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except (RuntimeError, OSError, subprocess.CalledProcessError, ValueError, KeyError) as exc:
        if isinstance(exc, RuntimeError):
            print(str(exc), flush=True)
        else:
            print('LAB ERROR: ' + type(exc).__name__ + ' (see local journal)', flush=True)
        sys.exit(1)
