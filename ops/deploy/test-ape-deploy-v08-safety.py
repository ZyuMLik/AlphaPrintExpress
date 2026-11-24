#!/usr/bin/env python3
"""Offline v0.8 regressions. Temporary files and fake systemd/HTTP/MySQL only."""
from contextlib import ExitStack, redirect_stdout
import importlib.util
import io
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from unittest.mock import Mock, patch
import warnings
import zipfile

FILE = Path(__file__).with_name('ape-deploy-v08-lab.py')
SPEC = importlib.util.spec_from_file_location('lab08', FILE)
lab = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(lab)
MANIFEST = b'Manifest-Version: 1.0\r\nImplementation-Version: 1.5.0\r\n\r\n'
CANDIDATE_MANIFEST = MANIFEST.replace(b'1.5.0', b'1.5.1')
CSS = 'BOOT-INF/classes/static/css/papers-v2.css'
TEMPLATE = 'BOOT-INF/classes/templates/papers/v2/index.html'
UUID = '12345678-1234-1234-1234-123456789abc'


def fixture_jar(path, manifest=MANIFEST, extra=None, css=True, shakti=False):
    with zipfile.ZipFile(path, 'w') as jar:
        jar.writestr('META-INF/MANIFEST.MF', manifest)
        if css:
            jar.writestr(CSS, '.sample{}')
        jar.writestr(TEMPLATE, '<p>fixture</p>')
        if shakti:
            for name in ('shakti-card.mjs', 'shakti/rotation.mjs', 'shakti/ordinary.v2.json', 'shakti/special.v2.json'):
                jar.writestr('BOOT-INF/classes/static/js/papers-v2/' + name, '')
        if extra:
            with warnings.catch_warnings():
                warnings.simplefilter('ignore', UserWarning)
                jar.writestr(extra, manifest)
    with path.open('rb') as stream:
        return lab.digest(stream)


def response(stdout=b'', code=0):
    return subprocess.CompletedProcess([], code, stdout)


class ManifestChecks(unittest.TestCase):
    def inspect(self, version='1.5.0', **kwargs):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'candidate.jar'
            sha = fixture_jar(path, **kwargs)
            with path.open('rb') as stream:
                lab.verify_jar(stream, sha, version)

    def test_manifest_folds_case_and_continuations_in_main_section(self):
        self.inspect(manifest=b'Manifest-Version: 1.0\r\nimplementation-version: 1.\r\n'
                              b' 5.0\r\naPe-Schema-Change: no\r\n ne\r\n\r\n'
                              b'Name: example\r\nComment: value\r\n\r\n')

    def test_manifest_supports_cr_and_utf8_continuation(self):
        self.inspect(manifest=b'Manifest-Version: 1.0\rImplementation-Version: 1.5.0\r'
                              b'Comment: \xc3\r \xa9\r\r')

    def test_duplicate_attribute_with_different_case_rejected(self):
        with self.assertRaisesRegex(lab.LabError, 'duplicate JAR manifest attribute'):
            self.inspect(manifest=MANIFEST[:-2] + b'implementation-version: 1.5.0\r\n\r\n')

    def test_per_entry_version_rejected(self):
        with self.assertRaisesRegex(lab.LabError, 'ambiguous named'):
            self.inspect(manifest=MANIFEST + b'Name: a/b\r\nImplementation-Version: 1.5.0\r\n')

    def test_orphan_continuation_rejected(self):
        with self.assertRaisesRegex(lab.LabError, 'orphan'):
            self.inspect(manifest=MANIFEST + b' orphan\r\n')

    def test_folded_schema_change_rejected(self):
        with self.assertRaisesRegex(lab.LabError, 'declares a schema change'):
            self.inspect(manifest=MANIFEST[:-2] + b'APE-Schema-Change: re\r\n quired\r\n')

    def test_duplicate_zip_entry_rejected(self):
        with self.assertRaisesRegex(lab.LabError, 'duplicate JAR entry'):
            self.inspect(extra='META-INF/MANIFEST.MF')

    def test_case_variant_manifest_entry_rejected(self):
        with self.assertRaisesRegex(lab.LabError, 'ambiguous manifest'):
            self.inspect(extra='META-INF/manifest.mf')

    def test_absent_resource_rejected(self):
        with self.assertRaisesRegex(lab.LabError, 'required Papers v2 assets'):
            self.inspect(css=False)

    def test_oversized_manifest_rejected(self):
        with self.assertRaisesRegex(lab.LabError, 'oversized'):
            self.inspect(manifest=MANIFEST + b'x' * (129 * 1024))

    def test_candidate_requires_manifest_version_and_shakti_assets(self):
        self.inspect('1.5.1', manifest=CANDIDATE_MANIFEST, shakti=True)
        with self.assertRaisesRegex(lab.LabError, 'unexpected JAR version'):
            self.inspect('1.5.1', shakti=True)
        with self.assertRaisesRegex(lab.LabError, 'required Shakti v2 assets'):
            self.inspect('1.5.1', manifest=CANDIDATE_MANIFEST)


class StateChecks(unittest.TestCase):
    def setUp(self):
        stack = ExitStack()
        self.addCleanup(stack.close)
        self.parent = Path(stack.enter_context(tempfile.TemporaryDirectory()))
        self.root = self.parent / 'lab'
        self.lock = self.parent / 'controller.lock'
        stack.enter_context(patch.object(lab, 'ROOT', self.root))
        stack.enter_context(patch.object(lab, 'LOCK', self.lock))
        self.root.mkdir(mode=0o700)
        (self.root / 'releases').mkdir(mode=0o700)
        self.source = self.parent / 'source.jar'
        self.sha = fixture_jar(self.source)
        self.source.chmod(0o600)
        for slot in lab.VIEWS:
            lab.publish(slot, self.source, self.sha)
        lab.switch('base', self.sha)
        self.initial = {'schema': 1, 'sha256': self.sha, 'active': 'base', 'pending': None,
                        'result': 'baseline'}
        lab.write_json(self.root / 'operation.json', self.initial)
        self.deadline = time.monotonic() + 145

    def pending(self, slot):
        lab.write_json(self.root / 'operation.json', dict(self.initial, pending=slot, result='pending'))

    def fake_service(self, stack, *, running='base'):
        state = {'running': running}
        calls = []
        def control(action, _deadline, _fd, *args):
            calls.append((action, *args))
            state['running'] = args[0] if action == 'start' else None

        def ready(slot, _deadline):
            return state['running'] == slot and slot != 'broken'

        def wait(slot, deadline):
            if not ready(slot, deadline):
                raise lab.LabError('fake Java failed')

        stack.enter_context(patch.object(lab, 'control', side_effect=control))
        stack.enter_context(patch.object(lab, 'down', side_effect=lambda _: state['running'] is None))
        stack.enter_context(patch.object(lab, 'healthy', side_effect=ready))
        stack.enter_context(patch.object(lab, 'wait_healthy', side_effect=wait))
        stack.enter_context(redirect_stdout(io.StringIO()))
        return calls

    def test_confirmed_deploy_commits_pointer_and_record(self):
        with ExitStack() as stack:
            calls = self.fake_service(stack)
            self.assertEqual(lab.deploy('good', self.deadline, -1), 0)
        self.assertEqual(calls, [('stop',), ('start', 'good', self.sha)])
        self.assertEqual(lab.journal(), dict(self.initial, active='good', result='committed'))
        self.assertEqual(lab.pointer(), 'good')

    def test_candidate_failure_verifies_real_previous_pointer(self):
        with ExitStack() as stack:
            calls = self.fake_service(stack)
            self.assertEqual(lab.deploy('broken', self.deadline, -1), 2)
        self.assertEqual(calls, [('stop',), ('start', 'broken', self.sha),
                                 ('stop',), ('start', 'base', self.sha)])
        self.assertEqual(lab.pointer(), 'base')
        self.assertEqual(lab.journal()['result'], 'rollback_verified')

    def use_two_artifacts(self):
        artifact = self.parent / 'candidate.jar'
        candidate_sha = fixture_jar(artifact, CANDIDATE_MANIFEST, shakti=True)
        artifact.chmod(0o600)
        for slot in ('good', 'broken'):
            shutil.rmtree(lab.release_path(slot))
            lab.publish(slot, artifact, candidate_sha, '1.5.1')
        self.initial = lab.baseline_record(candidate_sha, self.sha)
        lab.write_json(self.root / 'operation.json', self.initial)
        return candidate_sha

    def test_bad_candidate_auto_rolls_back_to_separately_verified_150(self):
        candidate_sha = self.use_two_artifacts()
        with ExitStack() as stack:
            calls = self.fake_service(stack)
            self.assertEqual(lab.deploy('broken', self.deadline, -1), 2)
            self.assertEqual(lab.deploy('good', self.deadline, -1), 0)
            self.assertEqual(lab.deploy('base', self.deadline, -1), 0)
        self.assertEqual(calls, [('stop',), ('start', 'broken', candidate_sha),
                                 ('stop',), ('start', 'base', self.sha),
                                 ('stop',), ('start', 'good', candidate_sha),
                                 ('stop',), ('start', 'base', self.sha)])
        self.assertEqual(lab.pointer(), 'base')
        self.assertEqual(lab.journal(), dict(self.initial, result='committed'))

    def test_wrong_candidate_hash_is_rejected_before_stopping_baseline(self):
        self.use_two_artifacts()
        self.initial['releases']['candidate']['sha256'] = '0' * 64
        lab.write_json(self.root / 'operation.json', self.initial)
        with patch.object(lab, 'control') as control:
            with self.assertRaisesRegex(lab.LabError, 'SHA-256 mismatch'):
                lab.deploy('good', self.deadline, -1)
        control.assert_not_called()
        self.assertEqual(lab.pointer(), 'base')

    def test_schema_two_recovery_rejects_a_wrong_release_version(self):
        self.use_two_artifacts()
        self.initial['releases']['base']['version'] = '1.5.1'
        lab.write_json(self.root / 'operation.json', self.initial)
        with patch.object(lab, 'control') as control:
            with self.assertRaisesRegex(lab.LabError, 'preserve state'):
                lab.recover(self.deadline, -1)
        control.assert_not_called()

    def test_interrupted_two_artifact_switch_uses_baseline_identity(self):
        candidate_sha = self.use_two_artifacts()
        self.pending('good')
        lab.switch('good', candidate_sha, '1.5.1')
        with patch.object(lab, 'verify_db') as db:
            with self.assertRaisesRegex(lab.LabError, 'disagrees with durable lab intent'):
                lab.launcher('good', self.sha)
        db.assert_not_called()
        with ExitStack() as stack:
            calls = self.fake_service(stack, running='good')
            self.assertEqual(lab.recover(self.deadline, -1), 'rollback_verified')
        self.assertEqual(calls, [('stop',), ('start', 'base', self.sha)])
        self.assertEqual(lab.pointer(), 'base')

    def test_identical_hashes_are_not_two_release_identities(self):
        with self.assertRaisesRegex(lab.LabError, 'distinct SHA-256'):
            lab.baseline_record(self.sha, self.sha)

    def test_full_disk_on_prepare_does_not_stop_service(self):
        with patch.object(lab, 'write_json', side_effect=OSError(28, 'no space')), \
                patch.object(lab, 'healthy', return_value=True), patch.object(lab, 'control') as control:
            with self.assertRaises(OSError):
                lab.deploy('good', self.deadline, -1)
        control.assert_not_called()
        self.assertEqual(lab.journal(), self.initial)

    def test_disk_full_after_stop_attempts_old_start_before_journal_write(self):
        self.pending('good')
        with ExitStack() as stack:
            calls = self.fake_service(stack, running=None)
            with patch.object(lab, 'write_json', side_effect=OSError(28, 'no space')):
                with self.assertRaises(OSError):
                    lab.recover(self.deadline, -1)
        self.assertEqual(calls, [('stop',), ('start', 'base', self.sha)])
        self.assertEqual(lab.journal()['pending'], 'good')

    def test_commit_fsync_failure_does_not_claim_rollback(self):
        original = lab.sync_dir
        def fail_final(path):
            if lab.journal()['result'] == 'committed':
                raise OSError(5, 'directory sync failed')
            original(path)

        with ExitStack() as stack:
            calls = self.fake_service(stack)
            with patch.object(lab, 'sync_dir', side_effect=fail_final):
                with self.assertRaises(OSError):
                    lab.deploy('good', self.deadline, -1)
            self.assertEqual(lab.recover(self.deadline, -1), 'active_verified')
        self.assertEqual(calls, [('stop',), ('start', 'good', self.sha)])
        self.assertEqual(lab.pointer(), 'good')

    def test_switch_sync_error_after_rename_recovers_baseline(self):
        original = lab.sync_dir
        def fail_after_switch(path):
            if lab.pointer() == 'good':
                raise OSError(5, 'directory sync failed')
            original(path)

        with ExitStack() as stack:
            self.fake_service(stack)
            with patch.object(lab, 'sync_dir', side_effect=fail_after_switch):
                self.assertEqual(lab.deploy('good', self.deadline, -1), 2)
        self.assertEqual(lab.pointer(), 'base')

    def test_failed_recovery_leaves_pending_state(self):
        self.pending('good')
        lab.switch('good', self.sha)
        with ExitStack() as stack:
            self.fake_service(stack, running='good')
            with patch.object(lab, 'wait_healthy', side_effect=lab.LabError('failed baseline')):
                with self.assertRaisesRegex(lab.LabError, 'failed baseline'):
                    lab.recover(self.deadline, -1)
        self.assertEqual(lab.journal()['pending'], 'good')
        self.assertEqual(lab.pointer(), 'base')

    def test_unresolved_job_does_not_race_rollback(self):
        with patch.object(lab, 'healthy', return_value=True), \
                patch.object(lab, 'control', side_effect=lab.UncertainJob('still running')) as control:
            with self.assertRaises(lab.UncertainJob):
                lab.deploy('good', self.deadline, -1)
        control.assert_called_once()
        self.assertEqual(lab.journal()['pending'], 'good')

    def test_inflight_helper_preserves_lock_after_controller_closes_fd(self):
        real_popen = subprocess.Popen
        marker = self.parent / 'allow-helper-exit'
        children = []

        def simulate(_args, **kwargs):
            child = real_popen(['/bin/bash', '-c', 'until [[ -f "$1" ]]; do sleep 0.02; done',
                                'mock-helper', str(marker)], **kwargs)
            children.append(child)
            return child

        try:
            with lab.locked() as fd, patch.object(lab.subprocess, 'Popen', side_effect=simulate):
                with self.assertRaises(lab.UncertainJob):
                    lab.control('stop', time.monotonic() + 0.05, fd)
            with self.assertRaises(lab.LockBusy):
                with lab.locked():
                    self.fail('in-flight job lost the controller lock')
        finally:
            marker.touch()
            for child in children:
                child.wait(timeout=5)
        with lab.locked():
            self.assertTrue(self.lock.is_file())

    def test_corrupt_journal_stops_recovery_and_cleanup(self):
        state = self.root / 'operation.json'
        state.write_bytes(b'{"schema":1')
        with patch.object(lab, 'control') as control:
            for operation in (lab.recover, lab.cleanup):
                with self.subTest(operation=operation.__name__):
                    with self.assertRaisesRegex(lab.LabError, 'preserve state'):
                        operation(self.deadline, -1)
        control.assert_not_called()
        self.assertEqual(state.read_bytes(), b'{"schema":1')

    def test_missing_primary_record_is_never_guessed_from_pointer(self):
        (self.root / 'operation.json').unlink()
        with patch.object(lab, 'control') as control:
            with self.assertRaisesRegex(lab.LabError, 'preserve state'):
                lab.recover(self.deadline, -1)
        control.assert_not_called()

    def test_duplicate_journal_keys_rejected(self):
        record = json.dumps(self.initial)[:-1] + ', "active":"good"}'
        lab.atomic_write(self.root / 'operation.json', record.encode())
        with self.assertRaisesRegex(lab.LabError, 'preserve state'):
            lab.journal()

    def test_cleanup_refuses_pending_operation(self):
        self.pending('good')
        with patch.object(lab, 'control') as control:
            with self.assertRaisesRegex(lab.LabError, 'retain state'):
                lab.cleanup(self.deadline, -1)
        control.assert_not_called()
        self.assertTrue(self.root.is_dir())

    def test_cleanup_keeps_stable_lock_inode(self):
        with lab.locked() as fd, patch.object(lab, 'stop'):
            before = os.fstat(fd).st_ino
            lab.cleanup(self.deadline, fd)
            self.assertFalse(self.root.exists())
            self.assertEqual(self.lock.stat().st_ino, before)
            with self.assertRaises(lab.LockBusy):
                with lab.locked():
                    self.fail('cleanup lock was bypassed')

    def test_other_process_cannot_lock_after_state_deletion(self):
        source = """import runpy, sys
from pathlib import Path
loaded = runpy.run_path(sys.argv[1])
locked = loaded['locked']
locked.__wrapped__.__globals__['LOCK'] = Path(sys.argv[2])
try:
    with locked():
        sys.exit(4)
except loaded['LockBusy']:
    sys.exit(75)
"""
        with lab.locked() as fd, patch.object(lab, 'stop'):
            lab.cleanup(self.deadline, fd)
            result = subprocess.run([sys.executable, '-B', '-c', source, str(FILE), str(self.lock)],
                                    timeout=5, capture_output=True)
        self.assertEqual(result.returncode, 75, result.stderr)

    def test_lock_symlink_rejected(self):
        self.lock.symlink_to(self.source)
        with self.assertRaises(OSError):
            with lab.locked():
                self.fail('symlink lock accepted')

    def test_publish_refuses_existing_slot(self):
        with self.assertRaises(FileExistsError):
            lab.publish('base', self.source, self.sha)
        lab.verify_release('base', self.sha)

    def test_modified_readonly_jar_rejected_by_expected_digest(self):
        path = lab.release_path('good') / 'ape.jar'
        path.chmod(0o600)
        fixture_jar(path, manifest=MANIFEST + b'Name: different\r\n\r\n')
        path.chmod(0o400)
        with self.assertRaisesRegex(lab.LabError, 'SHA-256 mismatch'):
            lab.switch('good', self.sha)
        self.assertEqual(lab.pointer(), 'base')

    def test_symlinked_release_parent_rejected(self):
        (self.root / 'releases').rename(self.root / 'elsewhere')
        (self.root / 'releases').symlink_to(self.root / 'elsewhere')
        with self.assertRaises(OSError):
            lab.verify_release('base', self.sha)

    def test_symlinked_jar_and_configuration_rejected(self):
        for name in ('ape.jar', 'application.properties'):
            with self.subTest(name=name):
                file = lab.release_path('good') / name
                moved = file.with_suffix('.saved')
                file.rename(moved)
                file.symlink_to(moved)
                with self.assertRaises(OSError):
                    lab.verify_release('good', self.sha)
                file.unlink()
                moved.rename(file)

    def test_modified_configuration_rejected(self):
        file = lab.release_path('good') / 'application.properties'
        file.chmod(0o600)
        file.write_bytes(b'ape.papers.view-mode=unknown\n')
        file.chmod(0o400)
        with self.assertRaisesRegex(lab.LabError, 'configuration changed'):
            lab.verify_release('good', self.sha)

    def test_replacing_jar_during_validation_is_detected(self):
        path = lab.release_path('good') / 'ape.jar'
        replacement = self.parent / 'replacement'
        replacement.write_bytes(path.read_bytes())
        replacement.chmod(0o400)
        verify = lab.verify_jar

        def replaced(stream, sha, version):
            verify(stream, sha, version)
            os.replace(replacement, path)

        with patch.object(lab, 'verify_jar', side_effect=replaced):
            with self.assertRaisesRegex(lab.LabError, 'release file changed'):
                lab.verify_release('good', self.sha)

    def test_foreign_pointer_not_overwritten(self):
        link = self.root / 'current'
        link.unlink()
        link.symlink_to(self.parent / 'other')
        with self.assertRaisesRegex(lab.LabError, 'outside lab'):
            lab.switch('good', self.sha)
        self.assertEqual(os.readlink(link), str(self.parent / 'other'))

    def test_killed_controller_preserves_intent_before_and_after_mutations(self):
        for signum, point in ((signal.SIGKILL, 'before-stop'), (signal.SIGTERM, 'after-stop'),
                              (signal.SIGKILL, 'after-switch'), (signal.SIGTERM, 'after-start')):
            with self.subTest(signum=signum, point=point), ExitStack() as stack:
                self.fake_service(stack)
                lab.crash_trial('good', signum, point, -1)
                self.assertEqual(lab.journal()['pending'], 'good')
                self.assertEqual(lab.pointer(), 'good' if point in ('after-switch', 'after-start') else 'base')
                self.assertEqual(lab.recover(self.deadline, -1), 'rollback_verified')
                self.assertEqual(lab.pointer(), 'base')


class ProbeChecks(unittest.TestCase):
    def setUp(self):
        self.deadline = time.monotonic() + 45
        self.ok = ((200, [], b'<link href="papers-v2.css">'),
                   (200, [], b'[]'), (302, ['/login'], b''))

    def test_java_version_is_checked_before_using_the_runtime(self):
        for output, valid in ((b'openjdk 17.0.12 2024-07-16\n', True),
                              (b'openjdk 21.0.1\n', False)):
            with self.subTest(output=output), patch.object(lab, 'capture', return_value=response(output)):
                if valid:
                    lab.check_java(self.deadline)
                else:
                    with self.assertRaisesRegex(lab.LabError, 'requires Java 17'):
                        lab.check_java(self.deadline)

    def test_http_and_stable_process_identity(self):
        with patch.object(lab, 'process_identity', return_value=(12, b'7')), \
                patch.object(lab, 'local_get', side_effect=self.ok):
            self.assertEqual(lab.healthy('base', self.deadline), (12, b'7'))

    def test_pid_change_during_http_never_passes(self):
        with patch.object(lab, 'process_identity', side_effect=[(12, b'7'), (13, b'8')]), \
                patch.object(lab, 'local_get', side_effect=self.ok):
            self.assertIsNone(lab.healthy('base', self.deadline))

    def test_redirect_to_wrong_location_or_public_log_fails(self):
        for probe in ((302, ['https://example.invalid/login'], b''), (200, [], b'[]'),
                      (302, ['/login', '/login'], b''), (503, [], b'')):
            with self.subTest(probe=probe), patch.object(lab, 'process_identity', return_value=(12, b'7')), \
                    patch.object(lab, 'local_get', side_effect=(*self.ok[:2], probe)):
                self.assertIsNone(lab.healthy('base', self.deadline))

    def test_unexpected_json_shape_is_rejected(self):
        with patch.object(lab, 'process_identity', return_value=(12, b'7')), \
                patch.object(lab, 'local_get', side_effect=(self.ok[0], (200, [], b'{}'))):
            self.assertIsNone(lab.healthy('base', self.deadline))

    def test_foreign_listener_and_wrong_address_never_pass(self):
        for address, pid in (('127.0.0.1:18089', os.getpid() + 1),
                             ('0.0.0.0:18089', os.getpid())):
            with self.subTest(address=address, pid=pid), \
                    patch.object(lab, 'unit_state', return_value=('active', 'running', os.getpid())), \
                    patch.object(lab, 'jobs_pending', return_value=False), \
                    patch.object(lab, 'cgroup_pids', return_value={os.getpid()}), \
                    patch.object(lab, 'listeners', return_value=[(address, {pid})]), \
                    patch.object(lab, 'local_get') as get:
                self.assertIsNone(lab.healthy('good', self.deadline))
                get.assert_not_called()

    def test_matching_java_requires_the_expected_release_arguments(self):
        with tempfile.TemporaryDirectory() as directory, ExitStack() as stack:
            proc = Path(directory)
            process = proc / '123'
            process.mkdir()
            (process / 'stat').write_bytes(b'123 (java) S ' + b'0 ' * 18 + b'42 0\n')
            argv = b'\0'.join(map(os.fsencode, lab.java_args('base'))) + b'\0'
            (process / 'cmdline').write_bytes(argv)
            stack.enter_context(patch.object(lab, 'Path', return_value=proc))
            stack.enter_context(patch.object(lab, 'unit_state', return_value=('active', 'running', 123)))
            stack.enter_context(patch.object(lab, 'jobs_pending', return_value=False))
            stack.enter_context(patch.object(lab, 'cgroup_pids', return_value={123}))
            stack.enter_context(patch.object(lab, 'listeners', return_value=[('127.0.0.1:18089', {123})]))
            stack.enter_context(patch.object(lab.os.path, 'samefile', return_value=True))
            self.assertEqual(lab.process_identity('base', self.deadline), (123, b'42'))
            self.assertIsNone(lab.process_identity('good', self.deadline))

    def test_no_start_while_job_or_cgroup_or_listening_port_remains(self):
        for jobs, pids, ports in ((True, set(), []), (False, {22}, []),
                                  (False, set(), [('0.0.0.0:18089', set())])):
            with self.subTest(jobs=jobs, pids=pids, ports=ports), \
                    patch.object(lab, 'unit_state', return_value=('inactive', 'dead', 0)), \
                    patch.object(lab, 'jobs_pending', return_value=jobs), \
                    patch.object(lab, 'cgroup_pids', return_value=pids), \
                    patch.object(lab, 'listeners', return_value=ports), patch.object(lab, 'control') as control:
                with self.assertRaisesRegex(lab.LabError, 'still present'):
                    lab.launch(self.deadline, -1, 'base', '0' * 64)
                control.assert_not_called()

    def test_unit_identity_refuses_nontransient_or_foreign_unit(self):
        base = dict(LoadState='loaded', ActiveState='active', SubState='running', MainPID='123',
                    ControlGroup=lab.CGROUP, DropInPaths='', Transient='yes',
                    Description='APE Deploy v08 lab UID ' + str(os.geteuid()))
        for change in (dict(Transient='no'), dict(Description='other'), dict(DropInPaths='/other')):
            output = '\n'.join(f'{key}={value}' for key, value in {**base, **change}.items()).encode()
            with patch.object(lab, 'capture', return_value=response(output)):
                with self.assertRaisesRegex(lab.LabError, 'unit identity'):
                    lab.unit_state(self.deadline)

    def test_restarts_reset_the_stability_timer(self):
        identities = [(12, b'1'), (13, b'2'), (14, b'3')]
        # Clock advances more than the stability window, but no two probes see the same process.
        with patch.object(lab, 'healthy', side_effect=identities), patch.object(lab.time, 'sleep'), \
                patch.object(lab.time, 'monotonic', side_effect=[0, 1, 1, 3, 3, 5, 6]):
            with self.assertRaisesRegex(lab.LabError, 'stably healthy'):
                lab.wait_healthy('base', 6)


class CredentialChecks(unittest.TestCase):
    def values(self, data, mode=0o600):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'mysql.env'
            lab.atomic_write(path, data.encode())
            path.chmod(mode)
            return lab.credentials(path)

    def test_password_shell_metacharacters_stay_literal(self):
        self.assertEqual(self.values("export MYSQL_USER=fixture\nMYSQL_PASSWORD='$(literal); value'\n"),
                         ['fixture', '$(literal); value'])

    def test_standalone_shell_command_refused_as_data(self):
        with self.assertRaisesRegex(lab.LabError, 'literal credential assignment'):
            self.values('MYSQL_USER=fixture\ncommand argument\nMYSQL_PASSWORD=fixture\n')

    def test_foreign_declared_db_target_refused(self):
        with self.assertRaisesRegex(lab.LabError, 'different database target'):
            self.values('MYSQL_USER=fixture\nMYSQL_PASSWORD=fixture\nMYSQL_HOST=example.invalid\n')

    def test_password_file_permissions_enforced(self):
        with self.assertRaisesRegex(lab.LabError, 'permissions'):
            self.values('MYSQL_USER=fixture\nMYSQL_PASSWORD=fixture\n', 0o640)

    def test_mysql_probe_arguments_keep_the_verified_loopback_target(self):
        config = {'username': 'fixture', 'password': 'synthetic-only', 'db_uuid': UUID}
        output = f'{UUID}\tape_v2_dev\t5.7.42\n'.encode()
        with patch.object(lab, 'listeners', return_value=[('127.0.0.1:13309', set())]), \
                patch.object(lab, 'capture', return_value=response(output)) as command:
            lab.verify_db(config, time.monotonic() + 10)
        argv = command.call_args.args[0]
        (fd,) = command.call_args.kwargs['pass_fds']
        self.assertEqual(argv, [
            '/usr/bin/mysql', f'--defaults-file=/proc/self/fd/{fd}',
            '--protocol=TCP', '--host=127.0.0.1', '--port=13309', '--database=ape_v2_dev',
            '--skip-reconnect', '--connect-timeout=3', '--batch', '--skip-column-names',
            '--execute=SELECT @@server_uuid, DATABASE(), VERSION()',
        ])  # Keep the allowlist free of client-specific flags such as --skip-ssl.
        self.assertEqual(command.call_args.kwargs['extra_env'], {'MYSQL_TEST_LOGIN_FILE': '/dev/null'})
        self.assertNotIn(config['password'], str(command.call_args))

    def test_mysql_client_preflight_parses_shared_options_without_credentials(self):
        deadline = time.monotonic() + 5
        with patch.object(lab, 'capture', return_value=response()) as command, \
                patch.object(lab, 'credentials') as credentials, patch.object(lab, 'listeners') as listeners:
            lab.check_mysql_client(deadline)
        command.assert_called_once_with([
            '/usr/bin/mysql', '--no-defaults', '--protocol=TCP', '--host=127.0.0.1',
            '--port=13309', '--database=ape_v2_dev', '--skip-reconnect', '--connect-timeout=3',
            '--batch', '--skip-column-names', '--help',
        ], deadline, extra_env={'MYSQL_TEST_LOGIN_FILE': '/dev/null'})
        credentials.assert_not_called()
        listeners.assert_not_called()

    def test_mysql_client_preflight_refuses_rejected_options(self):
        with patch.object(lab, 'capture', return_value=response(code=2)):
            with self.assertRaisesRegex(lab.LabError, 'rejected the lab client options'):
                lab.check_mysql_client(time.monotonic() + 5)

    def test_mysql_probe_refuses_unexpected_uuid(self):
        config = {'username': 'fixture', 'password': 'synthetic-only', 'db_uuid': UUID}
        output = b'00000000-0000-0000-0000-000000000000\tape_v2_dev\t5.7.42\n'
        with patch.object(lab, 'listeners', return_value=[('127.0.0.1:13309', set())]), \
                patch.object(lab, 'capture', return_value=response(output)) as command:
            with self.assertRaisesRegex(lab.LabError, 'identity or version mismatch'):
                lab.verify_db(config, time.monotonic() + 10)
        self.assertNotIn(config['password'], str(command.call_args))
        self.assertIn('--protocol=TCP', command.call_args.args[0])

    def test_mysql_probe_refuses_wildcard_before_connecting(self):
        with patch.object(lab, 'listeners', return_value=[('0.0.0.0:13309', set())]), \
                patch.object(lab, 'capture') as command:
            with self.assertRaisesRegex(lab.LabError, 'IPv4 loopback'):
                lab.verify_db({}, time.monotonic() + 10)
        command.assert_not_called()


if __name__ == '__main__':
    unittest.main(verbosity=2)
