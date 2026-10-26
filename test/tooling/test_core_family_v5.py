"""Core-family gates must not certify cropped, changed or partially consumed inputs."""
import copy
from contextlib import closing
import hashlib
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
import zlib
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from lib import core_family_v5 as core


def write(path, state):
    path = Path(path); path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(state), encoding='utf-8'); return path


class CountryCoreTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(); self.root = Path(self.temporary.name)

    def tearDown(self): self.temporary.cleanup()

    def data(self, name, value=b'unchanged source'):
        path = self.root/name; path.parent.mkdir(parents=True, exist_ok=True); path.write_bytes(value)
        return core.identity(path)

    def country(self):
        source = self.data('country.pbf'); parent = 'a'*64
        proof = self.data('preparation-proof.json', b'actual archived stage evidence')
        signature = {'recipe': {'inputSha256': parent, 'processingBounds': [10, 54, 25, 70], 'comparisonBounds': [11, 55, 24, 69]}}
        members = {'status': 'complete', 'inputSha256': source['sha256'], 'inputBytes': source['bytes'], 'missingRequiredWayMembers': 0, 'areaRulesSha256': 'r'*64}
        state = dict(source, status='complete', kind='country-member-completed-osm-v1', signature=signature,
                     signatureSha256=hashlib.sha256(json.dumps(signature, sort_keys=True).encode()).hexdigest(),
                     parentSourceSha256=parent, nodeReferences='complete', processingBounds=[10, 54, 25, 70], comparisonBounds=[11, 55, 24, 69],
                     spatialContext={'scope': 'processing-bounds-not-global-closure'}, mappedAreaRelationReferences=members,
                     waterwayRelationReferences=members.copy(), artifacts=[proof])
        return source, state, parent

    def inventory(self):
        def selected(name, directory, **extra):
            data = self.data(directory+'/data', name.encode()); state = dict(data, status='complete', **extra)
            write(self.root/directory/('records.source.json' if 'nga-rest' in directory else 'selected.source.json'), state)
            return state
        for name in ['natural_earth_10m', 'disdi', 'ne_physical_centerlines']:
            selected(name, 'test-data/prepared/adapters/'+name)
        raw = {}
        for name in ['hydrographic', 'administrative_regions', 'populated_places']:
            directory = 'test-data/auxiliary/nga-rest/global/'+name
            raw[name] = selected(name, directory, scope='global', rows=4)
        admin_outputs = []
        for z in range(3):
            for kind in ['line', 'label']:
                layer = f'adm{z}_{kind}'; admin_outputs.append(dict(self.data('admin/'+layer, layer.encode()), layer=layer))
        contexts = {}
        for name in ['administrative_regions', 'hydrographic']:
            manifest = self.root/f'test-data/auxiliary/nga-rest/global/{name}/records.source.json'
            contexts[name] = {'id': 'nga_geonames_'+name, 'sha256': raw[name]['sha256'], 'manifestSha256': core.sha(manifest)}
        write(self.root/'test-data/prepared/adapters/admin/admin.source.json', {'status': 'complete', 'outputs': admin_outputs, 'signature': {'sources': [contexts['administrative_regions']]}})
        hydro = self.data('hydro/labels.parquet')
        write(self.root/'test-data/prepared/adapters/hydrographic-label/labels.source.json', dict(hydro, status='complete', signature={'sources': [contexts['hydrographic']]}))
        index = self.data('places/index.sqlite')
        write(self.root/'test-data/prepared/indexes/nga-places-global.sqlite.source.json', dict(index, status='complete', sourceSha256=raw['populated_places']['sha256'], rows=4))
        for name in ['osm_ocean', 'osm_icesheet', 'ourairports_airports', 'ourairports_runways']:
            member = self.data('prepared/'+name, name.encode())
            if name.startswith('osm_'):
                sidecar = self.data('prepared/'+name+'.dbf', b'sidecar')
                members = [{'path': row['path'], 'bytes': row['bytes'], 'crc32': f'{zlib.crc32(Path(row["path"]).read_bytes()):08x}'} for row in [member, sidecar]]
            else: members = []
            write(self.root/f'test-data/prepared/auxiliary/{name}/prepared.json', {'status': 'complete', 'members': members, 'rawPath': member['path'], 'rawSha256': member['sha256'], 'validations': [{'path': member['path']}]})
        return core.auxiliary_inventory(self.root)

    def test_exact_54_layer_ownership_cannot_drop_or_steal_other_families(self):
        names = core.core_layers(ROOT/'config/layer-contract.json')
        self.assertEqual(54, len(names)); self.assertFalse(core.EXCLUDED & set(names)); self.assertIn('road_line', names)
        contract = json.loads((ROOT/'config/layer-contract.json').read_text()); contract['layers'].pop()
        with self.assertRaisesRegex(ValueError, '59-layer'): core.core_layers(write(self.root/'contract.json', contract))

    def test_country_identity_members_and_preparation_evidence_are_required(self):
        source, state, parent = self.country()
        core.verify_country(source['path'], state, parent, 'r'*64)
        for key, value in [('kind', 'independent-osm-family-v1'), ('parentSourceSha256', 'b'*64), ('nodeReferences', 'incomplete'), ('bytes', source['bytes']+1), ('processingBounds', [0, 0, 1, 1])]:
            bad = copy.deepcopy(state); bad[key] = value
            with self.assertRaises(ValueError): core.verify_country(source['path'], bad, parent, 'r'*64)
        for key, value in [('missingRequiredWayMembers', 1), ('inputSha256', 'b'*64), ('areaRulesSha256', 'x'*64)]:
            bad = copy.deepcopy(state); bad['waterwayRelationReferences'][key] = value
            with self.assertRaises(ValueError): core.verify_country(source['path'], bad, parent, 'r'*64)
        Path(state['artifacts'][0]['path']).write_bytes(b'changed stage evidence')
        with self.assertRaisesRegex(ValueError, 'preparation evidence'): core.verify_country(source['path'], state, parent, 'r'*64)

    def test_auxiliary_inventory_checks_sidecars_and_full_global_name_context(self):
        inventory = self.inventory(); self.assertEqual(13, len(inventory))
        path = self.root/'prepared/osm_ocean.dbf'; path.write_bytes(b'different')
        with self.assertRaisesRegex(ValueError, 'CRC'): core.auxiliary_inventory(self.root)
        path.write_bytes(b'sidecar')
        manifest = self.root/'test-data/prepared/indexes/nga-places-global.sqlite.source.json'; state = core.read(manifest); state['rows'] = 3; write(manifest, state)
        with self.assertRaisesRegex(ValueError, 'context'): core.auxiliary_inventory(self.root)
        state['rows'] = 4; write(manifest, state)
        manifest = self.root/'test-data/auxiliary/nga-rest/global/hydrographic/records.source.json'; state = core.read(manifest); state['scope'] = 'regional'; write(manifest, state)
        with self.assertRaisesRegex(ValueError, 'global context'): core.auxiliary_inventory(self.root)

    def build_fixture(self):
        inventory = self.inventory()
        signature = {'kind':'country-core-family-v5','nodemapType':'sortedtable','sourceSha256': 'a'*64, 'parentSourceSha256': 'b'*64, 'layers': core.core_layers(ROOT/'config/layer-contract.json'), 'profileOptions': {'tagCompatibility': 'reference-2026-09'},
                     'heap': '2g', 'threads': 4, 'bounds': [10.0, 54.0, 25.0, 70.0], 'damContext': {'path': str(self.root/'dam.sqlite')}}
        build = {'status': 'partial-development', 'processingFailures': 0, 'sdkGeometryFailureCount': 0, 'profileArtifactSha256': 'p'*64, 'contractSha256': 'c'*64, 'sourceCreditsSha256': 'd'*64,
                 'osmSourceSha256': 'a'*64, 'osmParentSourceSha256': 'b'*64, 'osmPbfSourceRead': True, 'nodeCoordinates': 'imposm', 'nativePolygonRepair': False,
                 'landcoverCellPartition': False, 'enabledLayers': signature['layers'], 'tagCompatibility': 'reference-2026-09', 'maximumHeapBytes': 2*1024**3,
                 'commandArguments': ['--dam-context='+signature['damContext']['path'], '--threads=4', '--bounds=10.0,54.0,25.0,70.0', '--nodemap-type=sortedtable', '--nodemap-storage=mmap'], 'auxiliaryInputs': []}
        for group in inventory:
            name = group['id']
            if name.endswith('_context'): continue
            if name == 'nga_places_index': build['ngaPlaceIndex'] = {'sha256': group['files'][0]['sha256']}; continue
            for index, item in enumerate(group['files']):
                if name.startswith('osm_') and index: continue
                source_id = Path(item['path']).name if name == 'admin' else name
                build['auxiliaryInputs'].append(dict(item, id=source_id, provenanceFile=group['manifest']['path'], provenanceSha256=group['manifest']['sha256']))
        return signature, inventory, build

    def test_consumer_receipt_rejects_missing_ignored_or_wrong_sources_and_heap(self):
        signature, inventory, build = self.build_fixture()
        def check(candidate): core.verify_build(candidate, signature, inventory, 'p'*64, 'c'*64, 'd'*64)
        check(build)
        for key, value in [('maximumHeapBytes', 1024**3), ('sdkGeometryFailureCount', 1), ('tagCompatibility', 'upstream'), ('ngaPlaceIndex', {}), ('commandArguments', []), ('partialSourceGeometryAudit', [{'reviewed': False}])]:
            bad = copy.deepcopy(build); bad[key] = value
            with self.assertRaises(ValueError): check(bad)
        bad = copy.deepcopy(build); bad['auxiliaryInputs'].pop()
        with self.assertRaisesRegex(ValueError, 'incomplete'): check(bad)
        bad = copy.deepcopy(build); bad['auxiliaryInputs'][0]['path'] = str(self.root/'regional-fallback.gpkg')
        with self.assertRaisesRegex(ValueError, 'uninventoried'): check(bad)

    def test_dam_requires_matching_identity_and_complete_successful_audit(self):
        data = self.data('dam.sqlite'); expected = {'sourceSha256': 'a'*64, 'profileSha256': 'b'*64}
        state = dict(data, status='complete', identity=expected, sdkGeometryFailures={}, partialSourceGeometryAudit=[], sourceGeometryAudit={'status': 'pass', 'identity': expected, 'targetFailureCount': 0})
        manifest = Path(data['path']+'.source.json'); write(manifest, state)
        core.verify_dam(data['path'], expected)
        with self.assertRaisesRegex(ValueError, 'different source/profile'): core.verify_dam(data['path'], dict(expected, sourceSha256='x'*64))
        state['sourceGeometryAudit']['targetFailureCount'] = 1; write(manifest, state)
        with self.assertRaisesRegex(ValueError, 'geometry audit'): core.verify_dam(data['path'], expected)

    def test_signed_graph_mode_requires_actual_manifest_and_child_argument(self):
        signature, inventory, build = self.build_fixture()
        signature['profileOptions']['jtsGraphKeys'] = 'uniform'
        build['jtsGraphKeys'] = 'uniform'
        build['commandArguments'].append('--jts-graph-keys=uniform')
        def check(candidate): core.verify_build(candidate, signature, inventory, 'p'*64, 'c'*64, 'd'*64)
        check(build)
        for key in ['jtsGraphKeys','commandArguments']:
            bad=copy.deepcopy(build);bad.pop(key)
            with self.assertRaises(ValueError):check(bad)
        bad=copy.deepcopy(build);bad['jtsGraphKeys']='legacy'
        with self.assertRaises(ValueError):check(bad)
        bad=copy.deepcopy(build);bad['commandArguments'].remove('--jts-graph-keys=uniform')
        with self.assertRaises(ValueError):check(bad)

    def test_node_store_choice_requires_matching_actual_argument(self):
        signature,inventory,build=self.build_fixture()
        for name in ('array','sparsearray','sortedtable'):
            signature['nodemapType']=name
            build['commandArguments']=[a for a in build['commandArguments'] if not a.startswith('--nodemap-type=')]+['--nodemap-type='+name]
            core.verify_build(build,signature,inventory,'p'*64,'c'*64,'d'*64)
            bad=copy.deepcopy(build);bad['commandArguments'].remove('--nodemap-type='+name)
            with self.assertRaises(ValueError):core.verify_build(bad,signature,inventory,'p'*64,'c'*64,'d'*64)


class CacheResourceProofTest(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.work=Path(self.tmp.name).resolve();g=1024**3
        self.signature={'workDirectory':str(self.work),'memoryMiB':4096,'input':str(self.work/'input.pbf'),
            'sourceSha256':'a'*64,'nodemapType':'sparsearray','jvmPolicy':'off','heap':'2g'}
        self.recipe={'schema':'rbt-cache-launch-v10','input':{'path':self.signature['input'],'sha256':'a'*64},
            'nodeMap':'sparsearray','jvmPolicy':'off','heapMiB':2048,'memoryMiB':4096,'workRoot':str(self.work/'generation')}
        kernel={'limitFlags':0x2200,'processCommitLimitBytes':0,'aggregateCommitLimitBytes':4*g}
        self.startup={'name':'off','arguments':[],'effectiveFlags':{}}
        self.generation={'status':'complete','exitCode':0,'kernel':kernel,'tier':'rbt-cache-aware-launch-v10',
            'policy':'windows-readonly-cache-candidate-v1','actualChildExitCode':0,'remainingNestedJobProcesses':0,
            'remainingParentJobProcesses':1,'cleanupErrors':[],'cacheManagerClosed':True,'launchPinsVerifiedAtEnd':True,
            'reservedHostBytes':16*g,'reservedOtherBytes':10*g,'minimumHostAvailableBytes':8*g,'absoluteHostAvailableBytes':2*g,
            'request':self.recipe,'jvmPolicy':self.startup}
        self.generation['cacheRefreshPolicy']={'kind':'start-to-start-v1','managerVersion':8,
            'refreshSeconds':.25,'selectedViewValidation':True}
        self.signature['hardwarePlan']={'hardware':{'effectiveCpuCount':20}}
        self.signature['residencyWorkerPlan']={'kind':'residency-worker-policy-v1','effectiveCpuCount':20,'queryWorkers':8,'validationWorkers':32}
        package=self.work/'numpy'
        self.signature['numpyRuntime']={'version':'2.5.4','files':3,'package':str(package)}
        self.signature['pins']={str(package/'__init__.py'):'a'*64,str(package/'_multiarray.pyd'):'b'*64,
            str(self.work/'numpy-2.5.4.dist-info/METADATA'):'c'*64}
        self.generation['launchPins']=self.signature['pins'].copy()
        self.generation.update(residencyWorkerPlan=self.signature['residencyWorkerPlan'].copy(),
            numpyRuntime=self.signature['numpyRuntime'].copy(),cacheManagerMetrics={'queryWorkers':8,'validationWorkers':32})
        self.generation['cacheManagerMetrics'].update(refreshSeconds=.25,
            refreshScheduling='start-to-start-v1',observerSource='owned-readonly-residency-observation-v6',
            selectedViewValidation=True,queryBatchPages=65536)
        self.files={'generate.memory.json':self.generation,'validate.memory.json':{'status':'complete','exitCode':0,'kernel':kernel,'minimumHostFreeBytes':8*g},
            'manager.memory.json':{'status':'complete','kernel':kernel},'manager-state.json':{'status':'complete'},'launch.request.json':self.recipe}
    def tearDown(self):self.tmp.cleanup()
    def verify(self):
        from lib import jvm_policy_v1,receipt_publication_v1
        with patch.object(receipt_publication_v1,'verify',return_value={}):
            return self._verify_startup(jvm_policy_v1)
    def _verify_startup(self,jvm_policy_v1):
        with patch.object(core,'read',side_effect=lambda path:self.files[Path(path).name]),patch.object(jvm_policy_v1,'verify_startup',return_value=self.startup):
            return core.verify_resources({'signature':self.signature})
    def test_wrong_refresh_manager_cadence_or_selected_validation_rejects(self):
        original=copy.deepcopy(self.generation['cacheRefreshPolicy'])
        for key,value in [('kind','completion-plus-idle'),('managerVersion',4),
                          ('refreshSeconds',1),('refreshSeconds',True),
                          ('selectedViewValidation',False)]:
            self.generation['cacheRefreshPolicy']={**original,key:value}
            with self.subTest(key=key,value=value),self.assertRaisesRegex(ValueError,'refresh/selected-view'):
                self.verify()
        self.generation.pop('cacheRefreshPolicy')
        with self.assertRaisesRegex(ValueError,'refresh/selected-view'):self.verify()
    def test_actual_versioned_policy_cap_and_terminal_cleanup_are_required(self):
        self.assertEqual(self.generation,self.verify())
        for key,bad in (('status','failed'),('tier','legacy'),('actualChildExitCode',1),('remainingNestedJobProcesses',1),
            ('cleanupErrors',['failure']),('launchPinsVerifiedAtEnd',False),('reservedHostBytes',0),('absoluteHostAvailableBytes',0)):
            before=self.generation[key];self.generation[key]=bad
            with self.subTest(key=key),self.assertRaises(ValueError):self.verify()
            self.generation[key]=before
    def test_changed_actual_source_node_heap_or_generation_root_rejects(self):
        for key,bad in (('nodeMap','array'),('jvmPolicy','g1-return-v1'),('heapMiB',1024),('workRoot',str(self.work/'elsewhere'))):
            before=self.recipe[key];self.recipe[key]=bad
            with self.subTest(key=key),self.assertRaises(ValueError):self.verify()
            self.recipe[key]=before
        self.recipe['input']['sha256']='b'*64
        with self.assertRaises(ValueError):self.verify()
    def test_qa_or_controller_failure_cannot_be_resigned_as_complete(self):
        self.files['validate.memory.json']['status']='failed'
        with self.assertRaises(ValueError):self.verify()
        self.files['validate.memory.json']['status']='complete';self.files['manager.memory.json']['status']='failed'
        with self.assertRaises(ValueError):self.verify()

    def test_changed_vector_runtime_or_execution_pool_rejects(self):
        original=copy.deepcopy(self.generation)
        for key,value in [('residencyWorkerPlan',{}),('numpyRuntime',{}),
                ('cacheManagerMetrics',{'queryWorkers':8,'validationWorkers':8})]:
            self.generation[key]=value
            with self.subTest(key=key),self.assertRaises(ValueError):self.verify()
            self.generation.clear();self.generation.update(copy.deepcopy(original))
        self.signature['residencyWorkerPlan']['validationWorkers']=8
        with self.assertRaises(ValueError):self.verify()

    def test_unknown_or_missing_numpy_version_cannot_match_by_resigning_both_records(self):
        for version in ('unknown',None):
            self.signature['numpyRuntime']['version']=version
            self.generation['numpyRuntime']=self.signature['numpyRuntime'].copy()
            with self.subTest(version=version),self.assertRaises(ValueError):self.verify()

    def test_vector_runtime_pins_must_cover_metadata_native_code_and_actual_launch(self):
        original=self.generation['launchPins'].copy()
        for path in original:
            self.generation['launchPins']=original.copy();self.generation['launchPins'].pop(path)
            with self.subTest(path=path),self.assertRaisesRegex(ValueError,'actual launch pins'):self.verify()
        self.generation['launchPins']=original
        self.signature['pins']={p:h for p,h in original.items() if not p.endswith('.pyd')}
        self.generation['launchPins']=self.signature['pins'].copy()
        self.signature['numpyRuntime']['files']=2
        self.generation['numpyRuntime']=self.signature['numpyRuntime'].copy()
        with self.assertRaisesRegex(ValueError,'actual launch pins'):self.verify()

    def test_generation_and_both_controller_receipts_require_actual_drain_proofs(self):
        from lib import receipt_publication_v1,jvm_policy_v1
        expected={'generate.memory.json','manager.memory.json','manager-state.json'}
        with patch.object(receipt_publication_v1,'verify',return_value={}) as gate:
            self._verify_startup(jvm_policy_v1)
            self.assertEqual(expected,{Path(call.args[0]).name for call in gate.call_args_list})
        for missing in expected:
            def reject(path,record):
                if Path(path).name==missing:raise ValueError('missing terminal drain proof')
            with patch.object(receipt_publication_v1,'verify',side_effect=reject):
                with self.subTest(missing=missing),self.assertRaisesRegex(ValueError,'terminal drain'):
                    self._verify_startup(jvm_policy_v1)


if __name__=='__main__':unittest.main()
