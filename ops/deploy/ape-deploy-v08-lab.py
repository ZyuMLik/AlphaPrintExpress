#!/usr/bin/env python3
"""APE Deploy 0.8. Controller and launcher for one isolated Linux VM lab."""
import argparse
import contextlib
import fcntl
import hashlib
import http.client
import json
import os
from pathlib import Path
import pwd
import re
import secrets
import shlex
import shutil
import signal
import stat
import subprocess
import sys
import tempfile
import time
import zipfile

UNIT = 'ape-deploy-lab-v08.service'
CGROUP = '/system.slice/' + UNIT
PORT = 18089
DB_PORT = 13309
DB_SCHEMA = 'ape_v2_dev'
DB_URL = 'jdbc:mysql://127.0.0.1:13309/ape_v2_dev?useSSL=false&serverTimezone=UTC'
USER = pwd.getpwuid(os.geteuid())
HOME = Path(USER.pw_dir)
ROOT = HOME / '.local/state/ape-deploy-v08-lab'
LOCK = ROOT.with_suffix('.lock')
CREDENTIALS = HOME / '.local/share/ape-v2-dev/mysql.readonly.env'
SOURCE = Path(__file__).resolve().parents[2] / 'target/AlphaPrintExpress-1.5.0.jar'
CANDIDATE_SOURCE = SOURCE.with_name('AlphaPrintExpress-1.5.1.jar')
RELEASE_VERSIONS = {'base': '1.5.0', 'candidate': '1.5.1'}
HELPER = Path('/usr/local/libexec/ape-deploy-v08-control')
JAVA = '/usr/bin/java'
CLEAN_ENV = {'PATH': '/usr/bin:/bin', 'LC_ALL': 'C'}
MYSQL_ENV = {'MYSQL_TEST_LOGIN_FILE': '/dev/null'}
VIEWS = {'base': 'v2', 'good': 'v2', 'broken': 'NOT_A_VALID_VIEW_MODE'}
HEALTHY_SLOTS = {'base', 'good'}
SHA = re.compile(r'[0-9a-f]{64}')
UUID = re.compile(r'[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}')
FAULTS = ('before-stop', 'after-stop', 'before-switch', 'after-switch',
          'before-start', 'after-start')
DB_KEYS = (
    {'SPRING_DATASOURCE_USERNAME', 'APE_V2_DB_USERNAME', 'APE_V2_DB_USER', 'MYSQL_USER', 'DB_USER'},
    {'SPRING_DATASOURCE_PASSWORD', 'APE_V2_DB_PASSWORD', 'MYSQL_PASSWORD', 'DB_PASSWORD'},
)
DB_TARGET_KEYS = {
    'SPRING_DATASOURCE_URL', 'APE_V2_DB_URL', 'JDBC_URL', 'DB_URL',
    'DB_HOST', 'DB_PORT', 'DB_NAME', 'DB_SCHEMA',
    'MYSQL_HOST', 'MYSQL_PORT', 'MYSQL_DATABASE',
    'APE_V2_DB_HOST', 'APE_V2_DB_PORT', 'APE_V2_DB_NAME',
}
READ_FLAGS = os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK


class LabError(RuntimeError):
    pass


class LockBusy(LabError):
    pass


class UncertainJob(LabError):
    pass


def require(condition, reason):
    if not condition:
        raise LabError(reason)


def remaining(deadline):
    left = deadline - time.monotonic()
    require(left > 0, 'operation deadline exceeded')
    return left


@contextlib.contextmanager
def private_file(path, *, dir_fd=None, private=True):
    fd = os.open(path, READ_FLAGS, dir_fd=dir_fd)
    with os.fdopen(fd, 'rb') as stream:
        info = os.fstat(stream.fileno())
        require(stat.S_ISREG(info.st_mode) and info.st_uid == os.geteuid()
                and info.st_nlink == 1 and not info.st_mode & (0o077 if private else 0o022),
                'unsafe regular file owner, permissions or link count')
        yield stream


@contextlib.contextmanager
def private_dir(path, *, dir_fd=None):
    fd = os.open(path, READ_FLAGS | os.O_DIRECTORY, dir_fd=dir_fd)
    try:
        info = os.fstat(fd)
        require(info.st_uid == os.geteuid() and stat.S_IMODE(info.st_mode) == 0o700,
                'unsafe lab directory owner or permissions')
        yield fd
    finally:
        os.close(fd)


def sync_dir(path):
    fd = os.open(path, READ_FLAGS | os.O_DIRECTORY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


@contextlib.contextmanager
def locked():
    LOCK.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    require(LOCK.parent.resolve(strict=True) == LOCK.parent, 'symlink in state directory path')
    parent = LOCK.parent.stat()
    require(parent.st_uid == os.geteuid() and not parent.st_mode & 0o022,
            'unsafe state parent directory')
    fd = os.open(LOCK, os.O_RDWR | os.O_CREAT | os.O_NOFOLLOW | os.O_NONBLOCK, 0o600)
    try:
        info = os.fstat(fd)
        require(stat.S_ISREG(info.st_mode) and info.st_uid == os.geteuid()
                and info.st_nlink == 1 and not info.st_mode & 0o077, 'unsafe controller lock')
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise LockBusy('another lab controller still holds the lock') from None
        yield fd
    finally:
        os.close(fd)


def atomic_write(path, data):
    with tempfile.NamedTemporaryFile(dir=path.parent, prefix='.' + path.name + '.',
                                     delete=False) as stream:
        temporary = Path(stream.name)
        try:
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
            stream.close()
            os.replace(temporary, path)
            sync_dir(path.parent)
        finally:
            temporary.unlink(missing_ok=True)


def write_json(path, data):
    atomic_write(path, (json.dumps(data, sort_keys=True) + '\n').encode('utf-8'))


def unique_keys(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, 'duplicate JSON key')
        result[key] = value
    return result


def bounded(stream, size):
    data = stream.read(size + 1)
    require(len(data) <= size, 'input exceeds size limit')
    return data


def read_json(name):
    with private_dir(ROOT) as directory, private_file(name, dir_fd=directory) as stream:
        data = json.loads(bounded(stream, 16384).decode('utf-8'), object_pairs_hook=unique_keys)
    require(type(data) is dict, 'expected JSON object')
    return data


def journal():
    try:
        data = read_json('operation.json')
        require(type(data.get('schema')) is int, 'invalid journal schema')
        common = {'schema', 'active', 'pending', 'result'}
        if data['schema'] == 1:
            require(set(data) == common | {'sha256'} and valid_hash(data['sha256']),
                    'invalid single-artifact operation record')
        else:
            require(data['schema'] == 2 and set(data) == common | {'releases'}, 'invalid journal schema')
            releases = data['releases']
            require(type(releases) is dict and set(releases) == set(RELEASE_VERSIONS), 'invalid release identities')
            for role, version in RELEASE_VERSIONS.items():
                spec = releases[role]
                require(type(spec) is dict and set(spec) == {'version', 'sha256'}
                        and spec['version'] == version and valid_hash(spec['sha256']), 'invalid release identity')
            require(releases['base']['sha256'] != releases['candidate']['sha256'], 'duplicate release identity')
        require(data['active'] in HEALTHY_SLOTS, 'invalid active release')
        pending = data['pending']
        if pending is None:
            require(data['result'] in ('baseline', 'committed', 'rollback_verified'),
                    'invalid completed operation record')
        else:
            require(type(pending) is str and pending in VIEWS and pending != data['active']
                    and data['result'] == 'pending', 'invalid pending operation record')
        return data
    except (LabError, OSError, ValueError, TypeError):
        raise LabError('operation record missing or invalid; preserve state for manual inspection') from None


def valid_hash(value):
    return isinstance(value, str) and SHA.fullmatch(value) is not None


def release_identity(data, slot):
    if data['schema'] == 1:
        return data['sha256'], RELEASE_VERSIONS['base']
    role = 'base' if slot == 'base' else 'candidate'
    spec = data['releases'][role]
    return spec['sha256'], spec['version']


def finish(data, active, result):
    # If rename succeeded but directory fsync failed, the visible record is uncertain.
    # Only an independent recovery may verify the visible target and report success.
    write_json(ROOT / 'operation.json', dict(data, active=active, pending=None, result=result))


def digest(stream):
    stream.seek(0)
    result = hashlib.sha256()
    for block in iter(lambda: stream.read(1024 * 1024), b''):
        result.update(block)
    return result.hexdigest()


def file_identity(info):
    return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns, info.st_ctime_ns


def manifest_main(data):
    text = data.replace(b'\r\n', b'\n').replace(b'\r', b'\n')
    require(text.endswith(b'\n') and b'\x00' not in text, 'malformed JAR manifest')
    sections = []
    fields = {}
    previous = None
    for line in text.split(b'\n'):
        if not line:
            if fields:
                sections.append(fields)
            fields, previous = {}, None
        elif line.startswith(b' '):
            require(previous is not None, 'orphan JAR manifest continuation')
            fields[previous] += line[1:]
        else:
            key, separator, value = line.partition(b': ')
            require(separator and re.fullmatch(rb'[A-Za-z0-9][A-Za-z0-9_-]{0,69}', key),
                    'malformed JAR manifest attribute')
            previous = key.lower()
            require(previous not in fields, 'duplicate JAR manifest attribute')
            fields[previous] = value
    require(sections and next(iter(sections[0])) == b'manifest-version'
            and b'name' not in sections[0], 'missing main JAR manifest section')
    names = set()
    for section in sections[1:]:
        require(next(iter(section)) == b'name' and section[b'name']
                and section[b'name'] not in names
                and not ({b'implementation-version', b'ape-schema-change'} & section.keys()),
                'ambiguous named JAR manifest section')
        names.add(section[b'name'])
    # Validate UTF-8 after unfolding, since a character can cross a physical line.
    for section in sections:
        for value in section.values():
            value.decode('utf-8')
    return sections[0]


def verify_jar(stream, sha, version=RELEASE_VERSIONS['base']):
    before = os.fstat(stream.fileno())
    require(0 < before.st_size <= 256 * 1024 * 1024, 'JAR is empty or exceeds size limit')
    require(digest(stream) == sha, 'JAR SHA-256 mismatch')
    try:
        with zipfile.ZipFile(stream) as jar:
            names = jar.namelist()
            require(len(names) == len(set(names)), 'duplicate JAR entry')
            manifests = [name for name in names if name.casefold() == 'meta-inf/manifest.mf']
            require(manifests == ['META-INF/MANIFEST.MF'], 'missing or ambiguous manifest entry')
            required = {'BOOT-INF/classes/static/css/papers-v2.css',
                        'BOOT-INF/classes/templates/papers/v2/index.html'}
            require(required.issubset(names), 'missing required Papers v2 assets')
            if version == RELEASE_VERSIONS['candidate']:
                prefix = 'BOOT-INF/classes/static/js/papers-v2/'
                shakti = {'shakti-card.mjs', 'shakti/rotation.mjs',
                          'shakti/ordinary.v2.json', 'shakti/special.v2.json'}
                require(all(prefix + asset in names for asset in shakti), 'missing required Shakti v2 assets')
            info = jar.getinfo(manifests[0])
            require(info.file_size <= 128 * 1024, 'oversized JAR manifest')
            with jar.open(info) as entry:
                main = manifest_main(bounded(entry, 128 * 1024))
        require(main.get(b'implementation-version') == version.encode('ascii'), 'unexpected JAR version')
        require(main.get(b'ape-schema-change', b'none') == b'none', 'JAR declares a schema change')
    except (zipfile.BadZipFile, UnicodeError, NotImplementedError) as exc:
        raise LabError('invalid JAR structure') from exc
    require(file_identity(before) == file_identity(os.fstat(stream.fileno())),
            'JAR changed during verification')


def config_bytes(slot):
    return ('ape.papers.view-mode=' + VIEWS[slot] + '\n').encode('ascii')


def release_path(slot):
    require(type(slot) is str and slot in VIEWS, 'invalid lab release name')
    return ROOT / 'releases' / slot


def verify_release(slot, sha, version=RELEASE_VERSIONS['base']):
    place = release_path(slot)
    with private_dir(ROOT) as root_fd, private_dir('releases', dir_fd=root_fd) as releases_fd, \
            private_dir(slot, dir_fd=releases_fd) as release_fd:
        with private_file('ape.jar', dir_fd=release_fd) as stream:
            require(stat.S_IMODE(os.fstat(stream.fileno()).st_mode) == 0o400,
                    'published JAR is writable')
            jar_info = os.fstat(stream.fileno())
            verify_jar(stream, sha, version)
        with private_file('application.properties', dir_fd=release_fd) as stream:
            conf_info = os.fstat(stream.fileno())
            require(stat.S_IMODE(conf_info.st_mode) == 0o400
                    and bounded(stream, 256) == config_bytes(slot), 'release configuration changed')
        for name, expected in (('ape.jar', jar_info), ('application.properties', conf_info)):
            observed = os.stat(name, dir_fd=release_fd, follow_symlinks=False)
            require(file_identity(observed) == file_identity(expected), 'release file changed during verification')
        info = place.lstat()
        pinned = os.fstat(release_fd)
        require((info.st_dev, info.st_ino) == (pinned.st_dev, pinned.st_ino),
                'release directory changed')
    return place


def publish(slot, source, sha, version=RELEASE_VERSIONS['base']):
    place = release_path(slot)
    place.mkdir(mode=0o700)
    dest = place / 'ape.jar'
    with private_file(source, private=False) as original, \
            os.fdopen(os.open(dest, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o400), 'wb') as output:
        shutil.copyfileobj(original, output)
        output.flush()
        os.fsync(output.fileno())
    settings = place / 'application.properties'
    atomic_write(settings, config_bytes(slot))
    settings.chmod(0o400)
    with private_file(settings) as stream:
        os.fsync(stream.fileno())
    verify_release(slot, sha, version)
    sync_dir(place)
    sync_dir(place.parent)


def pointer():
    raw = os.readlink(ROOT / 'current')
    expected = {str(release_path(slot)): slot for slot in VIEWS}
    require(raw in expected, 'current link points outside lab releases')
    return expected[raw]


def switch(slot, sha, version=RELEASE_VERSIONS['base']):
    place = verify_release(slot, sha, version)
    try:
        pointer()  # only replace a known lab link
    except FileNotFoundError:
        pass
    link = ROOT / ('.current.' + secrets.token_hex(8))
    link.symlink_to(place)
    try:
        os.replace(link, ROOT / 'current')
        sync_dir(ROOT)
    finally:
        link.unlink(missing_ok=True)


def credentials(path):
    require(path.parent.resolve(strict=True) == path.parent, 'symlink in credential directory path')
    with private_file(path) as stream:
        lines = bounded(stream, 16384).decode('utf-8').splitlines()
    values = {}
    for line in lines:
        try:
            tokens = shlex.split(line, comments=True)
        except ValueError:
            raise LabError('malformed lab credential file') from None
        if not tokens:
            continue
        if tokens[0] == 'export':
            tokens = tokens[1:]
        require(len(tokens) == 1, 'expected one literal credential assignment per line')
        key, sep, value = tokens[0].partition('=')
        require(sep and re.fullmatch(r'[A-Za-z_][A-Za-z0-9_]*', key) and key not in values,
                'invalid or duplicate lab credential key')
        values[key] = value
    expected_targets = {
        'URL': DB_URL, 'HOST': '127.0.0.1', 'PORT': str(DB_PORT),
        'NAME': DB_SCHEMA, 'DATABASE': DB_SCHEMA, 'SCHEMA': DB_SCHEMA,
    }
    for key in DB_TARGET_KEYS & values.keys():
        require(values[key] == expected_targets[key.rsplit('_', 1)[-1]],
                'credential file declares a different database target')
    pair = []
    for aliases in DB_KEYS:
        found = {values[key] for key in aliases & values.keys()}
        require(len(found) == 1, 'missing or ambiguous lab credentials')
        value = found.pop()
        require(value and not any(ord(char) < 32 or ord(char) == 127 for char in value),
                'invalid lab credential value')
        pair.append(value)
    return pair


def capture(args, deadline, *, extra_env=None, pass_fds=()):
    return subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                          stdin=subprocess.DEVNULL, env={**CLEAN_ENV, **(extra_env or {})},
                          timeout=remaining(deadline), pass_fds=pass_fds)


def control(action, deadline, lock_fd, *args):
    # The shell keeps the locked descriptor while waiting for sudo. A killed
    # controller cannot make a new controller race its in-flight systemd request.
    command = ['/bin/bash', '--noprofile', '--norc', '-c',
               '/usr/bin/sudo -n -- "$@"; status=$?; exit "$status"', 'lab-control',
               str(HELPER), action, *args]
    limit = remaining(deadline)
    with open(os.devnull, 'rb') as devnull:
        helper = subprocess.Popen(command, stdin=devnull, stdout=subprocess.DEVNULL,
                                  stderr=subprocess.DEVNULL, env=CLEAN_ENV,
                                  preexec_fn=os.setpgrp, pass_fds=(lock_fd,))
    try:
        result = helper.wait(timeout=limit)
    except subprocess.TimeoutExpired:
        # Do not start an in-process rollback while the old request is unresolved.
        raise UncertainJob('systemd request uncertain; wait for lock, then run --recover') from None
    require(result == 0, 'lab systemd helper refused or failed: ' + action)


def unit_state(deadline):
    fields = ('LoadState', 'ActiveState', 'SubState', 'MainPID', 'ControlGroup',
              'Transient', 'Description', 'DropInPaths')
    result = capture(['/bin/systemctl', 'show', UNIT, '--no-pager',
                      *[arg for field in fields for arg in ('-p', field)]], deadline)
    values = dict(line.split('=', 1) for line in result.stdout.decode().splitlines() if '=' in line)
    load = values.get('LoadState')
    if load == 'not-found':
        return ('inactive', 'dead', 0)
    require(result.returncode == 0 and load == 'loaded'
            and values.get('Transient') == 'yes'
            and values.get('Description') == 'APE Deploy v08 lab UID ' + str(os.geteuid())
            and not values.get('DropInPaths') and values.get('ControlGroup', '') in ('', CGROUP),
            'unexpected systemd unit identity')
    return values['ActiveState'], values['SubState'], int(values['MainPID'])


def jobs_pending(deadline):
    result = capture(['/bin/systemctl', 'list-jobs', '--no-legend', '--no-pager', '--plain'], deadline)
    require(result.returncode == 0, 'cannot inspect systemd jobs')
    return any(fields[1:2] == [UNIT] for fields in
               (row.split() for row in result.stdout.decode().splitlines()))


def cgroup_pids():
    hierarchy = Path('/sys/fs/cgroup')
    if (hierarchy / 'cgroup.controllers').is_file():
        manager = hierarchy
    else:
        manager = hierarchy / 'systemd'
    require((manager / 'cgroup.procs').is_file(), 'unsupported systemd cgroup layout')
    group = manager / CGROUP.lstrip('/')
    try:
        group.stat()
    except FileNotFoundError:
        return set()
    pids = set()

    def propagate(error):
        raise error

    for directory, _, _ in os.walk(group, onerror=propagate):
        pids.update(int(pid) for pid in (Path(directory) / 'cgroup.procs').read_text().split())
    return pids


def listeners(port, deadline, *, processes=False):
    require(port in (PORT, DB_PORT), 'unexpected lab port')
    flags = '-ltnp' if processes else '-ltn'
    ss = shutil.which('ss', path=CLEAN_ENV['PATH'])
    require(ss is not None, 'iproute2 ss is required')
    result = capture([ss, '-H', flags, 'sport = :' + str(port)], deadline)
    require(result.returncode == 0, 'cannot inspect lab listeners')
    parsed = []
    for line in result.stdout.decode().splitlines():
        fields = line.split(maxsplit=5)
        require(len(fields) >= 5 and fields[0] == 'LISTEN', 'unexpected ss output')
        pids = set(map(int, re.findall(r'\bpid=(\d+)\b', fields[5]))) if len(fields) == 6 else set()
        parsed.append((fields[3], pids))
    return parsed


def java_args(slot):
    place = release_path(slot)
    return [JAVA, '-Xmx384m', '-Djava.net.preferIPv4Stack=true', '-jar', str(place / 'ape.jar'),
            '--server.address=127.0.0.1', '--server.port=' + str(PORT),
            '--spring.config.location=file:' + str(place / 'application.properties'),
            '--spring.datasource.url=' + DB_URL, '--spring.jpa.hibernate.ddl-auto=validate',
            '--spring.sql.init.mode=never', '--spring.flyway.enabled=false',
            '--spring.liquibase.enabled=false', '--ape.papers.write-mode=paused',
            '--ape.papers.protected-editor.enabled=false',
            '--ape.papers.protected-editor.legacy-writers-drained=false']


def process_identity(slot, deadline):
    active, substate, pid = unit_state(deadline)
    if (active, substate) != ('active', 'running') or pid <= 0 or jobs_pending(deadline):
        return None
    try:
        proc = Path('/proc') / str(pid)
        if proc.stat().st_uid != os.geteuid() or cgroup_pids() != {pid}:
            return None
        if listeners(PORT, deadline, processes=True) != [('127.0.0.1:' + str(PORT), {pid})]:
            return None
        if not os.path.samefile(proc / 'exe', JAVA):
            return None
        args = (proc / 'cmdline').read_bytes().split(b'\0')[:-1]
        if args != [os.fsencode(arg) for arg in java_args(slot)]:
            return None
        start_ticks = (proc / 'stat').read_bytes().rsplit(b') ', 1)[1].split()[19]
        return pid, start_ticks
    except (FileNotFoundError, ProcessLookupError):
        return None


@contextlib.contextmanager
def http_deadline(deadline):
    # Socket timeouts alone allow a slow peer to extend total header/body time.
    def expired(_signum, _frame):
        raise TimeoutError('HTTP probe deadline exceeded')

    seconds = min(3, remaining(deadline))
    old_handler = signal.signal(signal.SIGALRM, expired)
    signal.setitimer(signal.ITIMER_REAL, seconds)
    try:
        yield
    finally:
        signal.setitimer(signal.ITIMER_REAL, 0)
        signal.signal(signal.SIGALRM, old_handler)


def local_get(path, deadline, limit):
    with http_deadline(deadline):
        connection = http.client.HTTPConnection('127.0.0.1', PORT, timeout=min(2, remaining(deadline)))
        try:
            connection.request('GET', path)
            response = connection.getresponse()
            body = response.read(limit + 1)
            return response.status, response.headers.get_all('Location', []), body
        finally:
            connection.close()


def healthy(slot, deadline):
    identity = process_identity(slot, deadline)
    if identity is None:
        return None
    try:
        code, _, html = local_get('/papers', deadline, 512 * 1024)
        if code != 200 or len(html) > 512 * 1024 or b'papers-v2.css' not in html:
            return None
        code, _, body = local_get('/api/papers', deadline, 2 * 1024 * 1024)
        if code != 200 or len(body) > 2 * 1024 * 1024 or not isinstance(json.loads(body), list):
            return None
        code, location, body = local_get('/api/paperLogs', deadline, 8192)
        login = location in (['/login'], ['http://127.0.0.1:' + str(PORT) + '/login'])
        if len(body) > 8192 or not ((code == 401 and not location) or (code == 302 and login)):
            return None
        if process_identity(slot, deadline) == identity:
            return identity
    except (OSError, http.client.HTTPException, ValueError, RecursionError):
        return None
    return None


def wait_healthy(slot, deadline):
    previous, since = None, 0
    while time.monotonic() < deadline:
        identity = healthy(slot, deadline)
        now = time.monotonic()
        if now >= deadline:
            break
        if identity and identity == previous and now - since >= 2:
            return
        if previous != identity:
            previous, since = identity, now
        time.sleep(min(0.25, deadline - now))
    raise LabError('expected Java release did not become stably healthy')


def down(deadline):
    active, substate, pid = unit_state(deadline)
    if active not in ('inactive', 'failed') or substate not in ('dead', 'failed') or pid != 0:
        return False
    try:
        return not jobs_pending(deadline) and not cgroup_pids() and not listeners(PORT, deadline)
    except FileNotFoundError:
        # The transient cgroup may have disappeared while it was being enumerated.
        return False


def stop(deadline, lock_fd):
    control('stop', deadline, lock_fd)
    while not down(deadline):
        time.sleep(min(0.25, remaining(deadline)))


def launch(deadline, lock_fd, slot, sha):
    require(down(deadline), 'lab service, job or listener still present before start')
    control('start', deadline, lock_fd, slot, sha)


def fault(point, marker):
    if marker and marker[1] == point:
        os.kill(os.getpid(), marker[0])


def recover(deadline, lock_fd):
    data = journal()
    active = data['active']
    sha, version = release_identity(data, active)
    verify_release(active, sha, version)
    try:
        current = pointer()
    except FileNotFoundError:
        current = None

    # Recovering a pointer that already names the previous release requires no
    # journal writes before Java start, even when the disk is out of space.
    if current != active or not healthy(active, deadline):
        stop(deadline, lock_fd)
        if current != active:
            switch(active, sha, version)
        launch(deadline, lock_fd, active, sha)
    wait_healthy(active, deadline)
    require(pointer() == active, 'unexpected link after recovery')
    verify_release(active, sha, version)
    remaining(deadline)
    if data['pending'] is not None:
        finish(data, active, 'rollback_verified')
        remaining(deadline)
        return 'rollback_verified'
    sync_dir(ROOT)
    remaining(deadline)
    return 'active_verified'


def deploy(slot, deadline, lock_fd, marker=None):
    data = journal()
    previous = data['active']
    require(data['pending'] is None, 'unfinished operation: run --recover')
    require(type(slot) is str and slot in VIEWS and slot != previous, 'unexpected candidate')
    require(pointer() == previous, 'active pointer disagrees with operation record')
    verify_release(previous, *release_identity(data, previous))
    sha, version = release_identity(data, slot)
    verify_release(slot, sha, version)
    require(healthy(previous, deadline), 'baseline unhealthy')
    intended = dict(data, pending=slot, result='pending')
    write_json(ROOT / 'operation.json', intended)
    # Reserve time for rollback within the same operation budget.
    candidate_deadline = min(time.monotonic() + (25 if slot == 'broken' else 75), deadline - 55)
    try:
        fault('before-stop', marker)
        stop(candidate_deadline, lock_fd)
        fault('after-stop', marker)
        fault('before-switch', marker)
        switch(slot, sha, version)
        fault('after-switch', marker)
        fault('before-start', marker)
        launch(candidate_deadline, lock_fd, slot, sha)
        fault('after-start', marker)
        wait_healthy(slot, candidate_deadline)
        require(pointer() == slot, 'unexpected candidate link')
        verify_release(slot, sha, version)
    except UncertainJob:
        raise
    except (LabError, OSError, subprocess.SubprocessError) as exc:
        print('CANDIDATE FAILED: ' + (str(exc) if type(exc) is LabError else type(exc).__name__), flush=True)
        require(recover(deadline, lock_fd) == 'rollback_verified', 'rollback result uncertain')
        return 2
    # A failure here is not reported as a rollback. Preserve/reconcile the record.
    remaining(deadline)
    finish(intended, slot, 'committed')
    remaining(deadline)
    return 0


def mysql_command(defaults):
    # mysql requires the option-file selector before the connection options.
    return ['/usr/bin/mysql', defaults, '--protocol=TCP', '--host=127.0.0.1',
            '--port=' + str(DB_PORT), '--database=' + DB_SCHEMA, '--skip-reconnect',
            '--connect-timeout=3', '--batch', '--skip-column-names']


def check_mysql_client(deadline):
    # Help exits without connecting. Keep it last so the shared options are parsed first.
    try:
        result = capture(mysql_command('--no-defaults') + ['--help'], deadline, extra_env=MYSQL_ENV)
    except (OSError, subprocess.TimeoutExpired):
        raise LabError('cannot check options for /usr/bin/mysql') from None
    require(result.returncode == 0, '/usr/bin/mysql rejected the lab client options')


def verify_db(config, deadline):
    require(listeners(DB_PORT, deadline) == [('127.0.0.1:' + str(DB_PORT), set())],
            'synthetic MySQL must have exactly one IPv4 loopback listener')

    def option(value):
        return '"' + value.replace('\\', '\\\\').replace('"', '\\"') + '"'

    with tempfile.TemporaryFile() as auth:
        auth.write(('[client]\nuser=' + option(config['username']) +
                    '\npassword=' + option(config['password']) + '\n').encode('utf-8'))
        auth.flush()
        fd = auth.fileno()
        command = mysql_command('--defaults-file=/proc/self/fd/' + str(fd))
        command.append('--execute=SELECT @@server_uuid, DATABASE(), VERSION()')
        outcome = capture(command, deadline, extra_env=MYSQL_ENV, pass_fds=(fd,))
    values = outcome.stdout.decode('utf-8', 'replace').strip().split('\t')
    require(outcome.returncode == 0 and len(values) == 3 and values[0] == config['db_uuid']
            and values[1] == DB_SCHEMA and re.fullmatch(r'5\.7\.\d+(?:[-.].*)?', values[2]),
            'synthetic MySQL identity or version mismatch')


def launcher(slot, sha):
    data = journal()
    expected_sha, version = release_identity(data, slot)
    require(sha == expected_sha and slot in (data['active'], data['pending'])
            and pointer() == slot, 'launcher target disagrees with durable lab intent')
    verify_release(slot, sha, version)
    config = read_json('lab.json')
    require(set(config) == {'username', 'password', 'remember_me', 'db_uuid'}
            and all(isinstance(value, str) and value and
                    not any(ord(char) < 32 or ord(char) == 127 for char in value)
                    for value in config.values())
            and UUID.fullmatch(config['db_uuid']), 'invalid private lab settings')
    verify_db(config, time.monotonic() + 10)
    verify_release(slot, sha, version)
    args = java_args(slot)
    env = {**CLEAN_ENV, 'HOME': str(HOME), 'SPRING_DATASOURCE_USERNAME': config['username'],
           'SPRING_DATASOURCE_PASSWORD': config['password'], 'APE_REMEMBER_ME_KEY': config['remember_me']}
    # Keep launcher diagnostics, but prevent the JVM from emitting secrets to journald.
    with open(os.devnull, 'wb') as discard:
        os.dup2(discard.fileno(), 1)
        os.dup2(discard.fileno(), 2)
    os.execve(JAVA, args, env)


def check_java(deadline):
    version = capture([JAVA, '--version'], deadline)
    require(version.returncode == 0 and re.match(rb'(?:openjdk|java) 17(?:[.\s]|$)', version.stdout),
            'the lab requires Java 17 at /usr/bin/java')


def baseline_record(sha, base_sha):
    require(valid_hash(sha), 'expected JAR SHA-256 is required')
    state = {'active': 'base', 'pending': None, 'result': 'baseline'}
    if base_sha is None:
        return dict(state, schema=1, sha256=sha)
    require(valid_hash(base_sha) and base_sha != sha, 'base and candidate must have distinct SHA-256 values')
    return dict(state, schema=2, releases={
        'base': {'version': RELEASE_VERSIONS['base'], 'sha256': base_sha},
        'candidate': {'version': RELEASE_VERSIONS['candidate'], 'sha256': sha},
    })


def provision(sha, db_uuid, deadline, lock_fd, base_sha=None):
    require(UUID.fullmatch(db_uuid), 'expected synthetic MySQL UUID is required')
    data = baseline_record(sha, base_sha)
    candidate = CANDIDATE_SOURCE if base_sha is not None else SOURCE
    require(not os.path.lexists(ROOT), 'lab state already exists: inspect with --status')
    helper = HELPER.lstat()
    require(stat.S_ISREG(helper.st_mode) and helper.st_uid == 0
            and stat.S_IMODE(helper.st_mode) == 0o755, 'install the root-owned lab helper as described in README')
    check_java(deadline)
    check_mysql_client(min(deadline, time.monotonic() + 5))
    sources = {'base': SOURCE, 'good': candidate, 'broken': candidate}
    for slot in ('base', 'good') if base_sha is not None else ('base',):
        with private_file(sources[slot], private=False) as stream:
            verify_jar(stream, *release_identity(data, slot))
    require(down(deadline), 'lab port or unit already in use')
    user, password = credentials(CREDENTIALS)
    config = {'username': user, 'password': password, 'db_uuid': db_uuid,
              'remember_me': secrets.token_urlsafe(48)}
    verify_db(config, min(deadline, time.monotonic() + 10))
    ROOT.mkdir(mode=0o700)
    (ROOT / 'releases').mkdir(mode=0o700)
    for slot, source in sources.items():
        publish(slot, source, *release_identity(data, slot))
    atomic_write(ROOT / 'launcher.py', Path(__file__).read_bytes())
    (ROOT / 'launcher.py').chmod(0o400)
    write_json(ROOT / 'lab.json', config)
    write_json(ROOT / 'operation.json', data)
    base_hash, version = release_identity(data, 'base')
    switch('base', base_hash, version)
    sync_dir(ROOT.parent)
    launch(deadline, lock_fd, 'base', base_hash)
    wait_healthy('base', deadline)


def cleanup(deadline, lock_fd):
    data = journal()
    require(data['pending'] is None, 'unfinished operation: retain state and run --recover')
    verify_release(data['active'], *release_identity(data, data['active']))
    require(pointer() == data['active'], 'unexpected pointer: retain state for inspection')
    stop(deadline, lock_fd)
    shutil.rmtree(ROOT)
    sync_dir(ROOT.parent)


def crash_trial(slot, signum, point, lock_fd):
    pid = os.fork()
    if pid == 0:
        try:
            result = deploy(slot, time.monotonic() + 150, lock_fd, (signum, point))
        except Exception:
            result = 1
        os._exit(result)
    _, status = os.waitpid(pid, 0)
    require(os.WIFSIGNALED(status) and os.WTERMSIG(status) == signum,
            'controller did not reach the requested fault point')


def full_test(sha, db_uuid, lock_fd, base_sha=None):
    provision(sha, db_uuid, time.monotonic() + 90, lock_fd, base_sha)
    probe = capture([sys.executable, '-I', str(Path(__file__).resolve()), 'status'],
                    time.monotonic() + 5)
    require(probe.returncode == 75, 'parallel CLI failed to refuse the held lock')
    if base_sha is not None:
        require(deploy('broken', time.monotonic() + 150, lock_fd) == 2 and pointer() == 'base',
                'broken 1.5.1 candidate did not roll back to 1.5.0')
    require(deploy('good', time.monotonic() + 150, lock_fd) == 0, 'healthy switch failed')
    if base_sha is not None:
        require(deploy('base', time.monotonic() + 150, lock_fd) == 0, 'verified downgrade to 1.5.0 failed')
        require(deploy('good', time.monotonic() + 150, lock_fd) == 0, 'repeat upgrade to 1.5.1 failed')
    else:
        require(deploy('broken', time.monotonic() + 150, lock_fd) == 2,
                'broken candidate did not produce a verified rollback')
    for signum, points in ((signal.SIGKILL, FAULTS), (signal.SIGTERM, ('after-switch',))):
        for point in points:
            crash_trial('base', signum, point, lock_fd)
            require(journal()['pending'] == 'base', 'crash did not leave durable intent')
            require(recover(time.monotonic() + 90, lock_fd) == 'rollback_verified'
                    and pointer() == 'good', 'controller crash recovery failed')
            print('CONTROLLER ' + signum.name + ' ' + point + ': RECOVERED', flush=True)
    for action in ('term-java', 'kill-java'):
        deadline = time.monotonic() + 90
        require(healthy('good', deadline), 'Java missing before signal test')
        control(action, deadline, lock_fd)
        while not down(deadline):
            time.sleep(min(0.25, remaining(deadline)))
        require(recover(deadline, lock_fd) == 'active_verified', 'Java exit recovery failed')
        print(action.upper() + ': RECOVERED', flush=True)
    cleanup(time.monotonic() + 45, lock_fd)
    print('APE DEPLOY 0.8 LAB: PASS (including cleanup)', flush=True)


def main():
    require(os.geteuid() != 0, 'run as the unprivileged VM user')
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='action', required=True)
    run = sub.add_parser('run')
    run.add_argument('--sha256', required=True)
    run.add_argument('--base-sha256', help='separate 1.5.0 rollback hash; --sha256 then describes 1.5.1')
    run.add_argument('--db-uuid', required=True)
    for action in ('status', 'recover', 'cleanup', 'check-mysql-client'):
        sub.add_parser(action)
    internal = sub.add_parser('launch')
    internal.add_argument('slot', choices=VIEWS)
    internal.add_argument('sha256')
    args = parser.parse_args()
    if args.action == 'check-mysql-client':
        check_mysql_client(time.monotonic() + 5)
        print('MySQL client options: PASS')
        return
    if args.action == 'launch':
        launcher(args.slot, args.sha256)
        return
    with locked() as lock_fd:
        if args.action == 'run':
            full_test(args.sha256, args.db_uuid, lock_fd, args.base_sha256)
        elif args.action == 'status':
            if not os.path.lexists(ROOT):
                print('No lab state')
                return
            data = journal()
            print('Recorded:', data['active'], 'candidate:', data['pending'], 'result:', data['result'])
            print('Recorded release version:', release_identity(data, data['active'])[1])
            print('Link:', pointer())
            print('Recorded release healthy:', bool(healthy(data['active'], time.monotonic() + 12)))
        elif args.action == 'recover':
            result = recover(time.monotonic() + 100, lock_fd)
            print('Recovery result:', result, flush=True)
        else:
            cleanup(time.monotonic() + 45, lock_fd)
            print('Lab state removed after confirmed service stop', flush=True)


if __name__ == '__main__':
    try:
        main()
    except LockBusy as exc:
        print('STOP:', exc, file=sys.stderr)
        sys.exit(75)
    except LabError as exc:
        print('STOP:', exc, file=sys.stderr)
        sys.exit(1)
    except (OSError, ValueError, TypeError, KeyError, subprocess.SubprocessError, RecursionError) as exc:
        # Exceptions from parsers or secret-bearing subprocesses can contain credentials.
        print('LAB ERROR:', type(exc).__name__, '(inspect retained state)', file=sys.stderr)
        sys.exit(1)
