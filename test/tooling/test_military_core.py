"""Signed source/runtime and real-file publication contracts; no geodata required."""
import copy
import hashlib
import importlib.util
import json
import subprocess
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from lib import military_core as military
spec = importlib.util.spec_from_file_location('military_core_controller', ROOT/'scripts/build-country-core-parallel.py')
controller = importlib.util.module_from_spec(spec); spec.loader.exec_module(controller)


def write(path, value):
    path = Path(path); path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value), encoding='utf-8'); return path


class MilitaryCoreTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(); self.root = Path(self.temporary.name).resolve()

    def tearDown(self): self.temporary.cleanup()

    def source(self):
        root = self.root; config = json.loads((ROOT/'config/disdi-source-preparation.json').read_text())
        configuration = write(root/'config/disdi-source-preparation.json', config)
        prepared = write(root/config['sourceManifest'], {'status':'complete','rawSha256':config['rawArchiveSha256']})
        data = root/'adapter/selected.gpkg'; data.parent.mkdir(); data.write_bytes(b'synthetic package identity for metadata validation')
        signature = {'kind':config['kind'],'sourceSha256':config['rawArchiveSha256'],'configurationSha256':military.sha(configuration),
                     'output':str(data.parent),'arcStepDegrees':config['arcStepDegrees']}
        state = {'status':'complete','kind':config['kind'],'path':str(data),'bytes':data.stat().st_size,'sha256':military.sha(data),
                 'sourceSha256':config['rawArchiveSha256'],'sourceManifestSha256':military.sha(prepared),'configurationSha256':military.sha(configuration),
                 'gdalVersion':config['gdalVersion'],'arcStepDegrees':4,'rawMembers':52,
                 'layers':[{k:r[k] for k in ['layer','features','fingerprintSha256']} for r in config['layers']], 'signature':signature,
                 'signatureSha256':hashlib.sha256(json.dumps(signature,sort_keys=True,separators=(',',':'),ensure_ascii=False).encode()).hexdigest()}
        receipt = write(data.with_name('selected.source.json'), state)
        return data, receipt, state

    def test_default_recipe_and_global_grids_remain_unchanged(self):
        legacy = controller.profile_options('legacy')
        self.assertEqual({**controller.OPTIONS, 'jtsGraphKeys':'legacy'}, legacy)
        self.assertFalse(any(key.startswith('military') for key in legacy))
        selected = controller.profile_options('uniform','original')
        self.assertEqual('planetiler',selected['polygonGrid']); self.assertEqual('planetiler',selected['pointGrid'])
        self.assertEqual('military',selected['tinyPolygonReduction'])
        self.assertTrue({'--military-grid=tippecanoe','--military-labels=tippecanoe','--military-cleaner=wagyu'} <= set(controller.profile_arguments(selected)))
        with self.assertRaises(ValueError):controller.profile_options('legacy','typo')

    def test_raw_source_receipt_binds_complete_fingerprints_signature_and_package(self):
        data, receipt, state = self.source()
        inventory = military.source_inventory(self.root,data,receipt)
        self.assertEqual('disdi',inventory['id']); self.assertEqual(military.sha(data),inventory['files'][0]['sha256'])
        for key,value in [('sourceManifestSha256','0'*64),('rawMembers',51),('arcStepDegrees',3),('gdalVersion','wrong'),('signatureSha256','0'*64),('layers',state['layers'][:1])]:
            changed = copy.deepcopy(state); changed[key]=value; write(receipt,changed)
            with self.assertRaises(ValueError,msg=key):military.source_inventory(self.root,data,receipt)
        changed=copy.deepcopy(state);changed['layers'].append(changed['layers'][0]);write(receipt,changed)
        with self.assertRaises(ValueError):military.source_inventory(self.root,data,receipt)
        write(receipt,state);data.write_bytes(b'changed package')
        with self.assertRaisesRegex(ValueError,'package identity'):military.source_inventory(self.root,data,receipt)

    def test_packaged_markers_cannot_admit_an_unknown_renderer(self):
        profile = self.root/'old.jar'
        with zipfile.ZipFile(profile,'w') as jar:jar.writestr('org/releasablebasemaptiles/rbt/RbtMain.class',b'old')
        with self.assertRaisesRegex(ValueError,'capability'):military.require_profile(profile)
        with zipfile.ZipFile(profile,'w') as jar:
            prefix='org/releasablebasemaptiles/rbt/'
            for name,body in [('RbtMain',b'militaryGrid military_grid'),('RbtSources',b'gdal-raw-linearized-disdi-v2'),
                              ('geometry/NativeMilitaryLabels',b'__rbt_military_source_order'),
                              ('geometry/TippecanoePointGrid',b'(Ljava/lang/String;)Z'),('geometry/TippecanoePolygonGrid',b'(Ljava/lang/String;)Z')]:
                jar.writestr(prefix+name+'.class',body)
            jar.writestr('com/onthegomap/planetiler/render/FeatureRenderer.class',b'unknown renderer bytes')
        with self.assertRaisesRegex(ValueError,'unqualified'):military.require_profile(profile)

    def test_actual_cli_rejects_raw_only_profile_before_touching_missing_sources(self):
        with tempfile.TemporaryDirectory(prefix='military-capability-',dir=ROOT/'test-output') as temporary:
            folder=Path(temporary).resolve();work=folder/'manager';work.mkdir();profile=work/'frozen-profile.jar';output=folder/'candidate.mbtiles'
            prefix='org/releasablebasemaptiles/rbt/'
            with zipfile.ZipFile(profile,'w') as jar:
                for name in ['RbtMain','JtsGraphKeys','geometry/NativeGeometryWorkers','geometry/ParallelFinishRenderer','geometry/CompletionWorkQueue']:
                    jar.writestr(prefix+name+'.class',b'jtsGraphKeys raw-only profile')
                jar.writestr('com/onthegomap/planetiler/VectorTile.class',b'old')
            command=[sys.executable,str(ROOT/'scripts/build-country-core-parallel.py'),'--input',str(work/'missing.pbf'),
                     '--expected-parent-sha256','a'*64,'--dam-context',str(work/'missing-dam.sqlite'),'--output',str(output),
                     '--work-directory',str(work),'--military-mode','original','--disdi-path',str(work/'missing.gpkg'),
                     '--disdi-manifest',str(work/'missing.source.json')]
            result=subprocess.run(command,cwd=ROOT,capture_output=True,timeout=15)
            self.assertNotEqual(0,result.returncode);self.assertIn(b'scoped military/raw-source capability',result.stderr)
            self.assertNotIn(b'FileNotFoundError',result.stderr);self.assertFalse(output.exists());self.assertFalse((work/'request.json').exists())

    def native(self):
        root=self.root
        for name in military.RUNTIME_FILES:
            path=root/name;path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(('synthetic runtime '+name).encode())
        lock={'library':'.tools/wagyu-kernel-v1/wagyu.dll','binarySha256':military.sha(root/'.tools/wagyu-kernel-v1/wagyu.dll'),'maximumVertices':2_000_000,'maximumBytes':64*1024**2}
        write(root/'config/wagyu-kernel.json',lock)
        work=root/'work';work.mkdir();runtime=military.freeze_runtime(root,work);files=runtime['files']
        source={'id':'disdi','manifest':{'path':str(root/'selected.source.json')},'files':[{'path':str(root/'selected.gpkg')}]}
        execution={'joinThreads':8,'finishRenderThreads':8,'waterUnionThreads':8,'geometryNativeWorkers':2,'jobMemoryMiB':16384}
        signature={'workDirectory':str(work),'military':{'mode':'original','runtime':runtime,'source':source},'execution':execution,
                   'pins':{str(p):military.sha(p) for p in military.runtime_paths(runtime)}}
        native_root=work/'native/shared-native-pool';directory=native_root/'one';directory.mkdir(parents=True)
        row={'operation':'wagyu-clean','inputGeometries':1,'inputVertices':5,'outputVertices':5,'inputBytes':102,'outputBytes':102,
             'inputSha256':'a'*64,'outputSha256':'b'*64,'seconds':.01,'call':1,'context':'military-per-feature-z13','nonGridCoordinateValues':0,'maximumGridDistanceMetres':0}
        calls=directory/'calls.jsonl';calls.write_text(json.dumps(row)+'\n',encoding='utf-8')
        worker={'status':'complete','formatVersion':2,'pid':42,'calls':1,'operation':'mixed','maximumVertices':2_000_000,'maximumBytesPerRequest':64*1024**2,
                'processMemoryLimitBytes':military.PROCESS_LIMIT,'operations':['union','make-valid','wagyu-clean'],'peakCommittedMemoryBytes':123456,
                'lastCall':{k:v for k,v in row.items() if k not in ['context','nonGridCoordinateValues','maximumGridDistanceMetres']}}
        for key,name in {'originalHelperSha256':'scripts/landcover-union-worker.py','mixedHelperSha256':'scripts/geometry-kernel-worker.py',
                         'geosLibrarySha256':'.tools/geo/Library/bin/geos_c.dll','geosCoreLibrarySha256':'.tools/geo/Library/bin/geos.dll',
                         'environmentLockSha256':'config/geo-environment-win-64.lock','wagyuConfigSha256':'config/wagyu-kernel.json','wagyuLibrarySha256':'.tools/wagyu-kernel-v1/wagyu.dll'}.items():worker[key]=files[name]['sha256']
        write(directory/'worker.json',worker)
        summary={'directory':str(directory),'completedCalls':1,'helperSha256':files['scripts/geometry-kernel-wagyu-worker.py']['sha256'],
                 'memoryHelperSha256':files['scripts/lib/native_memory.py']['sha256'],'callsSha256':military.sha(calls),'worker':worker,'pid':42,'processAlive':False}
        session={k:summary[k] for k in ['directory','completedCalls','helperSha256','memoryHelperSha256','pid']}
        session.update(status='complete',profileArtifactSha256='c'*64,wagyuRuntimePins={name:files[name]['sha256'] for name in ['config/wagyu-kernel.json','.tools/wagyu-kernel-v1/wagyu.dll','scripts/lib/wagyu_kernel.py','scripts/geometry-kernel-worker.py']})
        write(directory/'session.json',session)
        pool={'failed':False,'workers':2,'completedCalls':1,'peakConcurrentCalls':1,'processMemoryLimitBytesEach':military.PROCESS_LIMIT,
              'maximumNativeProcessCommitBytes':2*military.PROCESS_LIMIT,'closedSessions':[summary]}
        build={**military.OPTIONS,'polygonGrid':'planetiler','pointGrid':'planetiler','joinThreads':8,'finishRenderThreads':8,'geometryNativeWorkers':2,
               'profileArtifactSha256':'c'*64,'nativeGeometryPool':pool,'wagyuKernelLock':lock,'wagyuKernelLockSha256':files['config/wagyu-kernel.json']['sha256'],
               'tinyPolygonDiagnostics':{'inputTileFeatures':1,'outputTileFeatures':1,'droppedTileFeatures':0,'emptyCommandTileFeatures':0},
               'commandArguments':[*controller.execution_arguments(execution),*military.source_arguments(source),'--geometry-repair-directory='+str(native_root.parent)]}
        return build,signature,native_root,directory,row

    def test_full_file_native_evidence_passes_and_bad_pool_or_ignored_options_fail(self):
        build,signature,native_root,directory,_=self.native()
        self.assertEqual(3,len(military.verify_native(build,signature,native_root)))
        for key,value in [('militaryGrid','planetiler'),('pointGrid','tippecanoe'),('joinThreads',1),('commandArguments',[]),('wagyuKernelLockSha256','0'*64)]:
            bad=copy.deepcopy(build);bad[key]=value
            with self.assertRaises(ValueError,msg=key):military.verify_native(bad,signature,native_root)
        for key,value in [('failed',True),('workers',8),('completedCalls',2),('peakConcurrentCalls',3),('maximumNativeProcessCommitBytes',2**40),('closedSessions',[])]:
            bad=copy.deepcopy(build);bad['nativeGeometryPool'][key]=value
            with self.assertRaises(ValueError,msg=key):military.verify_native(bad,signature,native_root)

    def test_zero_pool_requires_no_eligible_output_and_legacy_still_rejects_work(self):
        build,signature,native_root,_,_=self.native();build['nativeGeometryPool']={'completedCalls':0,'workers':0}
        with self.assertRaisesRegex(ValueError,'Eligible'):military.verify_native(build,signature,native_root)
        build['tinyPolygonDiagnostics'].update(inputTileFeatures=0,outputTileFeatures=0)
        self.assertEqual([],military.verify_native(build,signature,native_root))
        build['nativeGeometryPool']={'completedCalls':1}
        with self.assertRaisesRegex(ValueError,'Unexpected native'):controller.verify_execution(build,signature['execution'])

    def test_changed_runtime_snapshot_or_missing_signed_pin_is_rejected(self):
        build,signature,native_root,_,_=self.native()
        bad=copy.deepcopy(signature);bad['pins'].pop(next(iter(bad['pins'])))
        with self.assertRaisesRegex(ValueError,'snapshot/pins'):military.verify_native(build,bad,native_root)
        Path(signature['military']['runtime']['files']['scripts/lib/wagyu_kernel.py']['snapshot']).write_bytes(b'changed')
        with self.assertRaisesRegex(ValueError,'snapshot changed'):military.verify_native(build,signature,native_root)

    def test_call_file_tampering_and_closed_session_profile_are_rejected(self):
        build,signature,native_root,directory,row=self.native()
        session=military.read(directory/'session.json');session['profileArtifactSha256']='d'*64;write(directory/'session.json',session)
        with self.assertRaisesRegex(ValueError,'profile/kernel'):military.verify_native(build,signature,native_root)
        session['profileArtifactSha256']='c'*64;write(directory/'session.json',session)
        for key,value in [('call',2),('operation','union'),('context','landcover'),('inputVertices',2_000_001),('nonGridCoordinateValues',1)]:
            bad=dict(row);bad[key]=value;(directory/'calls.jsonl').write_text(json.dumps(bad)+'\n',encoding='utf-8')
            with self.assertRaises(ValueError,msg=key):military.verify_native(build,signature,native_root)


if __name__=='__main__':unittest.main()
