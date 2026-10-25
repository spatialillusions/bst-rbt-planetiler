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

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from lib import core_family as core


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
        with self.assertRaisesRegex(ValueError, 'index/context'): core.auxiliary_inventory(self.root)
        state['rows'] = 4; write(manifest, state)
        manifest = self.root/'test-data/auxiliary/nga-rest/global/hydrographic/records.source.json'; state = core.read(manifest); state['scope'] = 'regional'; write(manifest, state)
        with self.assertRaisesRegex(ValueError, 'global context'): core.auxiliary_inventory(self.root)

    def build_fixture(self):
        inventory = self.inventory()
        signature = {'sourceSha256': 'a'*64, 'parentSourceSha256': 'b'*64, 'layers': core.core_layers(ROOT/'config/layer-contract.json'), 'profileOptions': {'tagCompatibility': 'reference-2026-09'},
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

    def test_supported_publication_retains_ownership_of_geographically_empty_layers(self):
        from lib.family_proofs import inspect_family
        signature, inventory, build = self.build_fixture()
        archive = self.root/'core.mbtiles'
        with closing(sqlite3.connect(archive)) as connection, connection:
            connection.execute('CREATE TABLE metadata(name TEXT,value TEXT)')
            connection.executemany('INSERT INTO metadata VALUES(?,?)', [('format','pbf'), ('json',json.dumps({'vector_layers':[{'id':'road_line'}]}))])
        source = self.root/'country.pbf'; profile = self.data('frozen-profile.jar', b'frozen profile artifact')
        signature.update(input=str(source), processingBounds=[10,54,25,70], memoryMiB=4096, minimumHostFreeMiB=8192,
                         pins={item['path']:item['sha256'] for group in inventory for item in [group['manifest'],*group['files']]})
        build['profileArtifactSha256'] = profile['sha256']
        evidence = [profile]
        def artifact(name, value):
            path = write(self.root/name, value); evidence.append(core.identity(path)); return path
        context = {'scope':'processing-bounds-not-global-closure'}
        artifact('core.mbtiles.build.json', build)
        artifact('country.pbf.source.json', {'status':'complete','sha256':'a'*64,'parentSourceSha256':'b'*64,'processingBounds':[10,54,25,70],'spatialContext':context})
        artifact('metrics.json', {'exitCode':0})
        artifact('archive.validation.json', {'status':'pass','errors':0,'archiveBytes':archive.stat().st_size,'tiles':1,'layers':{'road_line':1}})
        resource = {'status':'complete','exitCode':0,'minimumHostFreeBytes':8192*1024**2,'kernel':{'limitFlags':0x2200,'processCommitLimitBytes':0,'aggregateCommitLimitBytes':4096*1024**2}}
        artifact('generate.memory.json', resource); artifact('validate.memory.json', resource)
        state = {'status':'validated-core-family-development','signature':signature,
                 'signatureSha256':hashlib.sha256(json.dumps(signature,sort_keys=True).encode()).hexdigest(),
                 'outputBytes':archive.stat().st_size,'outputSha256':core.sha(archive),'sourceContext':context,
                 'auxiliaryInventory':inventory,'artifacts':evidence}
        receipt = write(str(archive)+'.core.json', state)
        proof = inspect_family(archive,core.sha,'c'*64,'d'*64)
        self.assertEqual(54,len(proof['layers'])); self.assertEqual(['road_line'],[r['id'] for r in proof['vectors']])
        self.assertIn('us_military_installations_polygon',proof['layers'])
        # Re-signing an evidence digest cannot turn failed resource execution
        # into a successfully validated country family.
        resource['status']='failed'; write(self.root/'generate.memory.json',resource)
        evidence[-2].update(core.identity(self.root/'generate.memory.json')); write(receipt,state)
        with self.assertRaisesRegex(ValueError,'resource proof failed'): inspect_family(archive,core.sha,'c'*64,'d'*64)


if __name__ == '__main__': unittest.main()
