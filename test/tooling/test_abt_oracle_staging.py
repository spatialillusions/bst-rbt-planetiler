import copy
import importlib.util
import json
from pathlib import Path
import shutil
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('oracle_staging', ROOT/'scripts/stage-abt-oracle.py')
staging = importlib.util.module_from_spec(spec)
spec.loader.exec_module(staging)
MANIFEST = ROOT/'config/abt-oracle-fixtures.json'
CASE = 'landcover-duplicate-edges'


class OracleStagingTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix='oracle-staging-', dir=ROOT/'test-output')
        self.root = Path(self.temporary.name).resolve()
        self.assertTrue(self.root.is_relative_to((ROOT/'test-output').resolve()))
        self.manifest = json.loads(MANIFEST.read_text(encoding='utf-8'))

    def tearDown(self):
        self.assertTrue(self.root.resolve().is_relative_to((ROOT/'test-output').resolve()))
        self.temporary.cleanup()

    def custom(self, value):
        path = self.root/'manifest.json'
        path.write_text(json.dumps(value), encoding='utf-8')
        return path

    def stage(self, output=None, manifest=MANIFEST):
        return staging.stage(manifest, CASE, output or self.root/'staged', 1024**2, 0)

    def test_real_raw_fixture_is_identical_and_verification_survives_relocation(self):
        result = self.stage()
        self.assertEqual('verified-staged-inputs-only', result['status'])
        self.assertFalse(result['executionPerformed'])
        self.assertFalse(result['parityAccepted'])
        item = self.manifest['cases'][0]['inputs'][0]
        self.assertEqual((ROOT/item['source']).read_bytes(), (self.root/'staged'/item['staged']).read_bytes())
        shutil.copytree(self.root/'staged', self.root/'relocated')
        self.assertEqual(result, staging.verify(MANIFEST, CASE, self.root/'relocated'))

    def test_changed_pbf_bytes_and_claimed_execution_are_rejected(self):
        self.stage()
        target = self.root/'staged'/self.manifest['cases'][0]['inputs'][0]['staged']
        raw = target.read_bytes()
        target.write_bytes(bytes([raw[0] ^ 1])+raw[1:])
        with self.assertRaisesRegex(ValueError, 'Staged input drift'):
            staging.verify(MANIFEST, CASE, self.root/'staged')
        target.write_bytes(raw)
        receipt = self.root/'staged/receipt.json'
        value = json.loads(receipt.read_text())
        value['executionPerformed'] = True
        receipt.write_text(json.dumps(value))
        with self.assertRaisesRegex(ValueError, 'receipt'):
            staging.verify(MANIFEST, CASE, self.root/'staged')

    def test_new_upstream_revision_cannot_reuse_old_input_receipt(self):
        self.stage()
        changed = copy.deepcopy(self.manifest)
        changed['upstream']['abtCommit'] = 'a'*40
        with self.assertRaisesRegex(ValueError, 'receipt'):
            staging.verify(self.custom(changed), CASE, self.root/'staged')

    def test_invalid_contracts_and_escaping_paths_fail_before_output_creation(self):
        for section, key, value in [('input', 'source', '../outside.pbf'), ('input', 'staged', 'inputs/../../outside.osm.pbf'), ('input', 'staged', 'C:/outside.osm.pbf'), ('input', 'bytes', True), ('upstream', 'abtCommit', 'main')]:
            with self.subTest(section=section, key=key, value=value):
                changed = copy.deepcopy(self.manifest)
                item = changed['cases'][0]['inputs'][0] if section == 'input' else changed['upstream']
                item[key] = value
                with self.assertRaises(ValueError):
                    self.stage(manifest=self.custom(changed))
                self.assertFalse((self.root/'staged').exists())
        changed = copy.deepcopy(self.manifest)
        changed['cases'].append(copy.deepcopy(changed['cases'][0]))
        with self.assertRaisesRegex(ValueError, 'duplicate'):
            self.stage(manifest=self.custom(changed))

    def test_budget_original_drift_and_existing_outputs_are_rejected(self):
        with self.assertRaisesRegex(ValueError, 'budget'):
            staging.stage(MANIFEST, CASE, self.root/'staged', 1, 0)
        changed = copy.deepcopy(self.manifest)
        changed['cases'][0]['inputs'][0]['sha256'] = '0'*64
        with self.assertRaisesRegex(ValueError, 'Original fixture drift'):
            self.stage(manifest=self.custom(changed))
        self.stage()
        before = (self.root/'staged/receipt.json').read_bytes()
        with self.assertRaisesRegex(ValueError, 'fresh'):
            self.stage()
        self.assertEqual(before, (self.root/'staged/receipt.json').read_bytes())

    def test_failed_copy_retains_a_failed_receipt_and_cannot_verify(self):
        with self.assertRaisesRegex(RuntimeError, 'guard crossed'):
            staging.stage(MANIFEST, CASE, self.root/'staged', 1024**2, 2**70)
        self.assertEqual('failed', json.loads((self.root/'staged/receipt.json').read_text())['status'])
        with self.assertRaises(ValueError):
            staging.verify(MANIFEST, CASE, self.root/'staged')


if __name__ == '__main__':
    unittest.main()
