"""Versioned 54-layer core controller: verified inputs, C: nodes and V10 policy.

Windows native execution is qualified separately from portable proof helpers.
Preserve failed namespaces. A validated publication may be checked/reused.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import ctypes
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import sys
import time
import traceback

from lib import core_family_v5 as core
from lib import hardware_policy
from lib import numpy_runtime_v1 as numpy_runtime
from lib import residency_workers_v1 as residency_workers
from lib.receipt_publication_v1 import ReceiptReporter
from lib import guarded_file_copy_v1
from lib import jvm_policy_v1 as jvm
from lib import military_core as military
from lib import rbt_cache_launch_v10 as launcher
from lib import windows_cache_policy_v1 as policy
from lib import windows_mapped_residency_v1 as observer
from lib.country_osm import bounds,contains,read,sha
from lib.java_toolchain_portable import java_executable
from lib.owned_process import now,run
from lib.windows_large_job import LargeMemoryJob

ROOT=Path(__file__).resolve().parents[1];GIB=1024**3
spec=importlib.util.spec_from_file_location('qualified_parallel_core',ROOT/'scripts/build-country-core-parallel.py')
legacy=importlib.util.module_from_spec(spec);spec.loader.exec_module(legacy)


def write(path,value):
    temporary=Path(str(path)+'.tmp');temporary.write_text(json.dumps(value,indent=2)+'\n',encoding='utf-8',newline='\n');os.replace(temporary,path)


def recipe_request(args):
    return {k:str(v.resolve()) if isinstance(v,Path) else v for k,v in vars(args).items() if k!='preflight_only'}


def preflight(args):
    """Run only under the unchanged ordinary eight-GiB supervised worker."""
    source=args.input.resolve();profile=args.work_directory.resolve()/'frozen-profile.jar'
    state=read(str(source)+'.source.json')
    actual=core.verify_country(source,state,args.expected_parent_sha256,sha(ROOT/'config/osm-area-rules.json'))
    selected=military.source_inventory(ROOT,args.disdi_path,args.disdi_manifest)
    inventory=core.auxiliary_inventory(ROOT,selected,threads=4)
    dam=core.verify_dam(args.dam_context.resolve(),core.dam_identity(ROOT,actual['sha256'],profile,'reference-2026-09',args.jts_graph_keys))
    emission=bounds(list(map(float,args.bounds.split(',')))) if args.bounds else state['processingBounds']
    if not contains(state['processingBounds'],emission):raise ValueError('Emission exceeds complete OSM processing context')
    report={'status':'pass','input':actual,'sourceState':state,'auxiliaryInventory':inventory,'damContext':dam,
            'bounds':emission,'militarySource':selected,'completedUtc':now()}
    path=args.work_directory/'preflight.json'
    if path.exists():raise ValueError('Preserve previous preflight')
    write(path,report);print('PASS complete input/context and',len(inventory),'global auxiliary groups',flush=True)


def parser():
    p=argparse.ArgumentParser(description=__doc__)
    for flag in ('input','profile','dam-context','output','work-directory'):p.add_argument('--'+flag,type=Path,required=True)
    p.add_argument('--expected-parent-sha256',required=True);p.add_argument('--bounds')
    p.add_argument('--node-scratch',type=Path);p.add_argument('--node-map',choices=('sparsearray','array','sortedtable'),default='sparsearray')
    p.add_argument('--jvm-policy',choices=jvm.POLICIES,default='g1-return-v1')
    p.add_argument('--heap',default='20g');p.add_argument('--memory-mib',type=int,default=32768)
    for name in hardware_policy.FIELDS:p.add_argument('--'+name.replace('_','-'),type=hardware_policy.worker_argument,default='auto')
    p.add_argument('--jts-graph-keys',choices=('legacy','uniform'),default='uniform')
    p.add_argument('--disdi-path',type=Path,default=ROOT/'test-data/prepared/adapters/disdi-raw-linear-v1/selected.gpkg')
    p.add_argument('--disdi-manifest',type=Path,default=ROOT/'test-data/prepared/adapters/disdi-raw-linear-v1/selected.source.json')
    p.add_argument('--maximum-seconds',type=int,default=43200)
    p.add_argument('--maximum-output-gib',type=int,default=64);p.add_argument('--maximum-scratch-gib',type=int,default=128)
    p.add_argument('--node-maximum-gib',type=int,default=64);p.add_argument('--reserve-free-gib',type=int,default=64)
    p.add_argument('--additional-reserved-gib',type=int,default=80);p.add_argument('--node-reserve-free-gib',type=int,default=64)
    p.add_argument('--maximum-join-records',type=int,default=100000000);p.add_argument('--maximum-dam-dependency-records',type=int,default=5000000)
    p.add_argument('--preflight-only',action='store_true',help=argparse.SUPPRESS)
    return p


def main():
    args=parser().parse_args()
    if os.name!='nt':raise ValueError('This native controller currently requires Windows; portable proof helpers are separate')
    work=legacy.generated(args.work_directory);output=legacy.generated(args.output);source=args.input.resolve()
    if work==output or output.is_relative_to(work) or work.is_relative_to(output) or source.is_relative_to(work) or source==output:
        raise ValueError('Use disjoint generated work/output and retained input')
    heap=hardware_policy.heap_mib(args.heap)
    if heap%1024 or not 512<=heap<args.memory_mib or not 4096<=args.memory_mib<=45056 or not 30<=args.maximum_seconds<=86400:
        raise ValueError('Invalid whole-GiB heap, aggregate or overall deadline')
    for value,lo,hi in ((args.maximum_output_gib,1,256),(args.maximum_scratch_gib,1,512),(args.node_maximum_gib,1,256),
        (args.reserve_free_gib,8,1024),(args.node_reserve_free_gib,8,1024),(args.additional_reserved_gib,0,1024),
        (args.maximum_join_records,1,1000000000),(args.maximum_dam_dependency_records,1,100000000)):
        if not lo<=value<=hi:raise ValueError('Invalid explicit disk/record budget')
    if sha(args.profile) not in launcher.PROFILES:raise ValueError('Profile is not the qualified registry/renderer artifact')
    legacy.require_parallel_profile(args.profile);military.require_profile(args.profile)
    if args.preflight_only:preflight(args);return
    requested=recipe_request(args);receipt=Path(str(output)+'.core.json')
    if work.exists() or output.exists() or receipt.exists():
        if not output.is_file() or not receipt.is_file() or read(receipt).get('request')!=requested:
            raise ValueError('Existing/unverified/different core run; preserve it and use a fresh namespace')
        from lib.family_proofs_v6 import inspect_family
        old=read(receipt);expected=old['signature']['pins']
        actual=legacy.hash_paths([source,*map(Path,expected)],4)
        if actual.pop(str(source))!=old['signature']['sourceSha256'] or actual!=expected:
            raise ValueError('Cached core source/runtime changed')
        family=inspect_family(output,sha,sha(ROOT/'config/layer-contract.json'),sha(ROOT/'config/source-credits.json'))
        if family['kind']!='country-core-family':raise ValueError('Cached core has wrong ownership')
        print('CACHED version-five core '+str(output));return
    host=policy.collect_host_sample()
    if args.memory_mib*1024**2+26*GIB>host['physicalBytes'] or host['availablePhysicalBytes']<8*GIB:
        raise ValueError('Manager overhead/job plus unchanged host/concurrent reservations do not fit')
    # Parent bounds include controller overhead and kill descendants if this
    # controller exits. The V10 child owns the exclusive >16-GiB slot and its
    # stricter generation cap/cache policy; the ordinary QA worker stays 4 GiB.
    manager_job=LargeMemoryJob(args.memory_mib*1024**2)
    started=time.monotonic();deadline=started+args.maximum_seconds;work.mkdir(parents=True)
    output.parent.mkdir(parents=True,exist_ok=True);profile=work/'frozen-profile.jar';shutil.copyfile(args.profile,profile)
    hardware=hardware_policy.resolve_arguments(args,work/'hardware-plan.json',args.memory_mib)
    execution=legacy.execution_controls(args);options=legacy.profile_options(args.jts_graph_keys,'original')
    runtime=military.freeze_runtime(ROOT,work);state={'status':'starting','startedUtc':now(),'request':requested,'stages':[]}
    reporter=ReceiptReporter(work/'manager-state.json');memory_reporter=ReceiptReporter(work/'manager.memory.json')
    telemetry_count=0;last_telemetry=0;stats={};generating=False;maximum=args.maximum_output_gib*GIB
    reserve=(args.reserve_free_gib+args.additional_reserved_gib)*GIB
    capacity={'freeAtStartBytes':shutil.disk_usage(work).free,'requiredBytes':(2*args.maximum_output_gib+args.maximum_scratch_gib)*GIB+reserve+256*1024**2}
    write(work/'capacity.json',capacity)
    if capacity['freeAtStartBytes']<capacity['requiredBytes']:raise ValueError('Core and publication-copy disk budget does not fit')

    def guard():
        nonlocal last_telemetry,telemetry_count
        reporter.poll();memory_reporter.poll()
        if time.monotonic()>deadline:raise TimeoutError('Overall core controller deadline exceeded')
        if shutil.disk_usage(work).free<reserve:raise RuntimeError('Core D: reserve reached')
        if any((p.stat().st_size,p.stat().st_mtime_ns)!=value for p,value in stats.items()):raise RuntimeError('Frozen core input/runtime changed')
        generated=work/'generation/output.mbtiles';partial=Path(str(output)+'.partial')
        if any(p.exists() and p.stat().st_size>maximum for p in (generated,partial,output)):raise RuntimeError('Core output byte limit exceeded')
        if time.monotonic()-last_telemetry>=1:
            record={'utc':now(),'seconds':time.monotonic()-started,'stage':state['status'],'kernel':manager_job.snapshot()}
            # Query our own process-tree job directly. A conventional Python
            # reader of the live JSON receipt can deny Windows delete sharing
            # and race the enforcer's atomic replacement of that receipt.
            class Accounting(ctypes.Structure):
                _fields_=[(n,ctypes.c_int64) for n in ('user','kernel','periodUser','periodKernel')]+[
                    (n,ctypes.c_uint32) for n in ('faults','totalProcesses','activeProcesses','terminatedProcesses')]
            accounting=Accounting()
            if not manager_job.kernel.QueryInformationJobObject(manager_job.handle,1,ctypes.byref(accounting),ctypes.sizeof(accounting),None):
                raise ctypes.WinError(ctypes.get_last_error())
            record['treeCpu']={'userSeconds':accounting.user/10000000,'kernelSeconds':accounting.kernel/10000000,
                'pageFaults':accounting.faults,'activeProcesses':accounting.activeProcesses,'totalProcesses':accounting.totalProcesses}
            if telemetry_count>=100000:raise RuntimeError('Telemetry record budget exceeded')
            with (work/'telemetry.jsonl').open('a',encoding='utf-8',newline='\n') as f:f.write(json.dumps(record)+'\n')
            telemetry_count+=1;last_telemetry=time.monotonic()

    def stage(name,command):
        state['status']=name;reporter.publish(state);before=time.monotonic()
        run(command,work,name,os.environ.copy(),guard,ROOT)
        state['stages'].append({'name':name,'seconds':time.monotonic()-before,'exitCode':0})
        reporter.publish(state)

    try:
        # Preflight uses the ordinary guard. No controller flag can weaken it.
        preflight_command=[sys.executable,ROOT/'scripts/run-windows-large-job.py','--memory-mib','8192','--seconds',args.maximum_seconds,
            '--receipt',work/'preflight.memory.json','--',sys.executable,Path(__file__),*sys.argv[1:],'--preflight-only']
        stage('preflight',preflight_command);prepared=read(work/'preflight.json');source_state=prepared['sourceState']
        if read(work/'preflight.memory.json').get('status')!='complete':raise ValueError('Core preflight resource proof failed')
        inventory=prepared['auxiliaryInventory'];layers=core.core_layers(ROOT/'config/layer-contract.json')
        java=java_executable(ROOT)
        paths=[Path(__file__),ROOT/'scripts/build-country-core-parallel.py',ROOT/'scripts/run-rbt-cache-launch-v10.py',
            ROOT/'scripts/run-windows-large-job.py',Path(sys.executable),java,java.parent.parent/'release',profile,ROOT/'.tools/planetiler/planetiler-d88cf89.jar',
            work/'hardware-plan.json',work/'preflight.json',Path(str(source)+'.source.json'),args.dam_context.resolve(),Path(str(args.dam_context.resolve())+'.source.json')]
        numpy_paths,numpy_metadata=numpy_runtime.paths()
        paths += numpy_paths
        paths += [p for p in (ROOT/'scripts/lib').glob('*.py')]
        paths += list((ROOT/'config').glob('*.json'))+list((ROOT/'vendor/rbt-schema/import').rglob('*.yml'))
        paths += [Path(item['path']) for group in inventory for item in (group['manifest'],*group['files'])]
        paths += [Path(prepared['militarySource']['rawPreparation']['path']),*military.runtime_paths(runtime)]
        paths += [Path(a['path']) for a in source_state['artifacts']]
        paths=list(dict.fromkeys(p.resolve() for p in paths));pins=legacy.hash_paths(paths,hardware['selected']['hash_threads'])
        signature={'kind':'country-core-family-v5','input':str(source),'sourceSha256':prepared['input']['sha256'],
            'parentSourceSha256':args.expected_parent_sha256,'execution':execution,'layers':layers,'processingBounds':source_state['processingBounds'],
            'bounds':prepared['bounds'],'heap':args.heap,'threads':args.threads,'nodemapType':args.node_map,'nodemapStorage':'mmap',
            'jvmPolicy':args.jvm_policy,'profileOptions':options,'damContext':prepared['damContext'],'memoryMiB':args.memory_mib,
            'maximumSeconds':args.maximum_seconds,'minimumHostFreeMiB':8192,'output':str(output),'workDirectory':str(work),'pins':pins,
            'numpyRuntime':numpy_metadata,'residencyWorkerPlan':residency_workers.select(hardware['hardware']),
            'military':{'mode':'original','source':prepared['militarySource'],'runtime':runtime},'hardwarePlan':hardware,
            'nodeScratch':str(args.node_scratch.resolve()) if args.node_scratch else None}
        write(work/'request.json',signature)
        def file(name):return next(group['files'][0]['path'] for group in inventory if group['id']==name)
        arguments=legacy.profile_arguments(options)+legacy.execution_arguments(execution)
        scalar={flag[2:].split('=',1)[0]:flag.split('=',1)[1] for flag in arguments}
        scalar.update(layers=','.join(layers),bounds=','.join(map(str,prepared['bounds'])),minzoom='0',maxzoom='13',threads=str(args.threads),
            region='country-core',**{'max-join-records':str(args.maximum_join_records),'max-dam-dependency-records':str(args.maximum_dam_dependency_records)})
        source_options={'dam-context':str(args.dam_context.resolve()),'disdi-path':file('disdi'),
            'disdi-manifest':prepared['militarySource']['manifest']['path'],'nga-places-path':file('nga_geonames_populated_places'),
            'nga-places-manifest':str((ROOT/'test-data/auxiliary/nga-rest/global/populated_places/records.source.json').resolve()),
            'nga-places-index':file('nga_places_index'),'hydrographic-path':file('hydrographic_labels')}
        def pin(path):p=Path(path).resolve();return {'path':str(p),'sha256':pins[str(p)]}
        launch={'schema':'rbt-cache-launch-v10','profile':pin(profile),'sourceMode':'osm-path','input':{'path':str(source),'sha256':prepared['input']['sha256']},
            'workRoot':str(work/'generation'),'options':scalar,'sources':{k:pin(v) for k,v in source_options.items()},
            'additionalPins':[{'path':p,'sha256':h} for p,h in pins.items()]+[{'path':str(work/'request.json'),'sha256':sha(work/'request.json')}],
            'nodeMap':args.node_map,'jvmPolicy':args.jvm_policy,'heapMiB':heap,'memoryMiB':args.memory_mib,'seconds':args.maximum_seconds,
            'minimumFreeBytes':reserve+maximum,'maximumWorkBytes':(args.maximum_output_gib+args.maximum_scratch_gib)*GIB,
            'nodeScratch':{'root':str(args.node_scratch.resolve()),'minimumFreeBytes':args.node_reserve_free_gib*GIB,'maximumBytes':args.node_maximum_gib*GIB} if args.node_scratch else None}
        launcher.parse_request(launch);write(work/'launch.request.json',launch)
        stats={p:(p.stat().st_size,p.stat().st_mtime_ns) for p in [source,*paths,work/'request.json',work/'launch.request.json']}
        generating=True;stage('generate',[sys.executable,ROOT/'scripts/run-rbt-cache-launch-v10.py','--request',work/'launch.request.json','--receipt',work/'generate.memory.json']);generating=False
        generated=work/'generation/output.mbtiles';build=read(str(generated)+'.build.json')
        core.verify_build(build,signature,inventory,sha(profile),sha(ROOT/'config/layer-contract.json'),sha(ROOT/'config/source-credits.json'))
        native=military.verify_native(build,signature,expected_root=work/'generation/native/shared-native-pool')
        java=java_executable(ROOT);sdk=ROOT/'.tools/planetiler/planetiler-d88cf89.jar';qa=work/'archive.validation.json'
        stage('validate',[sys.executable,ROOT/'scripts/run-windows-large-job.py','--memory-mib','4096','--seconds',args.maximum_seconds,
            '--receipt',work/'validate.memory.json','--',java,'-Xmx2g','--enable-native-access=ALL-UNNAMED','-cp',str(profile)+os.pathsep+str(sdk),
            'org.releasablebasemaptiles.rbt.ValidateArchive',generated,qa,'--threads',args.qa_threads])
        validation=read(qa);legacy.verify_parallel_qa(validation,execution)
        if validation.get('status')!='pass' or validation.get('errors')!=0 or validation.get('archiveBytes')!=generated.stat().st_size or not set(validation.get('layers',{}))<=set(layers):raise ValueError('Full core QA failed')
        guard();actual=legacy.hash_paths([source,*paths],hardware['selected']['hash_threads'])
        if actual.pop(str(source))!=signature['sourceSha256'] or actual!=pins:raise ValueError('Core source/runtime changed after generation/QA')
        before=time.monotonic();partial=Path(str(output)+'.partial')
        copied=guarded_file_copy_v1.copy(generated,partial,maximum_bytes=maximum,guard=guard)
        audit=launcher.PinAudit({partial:copied['sha256']})
        try:
            while not audit.poll():guard();time.sleep(.05)
            if audit.error is not None:raise RuntimeError('Publication disk hash failed') from audit.error
        finally:audit.cancelled.set()
        guard();os.rename(partial,output);shutil.copyfile(str(generated)+'.build.json',str(output)+'.build.json')
        metrics={'exitCode':0,'stages':state['stages'],'publicationSeconds':time.monotonic()-before,'buildSeconds':None,
                 'scope':'Combined capacity recipe; generation resource includes source audits and SDK stages; see Java logs and telemetry'}
        write(work/'metrics.json',metrics)
        state.update(status='complete',completedUtc=now())
        if not memory_reporter.finish({'status':'complete','kernel':manager_job.snapshot(),'controllerOverheadAllowanceBytes':256*1024**2}):raise RuntimeError('Controller memory receipt publication failed')
        if not reporter.finish(state):raise RuntimeError('Controller state publication failed')
        artifacts=[work/name for name in ('request.json','launch.request.json','hardware-plan.json','preflight.json','preflight.memory.json',
            'generate.memory.json','generate.memory.json.publication.json','validate.memory.json','manager.memory.json','manager.memory.json.publication.json','manager-state.json','manager-state.json.publication.json','archive.validation.json','metrics.json','telemetry.jsonl')]
        artifacts += [profile,Path(str(output)+'.build.json'),Path(str(source)+'.source.json'),work/'generation/java.stdout.log',work/'generation/java.stderr.log',*native]
        artifacts += [Path(row['snapshot']) for row in runtime['files'].values()]
        artifact_pins=legacy.hash_paths(artifacts,hardware['selected']['hash_threads'])
        result={'status':'validated-core-family-development','parityAccepted':False,'request':requested,'signature':signature,
            'signatureSha256':hashlib.sha256(json.dumps(signature,sort_keys=True).encode()).hexdigest(),'output':str(output),
            'outputBytes':output.stat().st_size,'outputSha256':copied['sha256'],'auxiliaryInventory':inventory,'sourceContext':source_state['spatialContext'],
            'execution':execution,'artifacts':[{'path':p,'sha256':h} for p,h in artifact_pins.items()],'capacity':capacity,'completedUtc':now()}
        core.publication_context(result,build,layers,sha(ROOT/'config/layer-contract.json'),sha(ROOT/'config/source-credits.json'))
        write(receipt,result)
        print('READY verified version-five core '+str(output),flush=True)
    except BaseException as error:
        state.update(status='failed',exitCode=1,error=repr(error),traceback=traceback.format_exc(),completedUtc=now())
        try:reporter.finish(state)
        except BaseException:traceback.print_exc()
        try:memory_reporter.finish({'status':'failed','kernel':manager_job.snapshot(),'error':repr(error)})
        except BaseException:traceback.print_exc()
        raise


if __name__=='__main__':main()
