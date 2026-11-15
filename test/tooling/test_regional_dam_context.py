"""Regional dam preparation binds to its selected source and owned context."""
import importlib.util
from contextlib import closing
import json
import os
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts'))
from lib import regional_rbt_recipe_v1 as recipe
import test_routine_archive_v1 as routine

spec = importlib.util.spec_from_file_location('regional_dam_leaf', ROOT / 'scripts/regional-rbt-v2.py')
leaf = importlib.util.module_from_spec(spec)
spec.loader.exec_module(leaf)


class RegionalDamContextTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name).resolve()
        previous = Path.cwd()
        self.addCleanup(os.chdir, previous)
        os.chdir(self.root)
        self.configuration = dict(schema='bst.rbt.regional-recipe-config/v1', auxiliary={},
                                  profiles={'core': {'sha256': 'a' * 64}})

    def context(self, folder=None):
        path = (folder or self.root) / 'region-dam/context.sqlite'
        path.parent.mkdir(parents=True)
        with closing(sqlite3.connect(path)) as database:
            database.execute('CREATE TABLE fixture (id INTEGER)')
            database.commit()
        receipt = dict(status='complete', kind='dam-target-envelopes-v1',
                       sha256=leaf.hashed(path)['sha256'], bytes=path.stat().st_size,
                       identity={'sourceSha256': 'b' * 64})
        Path(str(path) + '.source.json').write_text(json.dumps(receipt))
        self.configuration['auxiliary']['dam-context'] = str(path)
        journal = Path(str(path) + '.source-geometry.jsonl')
        summary = Path(str(path) + '.source-geometry.json')
        journal.write_text('')
        summary.write_text('{}')
        return path, receipt, dict(journal={'path': str(journal)}, summary={'path': str(summary)})

    def test_regional_recipe_passes_optional_index_to_core_only(self):
        configuration = routine.RoutineArchiveTests().configuration(self.root)
        contract = json.loads((ROOT / 'config/layer-contract.json').read_text())
        result = recipe.create(configuration, contract)
        self.assertFalse(any(argument.startswith('--dam-context=')
                             for step in result['steps'] for argument in step['argv']))
        configuration['auxiliary']['dam-context'] = str(self.root / 'region-dam/context.sqlite')
        result = recipe.create(configuration, contract)
        selected = [step['id'] for step in result['steps']
                    if '--dam-context=' + configuration['auxiliary']['dam-context'] in step['argv']]
        self.assertEqual(['rbt-core-generate'], selected)
        configuration['auxiliary']['dam-context'] = ''
        with self.assertRaisesRegex(ValueError, 'auxiliary paths'):
            recipe.create(configuration, contract)

    def test_legacy_region_without_index_is_unchanged(self):
        self.assertEqual([], leaf.dam_source_bindings(self.configuration, 'b' * 64))

    def test_regional_index_and_geometry_evidence_are_all_bound(self):
        path, receipt, geometry = self.context()
        with patch.object(leaf, 'verify_dam_source_geometry', return_value=geometry) as verify:
            result = leaf.dam_source_bindings(self.configuration, 'b' * 64)
        self.assertEqual(4, len(result))
        self.assertEqual(str(path), result[0]['path'])
        verify.assert_called_once_with(receipt, path, 'a' * 64)

    def test_whole_planet_hash_cannot_substitute_for_regional_source(self):
        self.context()
        with patch.object(leaf, 'verify_dam_source_geometry') as verify:
            with self.assertRaisesRegex(ValueError, 'actual OSM source'):
                leaf.dam_source_bindings(self.configuration, 'c' * 64)
            verify.assert_not_called()

    def test_unowned_regional_index_is_rejected(self):
        owned = self.root / 'owned'
        owned.mkdir()
        self.context()
        os.chdir(owned)
        with self.assertRaisesRegex(ValueError, 'outside this fresh processing context'):
            leaf.dam_source_bindings(self.configuration, 'b' * 64)

    def test_global_context_remains_bound_to_fresh_preparation(self):
        self.configuration['schema'] = 'bst.rbt.planet-recipe-config/v1'
        path, receipt, geometry = self.context()
        prepared = self.root / 'fresh.json'
        prepared.write_text(json.dumps({'context': str(self.root)}))
        self.configuration['fresh_preparation'] = {'path': str(prepared)}
        with patch.object(leaf, 'verify_dam_source_geometry', return_value=geometry):
            self.assertEqual(4, len(leaf.dam_source_bindings(self.configuration, 'b' * 64)))
        other = self.root / 'other'
        other.mkdir()
        prepared.write_text(json.dumps({'context': str(other)}))
        with self.assertRaisesRegex(ValueError, 'outside this fresh processing context'):
            leaf.dam_source_bindings(self.configuration, 'b' * 64)


if __name__ == '__main__':
    unittest.main()
