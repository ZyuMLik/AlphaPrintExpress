#!/usr/bin/env python3
"""Purely local regression for journal, immutable artifacts, path safety, and locks."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import patch

SCRIPT = Path(__file__).with_name('ape-deploy-v07-lab.py')
spec = importlib.util.spec_from_file_location('ape_deploy_v07_lab', SCRIPT)
lab = importlib.util.module_from_spec(spec)
spec.loader.exec_module(lab)


class SafeLab(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory(prefix='ape-v07-unit-')
        self.prev = lab.ROOT
        lab.ROOT = Path(self.dir.name)
        (lab.ROOT / 'releases').mkdir()
        for item in ('base', 'good', 'broken'):
            src = lab.ROOT / (item + '.dummy')
            with zipfile.ZipFile(src, 'w') as jar:
                jar.writestr('META-INF/MANIFEST.MF',
                             'Manifest-Version: 1.0\nImplementation-Version: 1.5.0\n')
                jar.writestr('BOOT-INF/classes/static/css/papers-v2.css', 'test lab fixture')
            lab.publish_immutable(item, src, lab.sha256(src), 'v2' if item != 'broken' else 'NOT_A_VALID_VIEW_MODE')
        lab.atomic_json(lab.state_file(), {'schema': 1, 'phase': 'idle', 'previous': None,
                                           'candidate': None, 'result': 'prepared'})
        lab.switch('base')

    def tearDown(self):
        lab.ROOT = self.prev
        self.dir.cleanup()

    def test_reject_unexpected_metadata_field_before_switch(self):
        meta = lab.release_dir('good') / 'metadata.json'
        data = json.loads(meta.read_text())
        data['unreviewed_migration'] = False
        lab.atomic_json(meta, data)
        with self.assertRaisesRegex(RuntimeError, 'metadata keys'):
            lab.switch('good')
        self.assertEqual(lab.current_release(), 'base')

    def test_reject_unsafe_metadata_migration(self):
        meta = lab.release_dir('good') / 'metadata.json'
        data = json.loads(meta.read_text())
        data['migration_policy'] = 'requires-ddl'
        lab.atomic_json(meta, data)
        with self.assertRaisesRegex(RuntimeError, 'migration policy'):
            lab.switch('good')

    def test_reject_unknown_db_target(self):
        meta = lab.release_dir('good') / 'metadata.json'
        data = json.loads(meta.read_text())
        data['db_target'] = 'AlphaPrintExpress_mysql'
        lab.atomic_json(meta, data)
        with self.assertRaisesRegex(RuntimeError, 'schema target'):
            lab.switch('good')

    def test_reject_duplicate_json_key(self):
        meta = lab.release_dir('good') / 'metadata.json'
        original = meta.read_text()
        meta.write_text(original[:-2] + ',"version":"1.5.0"}' + '\n')
        with self.assertRaisesRegex(RuntimeError, 'duplicate JSON key'):
            lab.switch('good')

    def test_reject_ambiguous_jar_version(self):
        target = lab.release_dir('good') / 'ape.jar'
        # Writing a new private JAR is permitted only inside this test fixture.
        target.chmod(0o600)
        with zipfile.ZipFile(target, 'w') as zipped:
            zipped.writestr('META-INF/MANIFEST.MF',
                            'Implementation-Version: 1.5.0\nImplementation-Version: 1.5.1\n')
            zipped.writestr('BOOT-INF/classes/static/css/papers-v2.css', 'x')
        meta = lab.release_dir('good') / 'metadata.json'
        data = json.loads(meta.read_text())
        data['sha256'] = lab.sha256(target)
        lab.atomic_json(meta, data)
        with self.assertRaisesRegex(RuntimeError, 'ambiguous JAR version'):
            lab.switch('good')

    def test_reject_jar_declaring_schema_change(self):
        target = lab.release_dir('good') / 'ape.jar'
        target.chmod(0o600)
        with zipfile.ZipFile(target, 'w') as zipped:
            zipped.writestr('META-INF/MANIFEST.MF',
                            'Implementation-Version: 1.5.0\nAPE-Schema-Change: required\n')
            zipped.writestr('BOOT-INF/classes/static/css/papers-v2.css', 'x')
        meta = lab.release_dir('good') / 'metadata.json'
        data = json.loads(meta.read_text())
        data['sha256'] = lab.sha256(target)
        lab.atomic_json(meta, data)
        with self.assertRaisesRegex(RuntimeError, 'schema change'):
            lab.switch('good')

    def test_reject_modified_release_config(self):
        conf = lab.release_dir('good') / 'application.properties'
        conf.write_text('ape.papers.view-mode=legacy\n')
        with self.assertRaisesRegex(RuntimeError, 'configuration unexpected'):
            lab.switch('good')

    def test_reject_extra_journal_field(self):
        state = json.loads(lab.state_file().read_text())
        state['phase_note'] = 'unexpected'
        lab.atomic_json(lab.state_file(), state)
        with self.assertRaisesRegex(RuntimeError, 'journal keys'):
            lab.read_state()

    def test_reject_idle_journal_with_pending_operation(self):
        state = json.loads(lab.state_file().read_text())
        state['previous'] = 'base'
        lab.atomic_json(lab.state_file(), state)
        with self.assertRaisesRegex(RuntimeError, 'idle journal contains'):
            lab.read_state()

    def test_reject_symlink_lock(self):
        lock = lab.ROOT / 'controller.lock'
        target = lab.ROOT / 'safe_file'
        target.write_text('not a lock')
        lock.symlink_to(target)
        with self.assertRaises(OSError):
            with lab.locked():
                pass

    def test_release_name_and_hash_are_checked_before_publish(self):
        src = lab.ROOT / 'new.jar'
        src.write_bytes(b'fake')
        with self.assertRaisesRegex(RuntimeError, 'incorrect release view'):
            lab.publish_immutable('good', src, '0' * 64, 'legacy')
        with self.assertRaisesRegex(RuntimeError, 'invalid expected hash'):
            lab.publish_immutable('good', src, 'not-a-sha', 'v2')

    def test_atomic_pointer_switch_stays_inside_private_releases(self):
        self.assertEqual(lab.current_release(), 'base')
        lab.switch('good')
        self.assertEqual(lab.current_release(), 'good')
        with self.assertRaises(RuntimeError):
            lab.switch('../../prod')

    def test_immutable_version_refuses_second_publish_and_keeps_hash(self):
        src = lab.ROOT / 'base.dummy'
        orig = lab.sha256(lab.release_dir('base') / 'ape.jar')
        with self.assertRaises(FileExistsError):
            lab.publish_immutable('base', src, lab.sha256(src), 'v2')
        self.assertEqual(orig, lab.sha256(lab.release_dir('base') / 'ape.jar'))

    def test_corrupt_release_hash_refuses_switch(self):
        p = lab.release_dir('good') / 'metadata.json'
        data = json.loads(p.read_text())
        data['sha256'] = '0' * 64
        lab.atomic_json(p, data)
        with self.assertRaisesRegex(RuntimeError, 'checksum'):
            lab.switch('good')
        self.assertEqual(lab.current_release(), 'base')

    def test_unknown_journal_phase_refuses_recovery(self):
        lab.atomic_json(lab.state_file(), {'schema': 1, 'phase': 'future',
                                           'previous': 'base', 'candidate': 'good', 'result': None})
        with self.assertRaisesRegex(RuntimeError, 'unknown deployment phase'):
            lab.read_state()

    def test_journal_roundtrip_no_leak_and_event_log(self):
        lab.phase('prepared', previous='base', candidate='good')
        lab.phase('stopped')
        self.assertEqual(lab.read_state()['phase'], 'stopped')
        self.assertNotIn('password', (lab.ROOT / 'events.jsonl').read_text().lower())
        self.assertEqual((lab.state_file().stat().st_mode & 0o077), 0)

    def test_real_cross_process_lock_rejects_second_controller(self):
        with lab.locked():
            code = '''import importlib.util, pathlib, sys
spec=importlib.util.spec_from_file_location("m", sys.argv[1]); m=importlib.util.module_from_spec(spec); spec.loader.exec_module(m)
m.ROOT=pathlib.Path(sys.argv[2])
try:
    with m.locked(nonblock=True): sys.exit(76)
except RuntimeError: sys.exit(75)
'''
            result = subprocess.run([sys.executable, '-c', code, str(SCRIPT), str(lab.ROOT)],
                                    capture_output=True, text=True)
            self.assertEqual(result.returncode, 75, result.stderr)

    def test_crash_recovery_restores_previous_before_restarting(self):
        lab.switch('good')
        lab.phase('switched', previous='base', candidate='good')
        calls = []
        def controlled(action):
            calls.append(action)
        with patch.object(lab, 'service', side_effect=controlled), \
             patch.object(lab, 'wait_down', return_value=True), \
             patch.object(lab, 'wait_healthy', return_value=True):
            lab.recover_locked()
        self.assertEqual(calls, ['stop', 'start'])
        self.assertEqual(lab.current_release(), 'base')
        self.assertEqual(lab.read_state()['phase'], 'idle')
        self.assertEqual(lab.read_state()['result'], 'rollback_verified')

    def test_failure_to_recover_keeps_crash_journal(self):
        lab.switch('good')
        lab.phase('starting', previous='base', candidate='good')
        with patch.object(lab, 'service'), \
             patch.object(lab, 'wait_down', return_value=True), \
             patch.object(lab, 'wait_healthy', return_value=False):
            with self.assertRaisesRegex(RuntimeError, 'ROLLBACK FAILED'):
                lab.recover_locked()
        self.assertEqual(lab.read_state()['phase'], 'restarting')

    def test_health_rejects_unrelated_process_owning_http_port(self):
        with patch.object(lab, 'unit_state', return_value=('active', 12345)), \
             patch.object(lab, 'listener_pids', return_value={99999}):
            self.assertFalse(lab.healthy())

    def test_corrupt_journal_previous_name_refused(self):
        lab.atomic_json(lab.state_file(), {'schema': 1, 'phase': 'switched',
                                           'previous': '../../prod', 'candidate': 'good', 'result': None})
        with self.assertRaisesRegex(RuntimeError, 'unsafe release name'):
            lab.read_state()

    def test_unsafe_symlink_refused(self):
        (lab.ROOT / 'current').unlink()
        (lab.ROOT / 'current').symlink_to('/opt/ape/ape.jar')
        with self.assertRaisesRegex(RuntimeError, 'outside known releases'):
            lab.current_release()


if __name__ == '__main__':
    unittest.main(verbosity=2)
