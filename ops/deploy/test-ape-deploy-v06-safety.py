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
from unittest.mock import patch

SCRIPT = Path(__file__).with_name('ape-deploy-v06-lab.py')
spec = importlib.util.spec_from_file_location('ape_deploy_v06_lab', SCRIPT)
lab = importlib.util.module_from_spec(spec)
spec.loader.exec_module(lab)


class SafeLab(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory(prefix='ape-v06-unit-')
        self.prev = lab.ROOT
        lab.ROOT = Path(self.dir.name)
        (lab.ROOT / 'releases').mkdir()
        for item in ('base', 'good', 'broken'):
            src = lab.ROOT / (item + '.dummy')
            src.write_bytes(('fake lab file ' + item).encode())
            lab.publish_immutable(item, src, lab.sha256(src), 'v2' if item != 'broken' else 'invalid')
        lab.atomic_json(lab.state_file(), {'schema': 1, 'phase': 'idle', 'previous': None,
                                           'candidate': None, 'result': 'prepared'})
        lab.switch('base')

    def tearDown(self):
        lab.ROOT = self.prev
        self.dir.cleanup()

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
                                           'previous': 'base', 'candidate': 'good'})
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
                                           'previous': '../../prod', 'candidate': 'good'})
        with self.assertRaisesRegex(RuntimeError, 'unsafe release name'):
            lab.read_state()

    def test_unsafe_symlink_refused(self):
        (lab.ROOT / 'current').unlink()
        (lab.ROOT / 'current').symlink_to('/opt/ape/ape.jar')
        with self.assertRaisesRegex(RuntimeError, 'outside known releases'):
            lab.current_release()


if __name__ == '__main__':
    unittest.main(verbosity=2)
