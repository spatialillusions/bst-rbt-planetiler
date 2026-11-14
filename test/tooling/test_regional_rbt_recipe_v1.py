"""New regional command/input contract checks; no producer or old cohort runs."""
import copy
import importlib.util
import json
import os
from pathlib import Path
import sys
import unittest
from lib.prepared_auxiliary_inputs_v1 import describe as describe_prepared

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from lib.regional_rbt_recipe_v1 import create, layer_owners, SELECTED, SDK_SHA, GIB, OBSERVER_SHA, RECEIPT_POLICY_SHA

spec = importlib.util.spec_from_file_location('regional_leaf', ROOT/'scripts/regional-rbt-v1.py')
leaf = importlib.util.module_from_spec(spec); spec.loader.exec_module(leaf)


def configuration():
    def pin(name, sha='a'*64):
        return dict(path=str(ROOT/name), size=10, sha256=sha)
    return dict(schema='bst.rbt.regional-recipe-config/v1', run_id='stockholm-new-run',
        configuration_file=str(ROOT/'config/fresh-regional-example.json'), repository=str(ROOT),
        node_root_base=str(Path(os.environ['RBT_NEW_REGIONAL_TEST_ROOT'])/'nodes'),
        generated_root_base=str(Path(os.environ['RBT_NEW_REGIONAL_TEST_ROOT'])/'generated'),
        geometry_python=str(ROOT/'.tools/geo/python.exe'),
        tools={**{name: pin(name) for name in ('python', 'java', 'node')}, 'sdk': pin('sdk.jar', SDK_SHA)},
        profiles={name: pin(name+'.jar', digest) for name, digest in SELECTED.items()},
        source_pins=[pin('scripts/regional-rbt-v1.py')],
        native_boundary_observer=pin('scripts/lib/native_receipt_publication_worker.py', OBSERVER_SHA),
        native_receipt_policy=pin('scripts/lib/native_receipt_policy.py', RECEIPT_POLICY_SHA),
        prepared_auxiliary_baseline=pin('prepared-baseline.json'),
        auxiliary={key: str(ROOT/'test-data'/key) for key in ('disdi-path', 'disdi-manifest',
            'nga-places-path', 'nga-places-manifest', 'nga-places-index', 'hydrographic-path')},
        limits=dict(data_bytes=80*GIB, generated_bytes=72*GIB, node_bytes=64*GIB, maximum_output_bytes=8*GIB, memory_mib=32768))


class RegionalRecipeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.contract = json.loads((ROOT/'config/layer-contract.json').read_text(encoding='utf-8'))

    def test_complete_disjoint_contract_and_source_roles(self):
        result = create(configuration(), self.contract)
        layers = sum(result['family_layers'].values(), [])
        self.assertEqual(len(layers), 59)
        self.assertEqual(set(layers), {row['id'] for row in self.contract['layers']})
        generated = [step for step in result['steps'] if step['id'].endswith('-generate')]
        self.assertEqual(len(generated), 4)
        self.assertEqual(sum('--buildings-mode=raw' in step['argv'] for step in generated), 1)
        for step in generated:
            self.assertIn('--osm-path={regional_pbf}', step['argv'])
            self.assertIn('--bounds={region_bounds}', step['argv'])
            self.assertNotIn('--reuse-featuredb=true', step['argv'])

    def test_each_selected_family_is_guarded_and_qa_precedes_merge(self):
        result = create(configuration(), self.contract)
        steps = {step['id']: step for step in result['steps']}
        order = list(steps)
        for family, digest in SELECTED.items():
            self.assertIn('-Drbt.profile.sha256='+digest, steps['rbt-'+family+'-generate']['argv'])
            self.assertLess(order.index('rbt-'+family+'-qa'), order.index('rbt-'+family+'-audit'))
            self.assertLess(order.index('rbt-'+family+'-audit'), order.index('rbt-prepare-merge'))
        self.assertEqual(order[-1], 'rbt-publish')
        self.assertLess(order.index('rbt-finish'), order.index('rbt-publish'))
        self.assertTrue(all(step['cwd']=='{planetiler_context}' for step in result['steps']))
        self.assertTrue(all('{run_dir}' in path for path in result['outputs']))

    def test_rejects_profile_sdk_and_unreconciled_resource_changes(self):
        for mutate in (lambda c: c['profiles']['landcover'].update(sha256='b'*64),
                       lambda c: c['tools']['sdk'].update(sha256='b'*64),
                       lambda c: c['limits'].update(node_bytes=100*GIB)):
            config = configuration(); mutate(config)
            with self.assertRaises(ValueError):
                create(config, self.contract)

    def test_legacy_building_shared_store_profile_is_rejected(self):
        config = configuration()
        config['profiles']['buildings']['sha256'] = 'de890d0a1863816a3d999c6f08b4e440efc1fb8aa40bd9bef452ad6b86163715'
        with self.assertRaisesRegex(ValueError, 'Family profile selection'):
            create(config, self.contract)

    def test_building_physical_root_fix_reaches_generation_qa_and_audit(self):
        config = configuration()
        digest = SELECTED['buildings']
        config['profiles']['buildings']['sha256'] = digest
        recipe = create(config, self.contract)
        steps = {step['id']: step['argv'] for step in recipe['steps']}
        profile = config['profiles']['buildings']['path']
        generate = steps['rbt-buildings-generate']
        qa = steps['rbt-buildings-qa']
        audit = steps['rbt-buildings-audit']
        self.assertIn('-Drbt.profile.sha256='+digest, generate)
        self.assertIn('-Drbt.native_identity_binding_sha256='+digest, generate)
        self.assertEqual(generate[generate.index('-cp')+1].split(';')[0], profile)
        self.assertIn('-Drbt.profile.sha256='+digest, qa)
        self.assertEqual(qa[qa.index('-cp')+1].split(';')[0], profile)
        self.assertEqual(audit[audit.index('--profile')+1], profile)
        self.assertEqual(audit[audit.index('--profile-sha256')+1], digest)
        self.assertIn('--bounds={region_bounds}', generate)
        self.assertIn('--buildings-mode=raw', generate)
        self.assertIn('--building-selection-file={run_dir}/overture-region-selection.json',generate)
        self.assertFalse(any('prepare-overture-region.py' in arg or 'build-building-shards.py' in arg or 'prepare-overture-inputs.py' in arg for step in recipe['steps'] for arg in step['argv']))
        self.assertEqual({row['sha256'] for row in recipe['pins'] if row['path']==profile}, {digest})

    def test_duplicate_missing_and_changed_layer_contracts_refuse(self):
        for layers in (self.contract['layers'][:-1],
                       self.contract['layers'][:-1]+[self.contract['layers'][0]]):
            contract = copy.deepcopy(self.contract); contract['layers'] = layers
            with self.assertRaises(ValueError):
                layer_owners(contract)

    def test_fresh_run_and_dependency_identity_refuse_ambiguity(self):
        for value in ('../old-run', 'stockholm/../../world', ''):
            config = configuration(); config['run_id'] = value
            with self.assertRaises(ValueError):
                create(config, self.contract)
        config = configuration()
        config['source_pins'].append(dict(config['tools']['java'], sha256='b'*64))
        with self.assertRaises(ValueError):
            create(config, self.contract)

    def test_scope_rejects_world_dateline_and_nonfinite_bounds(self):
        self.assertEqual(leaf.bounds('17.98,59.29,18.18,59.39'), [17.98,59.29,18.18,59.39])
        self.assertEqual(leaf.bounds('9.9,54.9,25.1,69.1'),[9.9,54.9,25.1,69.1])
        for value in ('-180,-85,180,85', '179,0,-179,1', '0,0,NaN,1', '1,2,3'):
            with self.assertRaises(ValueError):
                leaf.bounds(value)

    def test_actual_jvm_uri_origin_requires_one_selected_jar(self):
        root = Path(os.environ['RBT_NEW_REGIONAL_TEST_ROOT'])
        profile = root/'space dir/profile.jar'; profile.parent.mkdir()
        profile.write_bytes(b'new transport fixture')
        log = root/'class-load.log'
        classname = 'org.releasablebasemaptiles.rbt.RbtMain'
        line = '[0.1s][info][class,load] '+classname+' source: '+profile.as_uri()+'\n'
        log.write_text(line, encoding='utf-8')
        leaf.loaded_from(log, classname, profile)
        with self.assertRaises(ValueError):
            leaf.loaded_from(log, classname, root/'other.jar')
        log.write_text(line+line, encoding='utf-8')
        with self.assertRaises(ValueError):
            leaf.loaded_from(log, classname, profile)

    def test_required_native_bindings_use_exact_selected_producer(self):
        recipe = create(configuration(), self.contract)
        for family, digest in SELECTED.items():
            command = next(step['argv'] for step in recipe['steps'] if step['id']=='rbt-'+family+'-generate')
            root = next(value.split('=',1)[1] for value in command if value.startswith('-Drbt.native_identity_root='))
            self.assertTrue(Path(root).is_absolute())
            self.assertTrue(root.endswith('/'+family+'/native-receipts'))
            self.assertIn('-Drbt.native_identity_binding_sha256='+digest, command)

    def test_retained_lc_winners_and_complete_receipts_are_enabled(self):
        recipe = create(configuration(), self.contract)
        command = next(step['argv'] for step in recipe['steps'] if step['id']=='rbt-landcover-generate')
        for value in ('-Drbt.lc_omit_source_rtree_v1=true',
                      '-Drbt.lc_reuse_mutation_statements_v1=true',
                      '-Drbt.native_receipt_publication_batch_v1=true',
                      '-Drbt.native_boundary_accounting_v1=false',
                      '-Drbt.tile_failure_overlay_sha256='+SELECTED['landcover']):
            self.assertIn(value, command)
        self.assertIn('-Drbt.native_boundary_observer_sha256='+OBSERVER_SHA, command)

    def test_legacy_generated_namespace_and_publication_are_distinct(self):
        config = configuration(); recipe = create(config, self.contract)
        self.assertEqual(len(recipe['steps']), 19)
        self.assertEqual(recipe['steps'][0]['id'], 'rbt-context-bind')
        self.assertTrue(Path(recipe['physical_generated_root']).is_relative_to((ROOT/'test-output').resolve()))
        for step in recipe['steps']:
            for value in step['argv']:
                if value.startswith(('--output=', '--geometry-repair-directory=')):
                    self.assertTrue(Path(value.split('=',1)[1]).is_relative_to(Path(recipe['physical_generated_root'])))
        self.assertEqual(recipe['outputs'], ['{run_dir}/rbt/output.mbtiles', '{run_dir}/rbt/result.json'])
        self.assertEqual(recipe['limits']['data_bytes']-recipe['limits']['generated_bytes'], 8*GIB)

    def test_observer_and_policy_drift_are_rejected_before_launch(self):
        for field in ('native_boundary_observer','native_receipt_policy'):
            config = configuration(); config[field]['sha256'] = 'b'*64
            with self.assertRaises(ValueError):
                create(config, self.contract)


class PreparedInventoryRegressionTests(unittest.TestCase):
    def configuration(self):
        return json.loads(Path(os.environ['RBT_REGIONAL_MACHINE_CONFIG']).read_text(encoding='utf-8'))

    def test_sidecar_placeholder_is_upgraded_to_known_baseline_digest(self):
        config = self.configuration()
        baseline = json.loads(Path(config['prepared_auxiliary_baseline']['path']).read_text(encoding='utf-8'))
        inventory = describe_prepared(ROOT, config)
        actual = {row['path']: row for row in inventory['files']}
        self.assertEqual(len(inventory['groups']), 13)
        for group in baseline['groups']:
            for item in [group['manifest'], *group['files']]:
                self.assertEqual(actual[str(Path(item['path']).resolve())]['expected_sha256'], item['sha256'])

    def test_two_known_conflicting_digests_still_refuse(self):
        config = self.configuration()
        baseline = json.loads(Path(config['prepared_auxiliary_baseline']['path']).read_text(encoding='utf-8'))
        first = baseline['groups'][0]
        first['files'].append(dict(first['files'][0], sha256='b'*64))
        target = Path(os.environ['RBT_NEW_REGIONAL_TEST_ROOT'])/'conflicting-baseline.json'
        target.write_text(json.dumps(baseline), encoding='utf-8')
        config['prepared_auxiliary_baseline']['path'] = str(target)
        with self.assertRaisesRegex(ValueError, 'Conflicting prepared file identity'):
            describe_prepared(ROOT, config)



if __name__ == '__main__':
    unittest.main()
