"""Kernel proof for expanded budgets without filling the host's physical RAM."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import unittest
import ctypes
import tracemalloc

ROOT = Path(__file__).resolve().parents[2]


@unittest.skipUnless(os.name == 'nt', 'Windows expanded job tier')
class LargeWindowsJobTest(unittest.TestCase):
    def test_repeated_host_sampling_has_bounded_retained_memory(self):
        sys.path.insert(0, str(ROOT/'scripts'))
        from lib.windows_large_job import host_memory
        host_memory()
        tracemalloc.start()
        try:
            before = tracemalloc.get_traced_memory()[0]
            for _ in range(2000):
                state = host_memory()
            self.assertGreater(state['physicalBytes'], 0)
            self.assertLessEqual(state['availablePhysicalBytes'], state['physicalBytes'])
            self.assertLess(tracemalloc.get_traced_memory()[0]-before, 1024**2, 'Supervisor sampling must not retain memory per poll')
        finally: tracemalloc.stop()

    def alive(self, pid):
        from ctypes import wintypes as w
        kernel = ctypes.WinDLL('kernel32', use_last_error=True)
        kernel.OpenProcess.argtypes = [w.DWORD, w.BOOL, w.DWORD]; kernel.OpenProcess.restype = w.HANDLE
        kernel.WaitForSingleObject.argtypes = [w.HANDLE, w.DWORD]; kernel.WaitForSingleObject.restype = w.DWORD
        kernel.CloseHandle.argtypes = [w.HANDLE]; kernel.CloseHandle.restype = w.BOOL
        handle = kernel.OpenProcess(0x100000, False, pid)
        if not handle: return False
        try: return kernel.WaitForSingleObject(handle, 0) == 0x102
        finally: kernel.CloseHandle(handle)

    def command(self, folder, name, memory, code, seconds=60):
        return [sys.executable, str(ROOT/'scripts/run-windows-large-job.py'), '--memory-mib', str(memory),
                '--seconds', str(seconds), '--receipt', str(folder/(name+'.json')),
                '--reserve-host-mib', '0', '--reserve-other-mib', '0', '--minimum-host-free-mib', '0',
                '--', sys.executable, '-c', code]

    def test_actual_32g_kernel_admission_and_exclusive_heavy_slot(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output', prefix='large-job-') as tmp:
            folder = Path(tmp)
            release = folder/'release'
            ready = folder/'ready'
            code = 'import time;from pathlib import Path;allocation=bytearray(16*1024**2);Path('+repr(str(ready))+').write_text("ready")\nwhile not Path('+repr(str(release))+').exists():time.sleep(.05)'
            first = subprocess.Popen(self.command(folder, 'first', 32768, code), stdout=subprocess.PIPE, stderr=subprocess.PIPE, creationflags=subprocess.CREATE_NO_WINDOW)
            try:
                deadline = time.monotonic()+45
                while time.monotonic() < deadline:
                    path = folder/'first.json'
                    if path.exists():
                        state = json.loads(path.read_text(encoding='utf-8'))
                        if state.get('childPid') and ready.exists(): break
                    if first.poll() is not None:
                        stdout,stderr=first.communicate(timeout=5)
                        self.fail('First heavy worker exited before actual child readiness; receipt='+
                                  (path.read_text() if path.exists() else 'missing')+'; stderr='+stderr.decode(errors='replace'))
                    time.sleep(.05)
                else:
                    self.fail('Large child did not start; receipt='+
                              (path.read_text() if path.exists() else 'not yet created'))
                self.assertEqual(32*1024**3, state['admission']['aggregateCommitLimitBytes'])
                self.assertIsNone(first.poll(), 'First worker must still hold the slot before testing exclusion: '+path.read_text())
                second = subprocess.run(self.command(folder, 'second', 32768, 'raise AssertionError("must not launch")'), capture_output=True, timeout=45)
                self.assertEqual(1, second.returncode)
                rejected = json.loads((folder/'second.json').read_text())
                self.assertNotIn('childPid', rejected, 'First wrapper poll='+str(first.poll())+'; first receipt='+path.read_text())
                self.assertIn('holds the host slot', rejected['error'])
                release.write_text('release', encoding='utf-8')
                stdout, stderr = first.communicate(timeout=45)
                self.assertEqual(0, first.returncode, stderr.decode(errors='replace'))
                final = json.loads((folder/'first.json').read_text()); self.assertEqual(0x2200, final['kernel']['limitFlags'])
                self.assertEqual(0, final['kernel']['processCommitLimitBytes'])
            finally:
                if first.poll() is None:
                    subprocess.run(['taskkill', '/PID', str(first.pid), '/T', '/F'], capture_output=True); first.wait(timeout=10)

    def test_aggregate_refusal_and_orphan_cleanup_with_real_children(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output', prefix='large-job-bounds-') as tmp:
            folder = Path(tmp)
            allocation = 'import time,sys\ntry:\n a=bytearray(144*1024**2);time.sleep(2)\nexcept MemoryError:sys.exit(23)'
            code = 'import subprocess,sys,json;children=[subprocess.Popen([sys.executable,"-c",'+repr(allocation)+']) for _ in range(2)];codes=[p.wait() for p in children];print(json.dumps(codes));sys.exit(0 if all(c==0 for c in codes) else 1)'
            failed = subprocess.run(self.command(folder, 'aggregate', 256, code), capture_output=True, timeout=105)
            self.assertEqual(1, failed.returncode); self.assertIn(23, json.loads(failed.stdout.decode()))
            pidfile = folder/'orphan.pid'
            orphan = 'import time;time.sleep(60)'
            code = 'import subprocess,sys;from pathlib import Path;p=subprocess.Popen([sys.executable,"-c",'+repr(orphan)+']);Path('+repr(str(pidfile))+').write_text(str(p.pid))'
            result = subprocess.run(self.command(folder, 'orphan', 256, code), capture_output=True, timeout=105)
            self.assertEqual(0, result.returncode, result.stderr.decode(errors='replace'))
            pid = int(pidfile.read_text())
            for _ in range(20):
                if not self.alive(pid): break
                time.sleep(.05)
            self.assertFalse(self.alive(pid), 'A descendant must not outlive the expanded worker process')

    def test_impossible_reservation_rejects_before_child_or_job(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'test-output', prefix='large-job-admission-') as tmp:
            folder = Path(tmp)
            command = self.command(folder, 'impossible', 49152, 'raise AssertionError("must not start")')
            # Explicit reservations, not an assumption about this machine's free RAM.
            command[command.index('--reserve-host-mib')+1] = '65536'
            command[command.index('--reserve-other-mib')+1] = '65536'
            result = subprocess.run(command, capture_output=True, timeout=45)
            self.assertEqual(1, result.returncode)
            state = json.loads((folder/'impossible.json').read_text()); self.assertNotIn('childPid', state)
            self.assertNotIn('admission', state); self.assertIn('does not fit', state['error'])


if __name__ == '__main__': unittest.main()
