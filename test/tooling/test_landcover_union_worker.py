"""Protocol/resource-boundary controls against the actual native worker process."""
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import unittest
import uuid

ROOT = Path(__file__).resolve().parents[2]


@unittest.skipUnless(os.name == 'nt' and (ROOT / '.tools/geo/python.exe').is_file(), 'Requires pinned Windows native environment')
class LandcoverUnionWorkerTests(unittest.TestCase):
    def run_invalid(self, payload, expected):
        directory = ROOT / 'test-output/tests/native-landcover-protocol' / str(uuid.uuid4())
        directory.mkdir(parents=True)
        with (directory / 'stderr.log').open('wb') as errors:
            process = subprocess.Popen([sys.executable, str(ROOT / 'scripts/landcover-union-worker.py'),
                                        '--maximum-vertices', '10', '--receipt', str(directory / 'worker.json')],
                                       cwd=ROOT, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=errors,
                                       creationflags=subprocess.CREATE_NO_WINDOW)
            try:
                header = process.stdout.read(4)
                self.assertEqual(4, len(header))
                greeting = json.loads(process.stdout.read(struct.unpack('>I', header)[0]))
                self.assertEqual('running', greeting['status'])
                process.stdin.write(payload)
                process.stdin.close()
                self.assertEqual(b'', process.stdout.read(4))
                self.assertNotEqual(0, process.wait(timeout=10))
                terminal = json.loads((directory / 'worker.json').read_text(encoding='utf-8'))
                self.assertEqual('failed', terminal['status'])
                self.assertIn(expected, terminal['error'])
                self.assertEqual(0, terminal['calls'])
                self.assertEqual(2 * 1024**3, terminal['processMemoryLimitBytes'])
            finally:
                if process.poll() is None:
                    process.kill()
                    process.wait(timeout=10)
                process.stdout.close()
                if not process.stdin.closed:
                    process.stdin.close()

    def test_oversized_frame_is_rejected_before_reading_or_allocating_its_payload(self):
        self.run_invalid(struct.pack('>II', 1, 64 * 1024**2 + 1), 'byte budget')

    def test_truncated_payload_cannot_be_treated_as_a_complete_request(self):
        self.run_invalid(struct.pack('>II', 1, 100) + b'abc', 'Truncated')

    def test_excess_geometry_count_cannot_allocate_an_unbounded_pointer_array(self):
        self.run_invalid(struct.pack('>I', 2**31), 'record budget')


if __name__ == '__main__':
    unittest.main()
