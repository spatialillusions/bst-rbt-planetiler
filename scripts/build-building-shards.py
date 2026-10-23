"""Sequential, disk-guarded independent building shards and transactional assembly."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time

from lib.building_shards import Assembly, canonical, file_sha, validate_plan
from lib.java_toolchain import java_executable

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('rbt_shard_common',ROOT/'scripts/prepare-global-places.py')
common=importlib.util.module_from_spec(spec);spec.loader.exec_module(common)
base_spec=importlib.util.spec_from_file_location('rbt_base_capacity',ROOT/'scripts/prepare-base-osm.py')
base=importlib.util.module_from_spec(base_spec);base_spec.loader.exec_module(base)


def generated(path):
    path=path.resolve()
    if not path.is_relative_to((ROOT/'test-output').resolve()):raise ValueError('Managed building outputs/work must be under test-output')
    return path


def apparent_bytes(path):
    if not path.exists():return 0
    return sum(p.stat().st_size for p in path.rglob('*') if p.is_file())


def stop_owned(process,log):
    if process.poll() is not None:return
    if os.name=='nt':
        # This Popen handle belongs to the child created in this invocation;
        # never kill a PID merely recovered from a stale state file.
        result=subprocess.run(['taskkill','/PID',str(process.pid),'/T','/F'],capture_output=True,creationflags=subprocess.CREATE_NO_WINDOW,timeout=30)
        log.write(result.stdout+result.stderr)
    else:
        import signal
        os.killpg(process.pid,signal.SIGTERM)
    try:process.wait(timeout=10)
    except subprocess.TimeoutExpired:
        if os.name=='nt':process.kill()
        else:
            import signal
            os.killpg(process.pid,signal.SIGKILL)
        process.wait(timeout=10)


def run(arguments,work,stage,environment,guard):
    record=work/'native-run.json'
    previous=common.read(record) if record.exists() else {}
    if previous.get('status')=='running' and common.alive(previous['pid']):raise RuntimeError('Previous owned stage is still alive; do not start a second writer')
    guard()
    with (work/(stage+'.stdout.log')).open('ab') as stdout,(work/(stage+'.stderr.log')).open('ab') as stderr:
        process=subprocess.Popen(list(map(str,arguments)),cwd=ROOT,env=environment,stdout=stdout,stderr=stderr,
                                 creationflags=subprocess.CREATE_NO_WINDOW if os.name=='nt' else 0,start_new_session=os.name!='nt')
        state={'status':'running','stage':stage,'pid':process.pid,'arguments':list(map(str,arguments)),'startedUtc':common.now()};common.write(record,state)
        failure=None
        try:
            while process.poll() is None:
                guard();time.sleep(2)
            if process.returncode:raise RuntimeError(f'{stage} failed ({process.returncode}); inspect its logs')
            guard()
        except BaseException as error:
            failure=str(error);raise
        finally:
            stop_owned(process,stderr)
            state.update(status='failed' if failure or process.returncode else 'complete',exitCode=process.returncode,error=failure,completedUtc=common.now());common.write(record,state)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plan',type=Path,required=True)
    source=parser.add_mutually_exclusive_group(required=True)
    source.add_argument('--raw-manifest',type=Path)
    source.add_argument('--prepared-buildings',type=Path)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--work-directory',type=Path,required=True)
    parser.add_argument('--osm-input',type=Path,default=ROOT/'src/test/resources/fixtures/complete-river.osm.pbf')
    parser.add_argument('--heap',default='4g');parser.add_argument('--threads',type=int,default=6)
    parser.add_argument('--reserve-free-gib',type=float,default=64)
    parser.add_argument('--maximum-scratch-gib',type=float,default=16)
    parser.add_argument('--maximum-output-gib',type=float,default=64)
    args=parser.parse_args();plan_path=generated(args.plan);output=generated(args.output);work=generated(args.work_directory)
    if output.is_relative_to(work):raise ValueError('Final output must be outside the per-shard work directory')
    if not 1<=args.threads<=32 or not __import__('re').fullmatch(r'[1-9][0-9]*[gm]',args.heap):raise ValueError('Invalid worker/heap budget')
    if not 0<=args.reserve_free_gib<=1024 or not 0<args.maximum_scratch_gib<=256 or not 0<args.maximum_output_gib<=256:raise ValueError('Invalid disk budget')
    plan=common.read(plan_path);jobs=validate_plan(plan)
    work.mkdir(parents=True,exist_ok=True);output.parent.mkdir(parents=True,exist_ok=True)
    with common.lock(work/'manager.lock'),common.lock(Path(str(output)+'.assemble.lock')):
        native=work/'native-run.json'
        if native.exists():
            previous=common.read(native)
            if previous.get('status')=='running' and common.alive(previous['pid']):raise RuntimeError('Recorded stage is still alive; preserve the work/output lock')
        profile=work/'frozen-profile.jar'
        if not profile.exists():shutil.copyfile(ROOT/'target/planetiler-rbt-0.1.0-SNAPSHOT.jar',profile)
        sdk=ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
        java=java_executable(ROOT)
        if not java:raise ValueError('Initialize the pinned JDK first')
        pins=[Path(__file__),ROOT/'scripts/lib/building_shards.py',ROOT/'scripts/Run-Rbt.ps1',ROOT/'scripts/Measure-Rbt.ps1',ROOT/'scripts/Use-Toolchain.ps1',ROOT/'scripts/prepare-global-places.py',ROOT/'scripts/prepare-base-osm.py',ROOT/'config/layer-contract.json',ROOT/'config/source-credits.json',ROOT/'config/toolchain-lock.json',ROOT/'config/geo-environment-win-64.lock',ROOT/'config/auxiliary-sources.json',profile,sdk,plan_path]
        pins.extend([ROOT/'scripts/lib/java_toolchain.py',ROOT/'scripts/Resolve-SharedJava.ps1'])
        if args.raw_manifest:
            source_manifest=args.raw_manifest.resolve();pins.extend([source_manifest,ROOT/'config/native-geodesic-windows.json',ROOT/'.tools/geo/Library/bin/proj_9.dll',ROOT/'.tools/geo/Library/include/geodesic.h'])
        else:
            args.prepared_buildings=args.prepared_buildings.resolve();source_manifest=args.prepared_buildings.with_name('overture-buildings.source.json');pins.extend([source_manifest,args.prepared_buildings])
        identities={str(p):file_sha(p) for p in pins}
        frozen_source=common.read(source_manifest)
        if frozen_source.get('status')!='complete':raise ValueError('Building source manifest is incomplete')
        coverage=frozen_source.get('processingBounds');parent=plan['parentSourceBounds']
        if not coverage or len(coverage)!=4 or not (coverage[0]<=parent[0]<parent[2]<=coverage[2] and coverage[1]<=parent[1]<parent[3]<=coverage[3]):raise ValueError('Building source does not cover the entire plan parent')
        if args.prepared_buildings and (frozen_source.get('sha256')!=identities[str(args.prepared_buildings)] or frozen_source.get('bytes')!=args.prepared_buildings.stat().st_size):raise ValueError('Prepared building source SHA/size differs from provenance')
        def check_source():
            if args.raw_manifest:
                for item in frozen_source['files']:
                    path=Path(item['path']);stat=path.stat()
                    if stat.st_size!=item['bytes'] or stat.st_mtime_ns!=item['mtimeNs'] or file_sha(Path(str(path)+'.source.json'))!=item['downloadManifestSha256']:raise ValueError('Frozen raw building identity changed: '+str(path))
        check_source()
        signature={'pins':identities,'sourceMode':'raw-proj' if args.raw_manifest else 'prepared','heap':args.heap,'threads':args.threads}
        digest=hashlib.sha256(canonical(signature).encode()).hexdigest();partial=Path(str(output)+'.partial.mbtiles')
        final_manifest=Path(str(output)+'.build.json');pending=Path(str(final_manifest)+'.pending')
        if output.exists():
            state=common.read(final_manifest if final_manifest.exists() else pending) if final_manifest.exists() or pending.exists() else {}
            if state.get('signatureSha256')!=digest or state.get('outputBytes')!=output.stat().st_size or state.get('outputSha256')!=file_sha(output):raise ValueError('Existing output belongs to different/unverified preparation')
            if not final_manifest.exists():os.replace(pending,final_manifest)
            print('CACHED '+str(output),flush=True);return
        reserve=int(args.reserve_free_gib*1024**3);scratch=int(args.maximum_scratch_gib*1024**3);maximum=int(args.maximum_output_gib*1024**3)
        remaining=max(0,maximum-(partial.stat().st_size if partial.exists() else 0));outstanding=base.pending_download_bytes(ROOT/'config/auxiliary-sources.json');free=shutil.disk_usage(work).free
        capacity={'checkedUtc':common.now(),'freeBytes':free,'reservedFreeBytes':reserve,'maximumCurrentScratchBytes':scratch,'maximumOutputBytes':maximum,'remainingOutputBudgetBytes':remaining,'pendingCatalogBytes':outstanding,'requiredFreeBytes':reserve+scratch+remaining+outstanding}
        common.write(work/'capacity.json',capacity)
        if free<capacity['requiredFreeBytes']:raise RuntimeError('Capacity preflight failed; inspect capacity.json')
        def check_pins():
            for path,expected in identities.items():
                if file_sha(path)!=expected:raise RuntimeError('Frozen input/code changed: '+path)
        environment=os.environ.copy();environment['RBT_HEAP']=args.heap;environment['RBT_PROFILE_ARTIFACT']=str(profile)
        environment['PATH']=str(ROOT/'.tools/geo/Library/bin')+os.pathsep+environment.get('PATH','')
        classpath=str(profile)+os.pathsep+str(sdk);shards=work/'shards';shards.mkdir(exist_ok=True)
        current_performance=None
        def guard():
            if shutil.disk_usage(work).free<reserve:raise RuntimeError('Reserved free-space budget violated')
            size=apparent_bytes(shards)+(apparent_bytes(current_performance) if current_performance else 0)
            if size>scratch:raise RuntimeError('Current shard scratch budget exceeded')
            if partial.exists() and partial.stat().st_size>maximum:raise RuntimeError('Assembly output budget exceeded')
        with Assembly(partial,plan,signature) as assembly:
            assembly.verify_contents()
            completed=assembly.completed()
            for index,(job_id,job) in enumerate(jobs.items(),1):
                if job_id in completed:
                    for artifact in completed[job_id]['evidence'].get('artifacts',[]):
                        if file_sha(artifact['path'])!=artifact['sha256']:raise RuntimeError('Committed shard evidence changed: '+artifact['path'])
                    print(f'CACHED owner {index}/{len(jobs)} {job_id}',flush=True);continue
                selection=shards/(job_id+'.selection.json')
                if selection.exists() and common.read(selection)!=job['selection']:raise ValueError('Existing job selection differs')
                if not selection.exists():common.write(selection,job['selection'])
                candidate=shards/(job_id+'.mbtiles');build_manifest=Path(str(candidate)+'.build.json');report=shards/(job_id+'.validation.json')
                run_id='bldg_'+digest[:12]+'_'+job_id;current_performance=ROOT/'test-output/performance'/run_id
                guard();check_pins()
                if not candidate.exists():
                    arguments=['--layers=building_polygon','--osm-path='+str(args.osm_input.resolve()),'--output='+str(candidate),'--bounds='+','.join(map(str,job['processingBounds'])),'--minzoom='+str(plan['minzoom']),'--maxzoom='+str(plan['maxzoom']),'--threads='+str(args.threads),'--building-selection-file='+str(selection)]
                    arguments+=['--buildings-mode=raw','--building-area=proj','--buildings-manifest='+str(args.raw_manifest.resolve())] if args.raw_manifest else ['--buildings-path='+str(args.prepared_buildings)]
                    print(f'BUILD owner {index}/{len(jobs)} {job_id}',flush=True)
                    run(['powershell.exe','-NoProfile','-ExecutionPolicy','Bypass','-File',ROOT/'scripts/Measure-Rbt.ps1','-RunId',run_id,*arguments],work,'generate-'+job_id,environment,guard)
                state=common.read(build_manifest);metrics=current_performance/'metrics.json'
                if state.get('status')!='partial-development' or state.get('processingFailures')!=0 or state.get('profileArtifactSha256')!=file_sha(profile) or state.get('osmPbfSourceRead') is not False or state.get('buildingSelection',{}).get('sha256')!=file_sha(selection):raise ValueError('Shard generation evidence is incomplete/rejected')
                if common.read(metrics).get('exitCode')!=0:raise ValueError('Shard measurement did not record successful completion')
                run([java,'-Xmx2g','--enable-native-access=ALL-UNNAMED','--sun-misc-unsafe-memory-access=allow','-Drbt.profile.sha256='+file_sha(profile),'-cp',classpath,'org.releasablebasemaptiles.rbt.ValidateArchive',candidate,report,'--allow-empty-owned-building-shard'],work,'validate-'+job_id,environment,guard)
                if common.read(report).get('status') not in ('pass','pass-empty-owned-building-shard'):raise ValueError('Full shard archive validation did not pass')
                check_pins();proof={'archiveSha256':file_sha(candidate),'profileArtifactSha256':file_sha(profile),'artifacts':[{'path':str(p),'sha256':file_sha(p)} for p in [selection,build_manifest,report,metrics]]}
                owned=assembly.ingest(job_id,candidate,proof,maximum,guard)
                common.write(work/'progress.json',{'status':'running','completedOwners':len(assembly.completed()),'totalOwners':len(jobs),'latestOwner':job_id,'latestOwnedTiles':owned,'updatedUtc':common.now()})
                # Only the verified temporary archive created in this work tree
                # is removed; original inputs and durable evidence remain.
                if candidate.resolve().parent!=shards.resolve() or not candidate.resolve().is_relative_to(work):raise ValueError('Refusing cleanup outside owned shard directory')
                candidate.unlink();print(f'COMMITTED {job_id}: {owned} owned tiles',flush=True)
            check_pins();check_source();assembly.verify_contents();credits=common.read(ROOT/'config/source-credits.json');summary=assembly.finalize_metadata(credits['attribution'],credits['license'])
        final_report=work/'assembled.validation.json'
        run([java,'-Xmx2g','--enable-native-access=ALL-UNNAMED','--sun-misc-unsafe-memory-access=allow','-cp',classpath,'org.releasablebasemaptiles.rbt.ValidateArchive',partial,final_report],work,'validate-assembly',environment,guard)
        if common.read(final_report).get('status')!='pass':raise ValueError('Final assembled archive validation failed')
        check_pins();guard()
        state={'status':'partial-development','parityAccepted':False,'processingFailures':0,'signature':signature,'signatureSha256':digest,'scope':'Independent building_polygon layer only; other base layers and contours are absent','outputSha256':file_sha(partial),'outputBytes':partial.stat().st_size,'profileArtifactSha256':file_sha(profile),'ownership':summary,'sourceManifest':str(source_manifest),'sourceManifestSha256':file_sha(source_manifest),'validationReport':str(final_report),'validationReportSha256':file_sha(final_report),'capacity':capacity,'completedUtc':common.now()}
        common.write(pending,state);os.rename(partial,output);os.replace(pending,final_manifest)
        common.write(work/'progress.json',{'status':'complete','completedOwners':len(jobs),'totalOwners':len(jobs),'output':str(output),'updatedUtc':common.now()})
        print('READY '+str(output),flush=True)


if __name__=='__main__':main()
