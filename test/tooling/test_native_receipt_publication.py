import ctypes
import importlib.util
import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
spec = importlib.util.spec_from_file_location('mixed_native_receipt', ROOT/'scripts/geometry-kernel-worker.py')
module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)


class NativeReceiptPublicationTest(unittest.TestCase):
    def denied(self, code=5):
        error = PermissionError('locked receipt'); error.winerror = code
        return error

    def test_transient_windows_sharing_failure_retries_same_atomic_payload(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/'worker.json'; real_replace = os.replace; attempts = []
            def replace(source, destination):
                attempts.append(Path(source).read_bytes())
                if len(attempts) < 3: raise self.denied(32)
                real_replace(source, destination)
            with patch.object(module.os, 'replace', side_effect=replace), patch.object(module.time, 'sleep') as sleep:
                module.write_json(path, {'status': 'complete', 'calls': 3})
            self.assertEqual(3, len(attempts)); self.assertTrue(all(p == attempts[0] for p in attempts))
            self.assertEqual([.01, .02], [item.args[0] for item in sleep.call_args_list])
            self.assertEqual(3, json.loads(path.read_text(encoding='utf-8'))['calls'])

    def test_persistent_lock_is_bounded_and_preserves_previous_receipt_and_partial(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/'worker.json'; path.write_text('{"calls":1}', encoding='utf-8')
            error = self.denied()
            with patch.object(module.os, 'replace', side_effect=error) as replace, patch.object(module.time, 'sleep') as sleep:
                with self.assertRaises(PermissionError) as caught: module.write_json(path, {'calls': 2})
            self.assertIs(error, caught.exception); self.assertEqual(8, replace.call_count)
            self.assertAlmostEqual(.71, sum(item.args[0] for item in sleep.call_args_list))
            self.assertEqual(1, json.loads(path.read_text(encoding='utf-8'))['calls'])
            self.assertEqual(2, json.loads(path.with_suffix('.partial.json').read_text(encoding='utf-8'))['calls'])

    def test_unrelated_errors_are_not_retried(self):
        with tempfile.TemporaryDirectory() as tmp:
            for error in [self.denied(87), PermissionError('non-Windows permission failure'), OSError('disk failure')]:
                with patch.object(module.os, 'replace', side_effect=error) as replace, patch.object(module.time, 'sleep') as sleep:
                    with self.assertRaises(type(error)): module.write_json(Path(tmp)/'worker.json', {})
                self.assertEqual(1, replace.call_count); sleep.assert_not_called()

    @unittest.skipUnless(os.name == 'nt', 'Windows sharing semantics')
    def test_real_reader_without_delete_sharing_can_release_during_bounded_retry(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/'worker.json'; path.write_text('{"calls":1}', encoding='utf-8')
            kernel = ctypes.WinDLL('kernel32', use_last_error=True)
            kernel.CreateFileW.argtypes = [ctypes.c_wchar_p, ctypes.c_ulong, ctypes.c_ulong, ctypes.c_void_p,
                                          ctypes.c_ulong, ctypes.c_ulong, ctypes.c_void_p]
            kernel.CreateFileW.restype = ctypes.c_void_p
            kernel.CloseHandle.argtypes = [ctypes.c_void_p]; kernel.CloseHandle.restype = ctypes.c_int
            handle = kernel.CreateFileW(str(path), 0x80000000, 1, None, 3, 0x80, None)
            self.assertNotEqual(ctypes.c_void_p(-1).value, handle)
            released = False
            def release(_seconds):
                nonlocal released
                self.assertTrue(kernel.CloseHandle(handle)); released = True
            try:
                with patch.object(module.time, 'sleep', side_effect=release) as sleep:
                    module.write_json(path, {'calls': 2})
                self.assertEqual(1, sleep.call_count)
                self.assertEqual(2, json.loads(path.read_text(encoding='utf-8'))['calls'])
            finally:
                if not released: kernel.CloseHandle(handle)
