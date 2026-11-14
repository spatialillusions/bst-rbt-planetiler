"""Legacy LC observer must be an exact generated copy with adjacent policy."""
import hashlib
import json
import os
from contextlib import nullcontext
from pathlib import Path
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts'))
from lib.regional_native_support_v1 import publish, NAMES
from lib.regional_rbt_recipe_v1 import create


class RegionalNativeSupportTests(unittest.TestCase):
    def fixture(self, root):
        source = root / 'sources'
        source.mkdir()
        pins = []
        for name in NAMES:
            path = source / name
            raw = ('# unchanged resource: ' + name + '\n').encode()
            path.write_bytes(raw)
            pins.append(dict(path=str(path), size=len(raw), sha256=hashlib.sha256(raw).hexdigest()))
        return pins

    def test_exact_resources_are_adjacent_and_fresh(self):
        with nullcontext(tempfile.mkdtemp(dir=os.environ.get('RBT_NEW_NATIVE_SUPPORT_TEST_ROOT'))) as directory:
            root = Path(directory).resolve()
            sources = self.fixture(root)
            rows = publish(root / 'native-support', sources)
            self.assertEqual([Path(row['path']).name for row in rows], list(NAMES))
            for row in rows:
                self.assertEqual(Path(row['path']).read_bytes(), Path(row['source']['path']).read_bytes())
                self.assertNotEqual(Path(row['path']).stat().st_ino, Path(row['source']['path']).stat().st_ino)
            with self.assertRaises(ValueError):
                publish(root / 'native-support', sources)

    def test_source_drift_refuses_before_publication(self):
        with nullcontext(tempfile.mkdtemp(dir=os.environ.get('RBT_NEW_NATIVE_SUPPORT_TEST_ROOT'))) as directory:
            root = Path(directory).resolve()
            sources = self.fixture(root)
            Path(sources[1]['path']).write_bytes(b'changed policy')
            with self.assertRaises(ValueError):
                publish(root / 'native-support', sources)
            self.assertFalse((root / 'native-support').exists())
            with self.assertRaises(ValueError):
                publish(root / 'unresolved' / '..' / 'native-support', sources)

    def test_actual_recipe_uses_generated_observer_and_pins_originals(self):
        import os
        if os.environ.get('RBT_REGIONAL_MACHINE_CONFIG'):
            configuration = json.loads(Path(os.environ['RBT_REGIONAL_MACHINE_CONFIG']).read_text(encoding='utf-8'))
        else:
            from lib.regional_rbt_recipe_v1 import FAMILIES, SDK_SHA, OBSERVER_SHA, RECEIPT_POLICY_SHA, REGIONAL_LIMITS
            directory = Path(tempfile.mkdtemp()).resolve()
            def row(name,digest='1'*64):return dict(path=str(directory/name),size=1,sha256=digest)
            configuration = dict(schema='bst.rbt.regional-recipe-config/v1',abt_release='2.2.0',run_id='metadata-fixture',repository=str(ROOT),
                configuration_file=str(directory/'configuration.json'),tools={name:row(name+'.exe',SDK_SHA if name=='sdk' else '1'*64) for name in ('python','java','node','sdk')},
                profiles={name:row(name+'.jar') for name in FAMILIES},qualified_profiles={name:'1'*64 for name in FAMILIES},
                native_boundary_observer=row(NAMES[0],OBSERVER_SHA),native_receipt_policy=row(NAMES[1],RECEIPT_POLICY_SHA),
                prepared_auxiliary_baseline=row('baseline.json'),geometry_python=str(directory/'python.exe'),node_root_base=str(directory/'nodes'),
                generated_root_base=str(directory/'generated'),generated_owner_directory=str(directory),limits=REGIONAL_LIMITS,
                auxiliary={name:str(directory/(name+'.json')) for name in ('abt220-auxiliary-manifest','disdi-path','disdi-manifest','nga-places-path','nga-places-manifest','nga-places-index','hydrographic-path')},source_pins=[])
        contract = json.loads((ROOT / 'config/layer-contract.json').read_text(encoding='utf-8'))
        recipe = create(configuration, contract)
        support = recipe['native_support']
        path = Path(support['observer_path'])
        self.assertTrue(path.is_relative_to(Path(recipe['physical_generated_root'])))
        self.assertEqual(path.name, NAMES[0])
        command = next(step['argv'] for step in recipe['steps'] if step['id'] == 'rbt-landcover-generate')
        self.assertIn('-Drbt.native_boundary_observer_path=' + support['observer_path'], command)
        for source in support['sources']:
            self.assertIn(source, recipe['pins'])


if __name__ == '__main__':
    unittest.main()
