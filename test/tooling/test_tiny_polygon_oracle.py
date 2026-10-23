"""Frozen baselines must be protected; installed original-code oracles can replay them."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
GENERATOR = ROOT / 'scripts/generate-tiny-polygon-controls.py'
GOLDEN = ROOT / 'src/test/resources/fixtures/tiny-polygon-original-kernel.json.gz'
ORACLE = ROOT / 'test-output/oracles/tiny-polygon-v2/oracle.json'


class TinyPolygonOracleTests(unittest.TestCase):
    def test_generator_cannot_overwrite_committed_fixtures(self):
        before = hashlib.sha256(GOLDEN.read_bytes()).hexdigest()
        result = subprocess.run([sys.executable, GENERATOR, '--output', GOLDEN], cwd=ROOT,
                                capture_output=True, text=True, timeout=10)
        self.assertNotEqual(0, result.returncode)
        self.assertIn('committed fixtures are never overwritten', result.stderr)
        self.assertEqual(before, hashlib.sha256(GOLDEN.read_bytes()).hexdigest())

    @unittest.skipUnless(ORACLE.is_file(), 'Optional original-code executable is not installed; frozen Java controls remain offline')
    def test_installed_original_cpp_oracle_recreates_the_complete_baseline(self):
        with tempfile.TemporaryDirectory(prefix='tiny-oracle-replay-', dir=ROOT / 'test-output') as temporary:
            directory = Path(temporary).resolve()
            self.assertTrue(directory.is_relative_to((ROOT / 'test-output').resolve()))
            output = directory / 'controls.json.gz'
            result = subprocess.run([sys.executable, GENERATOR, '--oracle-directory', ORACLE.parent, '--output', output],
                                    cwd=ROOT, capture_output=True, text=True, timeout=40)
            self.assertEqual(0, result.returncode, result.stderr)
            self.assertEqual(GOLDEN.read_bytes(), output.read_bytes())
            metadata = json.loads(output.with_suffix('.metadata.json').read_text(encoding='utf-8'))
            self.assertEqual(280, metadata['caseCount'])
            self.assertEqual(24, metadata['literalBoundaryCases'])
            self.assertEqual(256, metadata['stressCases'])


if __name__ == '__main__':
    unittest.main()
