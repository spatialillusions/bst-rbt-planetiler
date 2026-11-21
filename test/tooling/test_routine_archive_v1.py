"""Routine planning and archive identities through maintained producer entrypoints."""
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'scripts'))
from lib import regional_rbt_recipe_v1 as recipe
from lib.rbt_scope_v1 import REGIONAL_LIMITS
spec=importlib.util.spec_from_file_location('routine_leaf',ROOT/'scripts/regional-rbt-v2.py')
leaf=importlib.util.module_from_spec(spec);spec.loader.exec_module(leaf)


class RoutineArchiveTests(unittest.TestCase):
    @unittest.skipUnless(os.name=='nt','Windows identity-bound finalization')
    def test_routine_bound_file_reuses_qualified_digest_under_write_exclusion(self):
        with tempfile.TemporaryDirectory() as directory:
            source=Path(directory)/'prepared.gpkg';source.write_bytes(b'qualified fixture')
            original=leaf.hashed(source)
            with patch.object(leaf,'hashed',side_effect=AssertionError('duplicate payload pass')):
                self.assertEqual(leaf.verify_bound_file(original,'routine'),original)
            with source.open('r+b'):
                with self.assertRaises(OSError):leaf.verify_bound_file(original,'routine')
            source.write_bytes(b'changed')
            with self.assertRaisesRegex(ValueError,'identity changed'):leaf.verify_bound_file(original,'routine')
            content={key:original[key] for key in ('path','size','sha256')}
            with patch.object(leaf,'hashed',return_value=original) as full:
                leaf.verify_bound_file(content,'routine');full.assert_called_once_with(str(source.resolve()))

    @unittest.skipUnless(os.name=='nt','Windows write-exclusion source lease')
    def test_routine_global_binding_holds_source_write_exclusion(self):
        with tempfile.TemporaryDirectory() as directory:
            source=Path(directory)/'planet.osm.pbf';source.write_bytes(b'qualified raw fixture')
            args=SimpleNamespace(planet_pbf=str(source),verification_mode='routine')
            def admitted(arguments,inherit_parent=False):
                self.assertTrue(inherit_parent)
                with self.assertRaises(OSError):source.write_bytes(b'changed')
                return dict(status='tiny fixture')
            with patch.object(leaf,'_binding',side_effect=admitted):
                self.assertEqual(leaf.binding(args),dict(status='tiny fixture'))
            with source.open('r+b'),patch.object(leaf,'_binding') as numerical:
                with self.assertRaises(OSError):leaf.binding(args)
                numerical.assert_not_called()
            args.verification_mode='deep'
            with patch.object(leaf,'_binding',return_value={}) as numerical:
                leaf.binding(args);numerical.assert_called_once_with(args)

    def test_parent_receipt_requires_full_parse_and_exact_current_identity(self):
        import hashlib
        with tempfile.TemporaryDirectory() as directory:
            source=Path(directory)/'planet.osm.pbf';source.write_bytes(b'qualified raw fixture')
            sha=hashlib.sha256(source.read_bytes()).hexdigest();info=source.stat()
            proof=Path(directory)/'source.json'
            receipt=dict(status='verified-planet-source',validation=dict(full_parse=True),sha256=sha,path=str(source),size=info.st_size,
                source_stamp=dict(device=info.st_dev,inode=info.st_ino,size=info.st_size,mtime_ns=info.st_mtime_ns))
            def configuration():
                proof.write_text(json.dumps(receipt));return dict(parent_planet_receipt=leaf.hashed(proof))
            leaf.parent_planet(configuration(),source,sha)
            receipt['validation']['full_parse']=False
            with self.assertRaisesRegex(ValueError,'fully verified'):leaf.parent_planet(configuration(),source,sha)
            receipt['validation']['full_parse']=True;source.write_bytes(b'replacement')
            with self.assertRaisesRegex(ValueError,'identity changed'):leaf.parent_planet(configuration(),source,sha)

    def test_source_binding_versions_preserve_legacy_and_new_global_scope(self):
        for schema in ('bst.rbt.planet-source-bindings/v1','bst.rbt.planet-source-bindings/v2'):
            self.assertEqual(leaf.leaf_scope({'schema':schema}),'planet')
        self.assertEqual(leaf.leaf_scope({'schema':'bst.rbt.regional-source-bindings/v1'}),'regional')
        with self.assertRaises(ValueError):leaf.leaf_scope({'schema':'bst.rbt.planet-source-bindings/v3'})

    def test_bounded_heap_and_native_worker_options_reach_all_families(self):
        with tempfile.TemporaryDirectory() as directory:
            config = self.configuration(Path(directory))
            config.update(heap_mib=4096, geometry_native_workers=1)
            contract = json.loads((ROOT/'config/layer-contract.json').read_text())
            result = recipe.create(config, contract)
            generated = [step for step in result['steps'] if step['id'].endswith('-generate')]
            self.assertEqual(len(generated), 4)
            for step in generated:
                self.assertIn('-Xmx4096m', step['argv'])
                self.assertIn('--geometry-native-workers=1', step['argv'])
            self.assertEqual(result['verification_mode'], 'routine')

    def test_invalid_heap_and_native_worker_options_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            contract = json.loads((ROOT/'config/layer-contract.json').read_text())
            cases = [('heap_mib', True), ('heap_mib', 0),
                     ('heap_mib', REGIONAL_LIMITS['memory_mib']),
                     ('geometry_native_workers', False), ('geometry_native_workers', 0),
                     ('geometry_native_workers', 9)]
            for key, value in cases:
                with self.subTest(key=key, value=value):
                    config = self.configuration(Path(directory))
                    config[key] = value
                    with self.assertRaises(ValueError):
                        recipe.create(config, contract)

    def test_landcover_worker_caps_apply_only_to_landcover_generation(self):
        with tempfile.TemporaryDirectory() as directory:
            config = self.configuration(Path(directory))
            config.update(worker_threads=16, heap_mib=20480)
            contract = json.loads((ROOT / 'config/layer-contract.json').read_text())
            baseline = recipe.create(config, contract)
            config.update(landcover_join_threads=8, landcover_native_workers=4)
            tuned = recipe.create(config, contract)
            for before, after in zip(baseline['steps'], tuned['steps'], strict=True):
                with self.subTest(step=after['id']):
                    if after['id'] == 'rbt-landcover-generate':
                        expected = before['argv'].copy()
                        expected[expected.index('--join-threads=4')] = '--join-threads=8'
                        expected[expected.index('--geometry-native-workers=2')] = '--geometry-native-workers=4'
                        self.assertEqual(after, dict(before, argv=expected))
                    else:
                        self.assertEqual(after, before)
            config['worker_threads'] = 2
            limited = recipe.create(config, contract)
            landcover = next(s for s in limited['steps'] if s['id'] == 'rbt-landcover-generate')
            self.assertIn('--join-threads=2', landcover['argv'])
            for changes in (dict(landcover_join_threads=True), dict(landcover_join_threads=65),
                            dict(landcover_native_workers=0), dict(heap_mib=24576)):
                with self.subTest(changes=changes), self.assertRaises(ValueError):
                    recipe.create(dict(config, **changes), contract)

    def test_optional_connectivity_is_core_only_legacy_omission_and_profile_support(self):
        import zipfile
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory); config=self.configuration(root)
            contract=json.loads((ROOT/'config/layer-contract.json').read_text())
            for workers in (1,4):
                config['worker_threads']=workers
                result=recipe.create(config,contract)
                for step in result['steps']:
                    self.assertFalse(any(arg.startswith('--water-connectivity-threads=') for arg in step['argv']))
            config['worker_threads']=8
            for invalid in (0,65,True,9,None):
                config['water_connectivity_threads']=invalid
                with self.subTest(invalid=invalid),self.assertRaises(ValueError): recipe.create(config,contract)
            config['water_connectivity_threads']=8
            with self.assertRaisesRegex(ValueError,'does not support'):recipe.create(config,contract)
            core=Path(config['profiles']['core']['path'])
            with zipfile.ZipFile(core,'w') as jar:jar.writestr('org/releasablebasemaptiles/rbt/RbtMain.class',b'old class')
            with self.assertRaisesRegex(ValueError,'does not support'):recipe.create(config,contract)
            with zipfile.ZipFile(core,'w') as jar:jar.writestr('org/releasablebasemaptiles/rbt/RbtMain.class',b'water_connectivity_threads')
            for value in (1,8):
                config['water_connectivity_threads']=value
                result=recipe.create(config,contract)
                for step in result['steps']:
                    overrides=[arg for arg in step['argv'] if arg.startswith('--water-connectivity-threads=')]
                    self.assertEqual(overrides,['--water-connectivity-threads='+str(value)] if step['id']=='rbt-core-generate' else [])
                argv=next(step['argv'] for step in result['steps'] if step['id']=='rbt-core-generate')
                self.assertIn('--water-union-threads=4',argv)
            # Exercise the maintained plan CLI, not a separate recipe generator.
            config['processing_backend']='java';config['recipe_file']=str(root/'producer-recipe.json')
            source=root/'config.json';source.write_text(json.dumps(config))
            subprocess.run([sys.executable,'-B',str(ROOT/'scripts/regional-rbt-v2.py'),'plan','--configuration',str(source),'--output',config['recipe_file']],check=True,capture_output=True)
            generated=json.loads(Path(config['recipe_file']).read_text())
            self.assertIn('--water-connectivity-threads=8',next(step['argv'] for step in generated['steps'] if step['id']=='rbt-core-generate'))

    def configuration(self,root):
        def pin(name,sha='a'*64):return dict(path=str(root/name),size=10,sha256=sha)
        profiles={name:pin(name+'.jar') for name in recipe.FAMILIES}
        return dict(schema='bst.rbt.regional-recipe-config/v1',abt_release='2.2.0',run_id='routine-fixture',
            repository=str(ROOT),configuration_file=str(root/'config.json'),
            node_root_base=str(root/'nodes'),generated_owner_directory=str(root/'generated'),generated_root_base=str(root/'generated'),
            geometry_python=sys.executable,worker_threads=2,
            tools={**{name:pin(name) for name in ('python','java','node')},'sdk':pin('sdk.jar',recipe.SDK_SHA)},
            profiles=profiles,qualified_profiles={name:row['sha256'] for name,row in profiles.items()},
            native_boundary_observer=pin('observer.py',recipe.OBSERVER_SHA),native_receipt_policy=pin('policy.py',recipe.RECEIPT_POLICY_SHA),
            prepared_auxiliary_baseline=pin('baseline.json'),source_pins=[],limits=dict(REGIONAL_LIMITS),
            auxiliary={key:str(root/key) for key in ('disdi-path','disdi-manifest','nga-places-path','nga-places-manifest','nga-places-index','hydrographic-path','abt220-auxiliary-manifest')})

    def test_default_and_explicit_deep_plan_from_normal_cli(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory);config=self.configuration(root)
            for mode in ('routine','deep'):
                if mode=='deep':config['verification_mode']=mode
                source=root/'config.json';source.write_text(json.dumps(config))
                output=root/(mode+'.json')
                subprocess.run([sys.executable,'-B',str(ROOT/'scripts/regional-rbt-v2.py'),'plan','--configuration',str(source),'--output',str(output)],check=True,capture_output=True)
                result=json.loads(output.read_text())
                self.assertEqual(result['verification_mode'],mode)
                self.assertEqual(len(result['steps']),19)
                for step in result['steps']:
                    if step['id'].endswith('-qa'):
                        self.assertEqual(step['argv'][step['argv'].index('--mode')+1],mode)
                    if step['id'].endswith('-generate'):
                        self.assertIn('-XX:ActiveProcessorCount=2',step['argv'])
                self.assertEqual(len(result['outputs']),1 if mode=='routine' else 2)

    def test_invalid_mode_and_legacy_default(self):
        self.assertEqual(leaf.verification_mode({}),'deep')
        with tempfile.TemporaryDirectory() as directory:
            config=self.configuration(Path(directory));config['verification_mode']='partial'
            contract=json.loads((ROOT/'config/layer-contract.json').read_text())
            with self.assertRaises(ValueError):recipe.create(config,contract)

    def test_routine_identity_avoids_archive_hash_and_rejects_coverage_substitution(self):
        with tempfile.TemporaryDirectory() as directory:
            archive=Path(directory)/'output.mbtiles';archive.write_bytes(b'fixture')
            with patch.object(leaf,'hashed',side_effect=AssertionError('Full archive hash')):
                self.assertEqual(leaf.archive_identity(archive,{'verification_mode':'routine'}),leaf.stamp(archive))
            report=Path(directory)/'qa.json'
            report.write_text(json.dumps(dict(status='pass',errors=0,archiveBytes=archive.stat().st_size,layers={},verificationMode='deep')))
            with self.assertRaises(ValueError):leaf.qa(report,archive,[],mode='routine')


if __name__=='__main__':unittest.main()
