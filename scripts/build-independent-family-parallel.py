"""Generate an independent family with explicit bounded geometry/render/native workers.

Versioned runner: retain legacy completed producer pins unchanged. Run inside
run-windows-large-job.py with the same --job-memory-mib reservation. Native
helper sources and every successful native session are included in provenance.

Ranks and containment use the complete selected parent input. This runner does
not cut source into spatial shards or claim final parity from structural QA.
"""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import zipfile

from lib.owned_process import run
from lib.java_toolchain_portable import java_executable
from lib.generated_files import apparent_bytes
from lib import graph_keys
from lib import hardware_policy
from concurrent.futures import ThreadPoolExecutor

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('rbt_family_source',ROOT/'scripts/prepare-independent-osm.py')
preparer=importlib.util.module_from_spec(spec);spec.loader.exec_module(preparer)
base=preparer.base;common=base.common
read=common.read;write=common.write;sha=common.sha;now=common.now

def generated(path):
    path=path.resolve()
    if not path.is_relative_to((ROOT/'test-output').resolve()):raise ValueError('Independent candidate/work paths must be under test-output')
    return path

# CLI name, build-receipt field, allowed values, unchanged profile default.
PROFILE_OPTIONS=(
    ('jts-graph-keys','jtsGraphKeys',graph_keys.MODES,'legacy'),
    ('tag-compatibility','tagCompatibility',('reference-2026-09','upstream'),'reference-2026-09'),
    ('multipolygon-segments','multipolygonSegments',('planetiler','imposm-duplicates','imposm'),'planetiler'),
    ('landcover-simplifier','landcoverSimplifier',('jts','heap','postgis'),'jts'),
    ('landcover-union','landcoverUnion',('jts','geos'),'jts'),
    ('polygon-grid','polygonGrid',('planetiler','tippecanoe'),'planetiler'),
    ('point-grid','pointGrid',('planetiler','tippecanoe'),'planetiler'),
    ('point-placement','pointPlacement',('planetiler','imposm'),'planetiler'),
    ('tiny-polygon-reduction','tinyPolygonReduction',('off','cemeteries','landcover'),'off'),
)

def add_profile_options(parser):
    for flag,field,choices,default in PROFILE_OPTIONS:parser.add_argument('--'+flag,choices=choices,default=default)

def profile_options(args):
    result={field:getattr(args,flag.replace('-','_')) for flag,field,choices,default in PROFILE_OPTIONS}
    if result['tinyPolygonReduction']=='landcover' and (args.family!='landcover' or result['polygonGrid']!='tippecanoe'):raise ValueError('Land-cover reduction requires the land-cover family and Tippecanoe polygon grid')
    if result['tinyPolygonReduction']=='cemeteries' and args.family!='cemeteries':raise ValueError('Cemetery reduction requires the cemetery family')
    if args.family!='landcover' and (result['landcoverSimplifier']!='jts' or result['landcoverUnion']!='jts'):raise ValueError('Land-cover kernels require the land-cover family')
    return result

def profile_arguments(options):return ['--'+flag+'='+options[field] for flag,field,choices,default in PROFILE_OPTIONS]

def verify_profile_options(build,options):
    if any(build.get(field)!=value for field,value in options.items()):raise ValueError('Generated profile options differ from the signed family request; use a compatible frozen profile')
    if '--jts-graph-keys='+options['jtsGraphKeys'] not in build.get('commandArguments',[]):raise ValueError('Generated graph-key mode command differs from signed request')

def verify_source_review_policy(build,expected):
    if build.get('sourceExceptionConfigSha256')!=expected:
        raise ValueError('Independent source-review policy was ignored/differs')


def verify_execution(build,args):
    expected={'joinThreads':args.join_threads,'finishRenderThreads':args.finish_render_threads,'geometryNativeWorkers':args.geometry_native_workers}
    arguments={'--threads='+str(args.threads),'--join-threads='+str(args.join_threads),
               '--finish-render-threads='+str(args.finish_render_threads),'--geometry-native-workers='+str(args.geometry_native_workers),
               '--geometry-job-memory-mib='+str(args.job_memory_mib)}
    if any(build.get(key)!=value for key,value in expected.items()) or not arguments<=set(build.get('commandArguments',[])):
        raise ValueError('Actual family worker settings differ from the frozen request')

def native_profile_pins(options):
    if options['landcoverUnion']!='geos' and options['landcoverSimplifier']!='postgis':return []
    return [ROOT/path for path in ['scripts/landcover-union-worker.py','scripts/lib/native_memory.py','config/geo-environment-win-64.lock','.tools/geo/python.exe','.tools/geo/python3.dll','.tools/geo/python312.dll','.tools/geo/Library/bin/geos_c.dll','.tools/geo/Library/bin/geos.dll']]

def validate_source(state,family,recipe,source_size,source_sha,expected_parent=None):
    if state.get('status')!='complete' or state.get('kind')!='independent-osm-family-v1' or state.get('family')!=family or state.get('sha256')!=source_sha or state.get('bytes')!=source_size:raise ValueError('Independent source has incomplete/different identity')
    selection=state.get('sourceSelection',{})
    if set(selection.get('completeLayers',[]))!=set(recipe['completeLayers']) or selection.get('contextScope')!='complete-parent-input' or state.get('nodeReferences')!='complete':raise ValueError('Independent source cannot supply the complete requested family/context')
    if expected_parent and state.get('parentSourceSha256')!=expected_parent:raise ValueError('Independent source belongs to a different expected parent')
    if state.get('signature',{}).get('recipe')!=recipe or state.get('signature',{}).get('parentSourceSha256')!=state.get('parentSourceSha256'):raise ValueError('Independent source recipe/parent signature differs from current scope')
    preparer.verify_reports(state['areaMembers'],state['waterwayMembers'],source_sha)

def native_evidence(build,pins,profile_sha):
    sessions=list(build.get('nativeGeometryPool',{}).get('closedSessions',[]))
    source=build.get('landcoverSourceRepair',{})
    union=build.get('deferredGeometry',{}).get('landcover',{}).get('nativeUnion',{})
    for session in [source,union]:
        if 'directory' in session:sessions.append(session)
    artifacts=[];seen=set()
    for session in sessions:
        directory=Path(session['directory']).resolve()
        if directory in seen:continue
        seen.add(directory)
        if not directory.is_relative_to((ROOT/'test-output').resolve()) or session.get('processAlive') is not False:raise ValueError('Native session is outside generated output or did not close')
        receipt=read(directory/'session.json');worker=read(directory/'worker.json')
        if receipt.get('status')!='complete' or worker.get('status')!='complete' or receipt.get('profileArtifactSha256')!=profile_sha or receipt.get('completedCalls')!=session.get('completedCalls') or worker.get('calls')!=session.get('completedCalls'):raise ValueError('Native session completion/profile accounting differs')
        helper=ROOT/'scripts'/('geometry-kernel-worker.py' if worker.get('operation')=='mixed' else 'landcover-union-worker.py')
        if session.get('helperSha256')!=pins.get(str(helper)) or sha(directory/'calls.jsonl')!=session.get('callsSha256'):raise ValueError('Native helper/call evidence differs')
        artifacts.extend(directory/name for name in ['session.json','worker.json','calls.jsonl'])
    return artifacts


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--family',choices=['cemeteries','landcover'],required=True)
    parser.add_argument('--input',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--work-directory',type=Path,required=True)
    parser.add_argument('--expected-parent-sha256')
    parser.add_argument('--bounds',default='world')
    parser.add_argument('--threads',type=hardware_policy.worker_argument,default='auto');parser.add_argument('--heap',default='2g')
    parser.add_argument('--join-threads',type=hardware_policy.worker_argument,default='auto');parser.add_argument('--finish-render-threads',type=hardware_policy.worker_argument,default='auto')
    parser.add_argument('--geometry-native-workers',type=hardware_policy.worker_argument,default='auto');parser.add_argument('--qa-threads',type=hardware_policy.worker_argument,default='auto')
    parser.add_argument('--job-memory-mib',type=int,default=32768)
    parser.add_argument('--nodemap-type',choices=['sparsearray','sortedtable'],default='sparsearray')
    parser.add_argument('--maximum-output-gib',type=float,default=2);parser.add_argument('--maximum-scratch-gib',type=float,default=8)
    parser.add_argument('--reserve-free-gib',type=float,default=64);parser.add_argument('--additional-reserved-gib',type=float,default=80)
    add_profile_options(parser)
    args=parser.parse_args();source=args.input.resolve();output=generated(args.output);work=generated(args.work_directory)
    options=profile_options(args)
    if not 64<=args.job_memory_mib<=49152:raise ValueError('Invalid shared worker/job budgets')
    if output.is_relative_to(work) or source==output or not __import__('re').fullmatch(r'[1-9][0-9]*[gm]',args.heap):raise ValueError('Invalid independent job paths/worker budget')
    if not 0<args.maximum_output_gib<=64 or not 0<args.maximum_scratch_gib<=128 or not 0<=args.reserve_free_gib<=1024 or not 0<=args.additional_reserved_gib<=1024:raise ValueError('Invalid independent job capacity budgets')
    work.mkdir(parents=True,exist_ok=True);output.parent.mkdir(parents=True,exist_ok=True)
    profile=work/'frozen-profile.jar';graph_keys.require_profile(profile)
    recipe=preparer.family_recipe(args.family,read(ROOT/'config/independent-osm-families.json'),ROOT/'config/osm-area-rules.json')
    source_manifest=Path(str(source)+'.source.json')
    with common.lock(work/'manager.lock'),common.lock(Path(str(output)+'.family.lock')):
        native=work/'native-run.json'
        if native.exists():
            old=read(native)
            if old.get('status')=='running' and common.alive(old['pid']):raise RuntimeError('Recorded family child is alive; do not start a second writer')
        with zipfile.ZipFile(profile) as archive:
            required={'org/releasablebasemaptiles/rbt/RbtMain.class','com/onthegomap/planetiler/VectorTile.class',
                      'org/releasablebasemaptiles/rbt/geometry/NativeGeometryWorkers.class',
                      'org/releasablebasemaptiles/rbt/geometry/ParallelFinishRenderer.class',
                      'org/releasablebasemaptiles/rbt/geometry/CompletionWorkQueue.class'}
            if not required<=set(archive.namelist()):raise ValueError('Stage a qualified parallel profile.jar into WORK/frozen-profile.jar before launching; the stable target is not the parallel candidate')
        controller=work/'frozen-controller.py'
        if controller.exists():
            if sha(controller)!=sha(Path(__file__)):raise ValueError('Frozen controller differs; retain evidence and select fresh work/output')
        else:shutil.copyfile(Path(__file__),controller)
        hardware_path=work/'hardware-plan.json'
        preset='landcover' if options['landcoverUnion']=='geos' or options['landcoverSimplifier']=='postgis' else 'core'
        hardware=hardware_policy.resolve_arguments(args,hardware_path,args.job_memory_mib,preset)
        execution={'joinThreads':args.join_threads,'finishRenderThreads':args.finish_render_threads,'geometryNativeWorkers':args.geometry_native_workers,'qaThreads':args.qa_threads,'jobMemoryMiB':args.job_memory_mib}
        print('WORKERS '+json.dumps(hardware['selected'],sort_keys=True),flush=True)
        state=read(source_manifest);initial=source.stat();source_sha=sha(source)
        validate_source(state,args.family,recipe,initial.st_size,source_sha,args.expected_parent_sha256)
        sdk=ROOT/'.tools/planetiler/planetiler-d88cf89.jar';java=java_executable(ROOT)
        if not java:raise ValueError('Initialize the pinned JDK')
        pins=[Path(__file__),controller,ROOT/'scripts/geometry-kernel-worker.py',ROOT/'scripts/lib/generated_files.py',ROOT/'scripts/lib/owned_process.py',ROOT/'scripts/prepare-independent-osm.py',ROOT/'scripts/prepare-base-osm.py',ROOT/'scripts/prepare-global-places.py',ROOT/'scripts/Run-Rbt.ps1',ROOT/'scripts/Measure-Rbt.ps1',ROOT/'scripts/Use-Toolchain.ps1',ROOT/'config/independent-osm-families.json',ROOT/'config/osm-area-rules.json',ROOT/'config/layer-contract.json',ROOT/'config/toolchain-lock.json',ROOT/'config/source-credits.json',source_manifest,profile,sdk]
        pins += [ROOT/'scripts/Start-IndependentFamily.ps1',ROOT/'scripts/Resolve-SharedJava.ps1',ROOT/'scripts/lib/java_toolchain_portable.py',Path(java),Path(java).parent.parent/'release']
        pins += sorted(p for p in (ROOT/'vendor/rbt-schema/import/osm').rglob('*') if p.is_file())
        pins += native_profile_pins(options)
        pins.append(ROOT/'scripts/lib/graph_keys.py')
        pins += [ROOT/'scripts/lib/hardware_policy.py',hardware_path]
        pins.append(ROOT/'config/source-geometry-exceptions.json')
        def hash_pins():
            with ThreadPoolExecutor(max_workers=hardware['selected']['hash_threads']) as pool:return dict(zip(map(str,pins),pool.map(sha,pins)))
        identities=hash_pins()
        signature={'family':args.family,'input':str(source),'sourceSha256':source_sha,'parentSourceSha256':state['parentSourceSha256'],'pins':identities,'heap':args.heap,'threads':args.threads,'nodemapType':args.nodemap_type,'bounds':args.bounds,'output':str(output),'workDirectory':str(work),'profileOptions':options,'execution':execution,'hardwarePlan':str(hardware_path)}
        digest=hashlib.sha256(json.dumps(signature,sort_keys=True).encode()).hexdigest();receipt=Path(str(output)+'.family.json')
        if output.exists():
            old=read(receipt) if receipt.exists() else {}
            if old.get('status')!='validated-family-development' or old.get('signatureSha256')!=digest or old.get('outputBytes')!=output.stat().st_size or old.get('outputSha256')!=sha(output):raise ValueError('Existing independent output has unverified/different provenance; retain evidence and choose a fresh output/work pair')
            for proof in old['artifacts']:
                if sha(Path(proof['path']))!=proof['sha256']:raise ValueError('Independent output evidence changed')
            print('CACHED '+str(output),flush=True);return
        run_id='ifamily_'+args.family+'_'+digest[:12];performance=ROOT/'test-output/performance'/run_id
        maximum=int(args.maximum_output_gib*1024**3);scratch=int(args.maximum_scratch_gib*1024**3);reserve=int((args.reserve_free_gib+args.additional_reserved_gib)*1024**3)
        pending=base.pending_download_bytes(ROOT/'config/auxiliary-sources.json');required=maximum+scratch+reserve+pending
        capacity={'checkedUtc':now(),'freeBytes':shutil.disk_usage(work).free,'maximumOutputBytes':maximum,'maximumScratchBytes':scratch,'reservedFreeBytes':int(args.reserve_free_gib*1024**3),'additionalReservedBytes':int(args.additional_reserved_gib*1024**3),'pendingCatalogBytes':pending,'requiredBytes':required}
        write(work/'capacity.json',capacity)
        if capacity['freeBytes']<required:raise RuntimeError('Independent generation capacity preflight failed')
        def guard():
            if shutil.disk_usage(work).free<reserve:raise RuntimeError('Independent job exhausted reserved free/concurrent-job headroom')
            if apparent_bytes(work)+apparent_bytes(performance)>scratch:raise RuntimeError('Independent family scratch budget exceeded')
            if output.exists() and output.stat().st_size>maximum:raise RuntimeError('Independent family output budget exceeded')
        def check_pins():
            if source.stat().st_size!=initial.st_size or source.stat().st_mtime_ns!=initial.st_mtime_ns or hash_pins()!=identities:raise RuntimeError('Independent source/config/code identity changed')
        environment=os.environ.copy();environment['RBT_HEAP']=args.heap;environment['RBT_PROFILE_ARTIFACT']=str(profile)
        arguments=['powershell.exe','-NoProfile','-ExecutionPolicy','Bypass','-File',ROOT/'scripts/Measure-Rbt.ps1','-RunId',run_id,'--layers='+','.join(recipe['completeLayers']),'--osm-path='+str(source),'--output='+str(output),'--bounds='+args.bounds,'--minzoom='+str(recipe.get('minzoom',9)),'--maxzoom='+str(recipe.get('maxzoom',13)),'--threads='+str(args.threads),'--nodemap-type='+args.nodemap_type,'--nodemap-storage=mmap']
        arguments += profile_arguments(options)+['--join-threads='+str(args.join_threads),'--finish-render-threads='+str(args.finish_render_threads),'--geometry-native-workers='+str(args.geometry_native_workers),'--geometry-job-memory-mib='+str(args.job_memory_mib)]
        run(arguments,work,'generate',environment,guard,ROOT);check_pins()
        build=Path(str(output)+'.build.json');metrics=performance/'metrics.json';build_state=read(build)
        verify_profile_options(build_state,options)
        verify_source_review_policy(build_state,identities[str(ROOT/'config/source-geometry-exceptions.json')])
        verify_execution(build_state,args)
        if build_state.get('status')!='partial-development' or build_state.get('processingFailures')!=0 or build_state.get('sdkGeometryFailureCount')!=0 or build_state.get('profileArtifactSha256')!=sha(profile) or build_state.get('osmSourceSha256')!=source_sha or build_state.get('osmParentSourceSha256')!=state['parentSourceSha256'] or set(build_state.get('enabledLayers',[]))!=set(recipe['completeLayers']) or read(metrics).get('exitCode')!=0:raise ValueError('Independent generation provenance/processing gate failed')
        report=work/'archive.validation.json'
        run([java,'-Xmx2g','--enable-native-access=ALL-UNNAMED','--sun-misc-unsafe-memory-access=allow','-cp',str(profile)+os.pathsep+str(sdk),'org.releasablebasemaptiles.rbt.ValidateArchive',output,report,'--threads',str(args.qa_threads)],work,'validate',environment,guard,ROOT)
        qa=read(report)
        if qa.get('status')!='pass' or qa.get('workers',{}).get('threads')!=args.qa_threads or qa.get('workers',{}).get('completed')!=qa.get('tiles'):raise ValueError('Independent full parallel archive QA failed')
        check_pins();guard()
        if sha(source)!=source_sha:raise ValueError('Independent source changed during generation')
        native_artifacts=native_evidence(build_state,identities,sha(profile))
        evidence=[{'path':str(path),'sha256':sha(path)} for path in [build,metrics,report,source_manifest,profile,controller,hardware_path,*native_artifacts]]
        write(receipt,{'status':'validated-family-development','parityAccepted':False,'execution':execution,'signatureSha256':digest,'signature':signature,'family':args.family,'sourceSelection':state['sourceSelection'],'parentSourceSha256':state['parentSourceSha256'],'output':str(output),'outputBytes':output.stat().st_size,'outputSha256':sha(output),'artifacts':evidence,'capacity':capacity,'completedUtc':now()})
        print('READY independent family '+str(output),flush=True)

if __name__=='__main__':main()
