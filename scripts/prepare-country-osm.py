"""Prepare a frozen country processing input with native memory/disk/dependency proof."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import sys
import time
from lib.country_osm import load_spec,input_identity,read,sha,verify_members
from lib.owned_process import run,now
from lib.windows_job import physical_memory

ROOT=Path(__file__).resolve().parents[1]
module=importlib.util.spec_from_file_location('country_existing_common',ROOT/'scripts/prepare-global-places.py');common=importlib.util.module_from_spec(module);module.loader.exec_module(common)


def io_environment(threads):
    if threads is not None and (type(threads) is not int or not 1 <= threads <= 32):
        raise ValueError('Country native I/O threads must be 1..32')
    environment=os.environ.copy()
    if threads is not None:
        environment.update(OSMIUM_POOL_THREADS=str(threads),OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING='true')
    return environment


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config',type=Path,required=True);parser.add_argument('--output',type=Path,required=True);parser.add_argument('--work-directory',type=Path,required=True)
    parser.add_argument('--maximum-output-gib',type=float,default=16);parser.add_argument('--maximum-work-gib',type=float,default=32);parser.add_argument('--maximum-context-gib',type=float,default=4)
    parser.add_argument('--reserve-free-gib',type=float,default=64);parser.add_argument('--additional-reserved-gib',type=float,default=80)
    parser.add_argument('--memory-mib',type=int,default=12288);parser.add_argument('--minimum-host-free-gib',type=float,default=8);parser.add_argument('--maximum-seconds',type=int,default=21600);parser.add_argument('--rehash-input',action='store_true')
    parser.add_argument('--io-threads',type=int,help='Explicit libosmium PBF input/output pool; recorded in new signatures')
    args=parser.parse_args();environment=io_environment(args.io_threads);spec=load_spec(args.config,ROOT);source=(ROOT/spec['input']).resolve();output=args.output.resolve();work=args.work_directory.resolve()
    if os.name!='nt':raise ValueError('Country preparation currently requires the tested Windows resource tier')
    if source==output or output.is_relative_to(work) or not work.is_relative_to((ROOT/'test-output').resolve()) or not any(output.is_relative_to((ROOT/p).resolve()) for p in ['test-data/extracts','test-output']):raise ValueError('Use separate generated country output/work paths')
    if not 0<args.maximum_output_gib<=64 or not 0<args.maximum_work_gib<=128 or not 0<args.maximum_context_gib<=16 or not 0<=args.reserve_free_gib<=1024 or not 0<=args.additional_reserved_gib<=1024 or not 256<=args.memory_mib<=16384 or not 0<=args.minimum_host_free_gib<=32 or not 30<=args.maximum_seconds<=21600:raise ValueError('Invalid country resource budget')
    work.mkdir(parents=True,exist_ok=True);output.parent.mkdir(parents=True,exist_ok=True);started=time.monotonic();initial=source.stat();maximum=int(args.maximum_output_gib*1024**3);scratch=int(args.maximum_work_gib*1024**3);reserve=int((args.reserve_free_gib+args.additional_reserved_gib)*1024**3)
    def guard():
        if time.monotonic()-started>args.maximum_seconds:raise RuntimeError('Country preparation deadline exceeded')
        if shutil.disk_usage(work).free<reserve:raise RuntimeError('Country job reached reserved free/concurrent-job disk headroom')
        resident=0
        for p in work.rglob('*'):
            try:
                if p.is_file():resident+=p.stat().st_size
            except FileNotFoundError:pass
        if resident>scratch:raise RuntimeError('Country scratch exceeded its budget')
        partial=work/'country.staging.osm.pbf'
        if partial.exists() and partial.stat().st_size>maximum:raise RuntimeError('Country output exceeded its budget')
        if physical_memory()['availablePhysicalBytes']<args.minimum_host_free_gib*1024**3:raise RuntimeError('Country job reached host physical-memory headroom')
        if (source.stat().st_size,source.stat().st_mtime_ns)!=(initial.st_size,initial.st_mtime_ns):raise RuntimeError('Frozen country parent changed')
    with common.lock(work/'manager.lock'),common.lock(Path(str(output)+'.prepare.lock')):
        native=work/'native-run.json'
        if native.exists() and (old:=read(native)).get('status')=='running' and common.alive(old['pid']):raise RuntimeError('Recorded country worker is live; do not start a duplicate')
        guard();identity=input_identity(source,spec['inputSha256'],spec['inputBytes'],args.rehash_input)
        osmium=ROOT/'.tools/geo/Library/bin/osmium.exe'
        paths=[Path(__file__),ROOT/'scripts/Start-CountryOsm.ps1',ROOT/'scripts/lib/country_osm.py', ROOT/'scripts/lib/storage_paths.py',ROOT/'scripts/lib/windows_job.py',ROOT/'scripts/run-windows-memory-bounded.py',ROOT/'scripts/lib/owned_process.py',ROOT/'scripts/prepare-global-places.py',ROOT/'scripts/check-osm-context.py',ROOT/'config/osm-area-rules.json',ROOT/'config/osm-relation-member-rules.json',ROOT/'config/geo-environment-win-64.lock',args.config.resolve(),ROOT/spec['outline']['path'],osmium]
        pins={str(p.resolve()):sha(p) for p in paths}
        signature={'kind':'country-validation-osm-v1','recipe':spec,'input':identity,'pins':pins,'memoryMiB':args.memory_mib,'maximumOutputBytes':maximum,'maximumWorkBytes':scratch,'maximumContextBytes':int(args.maximum_context_gib*1024**3),'reservedFreeBytes':reserve,'minimumHostFreeBytes':int(args.minimum_host_free_gib*1024**3)}
        if args.io_threads is not None:
            signature.update(ioThreads=args.io_threads,ioEnvironment={key:environment[key] for key in ['OSMIUM_POOL_THREADS','OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING']})
        digest=hashlib.sha256(json.dumps(signature,sort_keys=True).encode()).hexdigest();manifest=Path(str(output)+'.source.json');pending=Path(str(manifest)+'.pending');staging=work/'country.staging.osm.pbf'
        def check_pins():
            guard()
            if any(sha(Path(p))!=v for p,v in pins.items()):raise RuntimeError('Pinned country recipe/helper/tool changed')
        def restore(state):
            for suffix,key in [('.area-check.json','mappedAreaRelationReferences'),('.river-check.json','waterwayRelationReferences')]:
                p=Path(str(output)+suffix)
                if p.exists() and read(p)!=state[key]:raise ValueError('Country member sidecar changed')
                if not p.exists():common.write(p,state[key])
        if output.exists():
            state=read(manifest if manifest.exists() else pending) if manifest.exists() or pending.exists() else {}
            if state.get('status')!='complete' or state.get('signatureSha256')!=digest or output.stat().st_size!=state.get('bytes') or sha(output)!=state.get('sha256'):raise ValueError('Existing country output has different/unverified provenance; preserve it and choose fresh paths')
            for proof in state['artifacts']:
                if sha(Path(proof['path']))!=proof['sha256']:raise ValueError('Country extraction evidence changed')
            verify_members(state['mappedAreaRelationReferences'],state['waterwayRelationReferences'],state['sha256']);restore(state);check_pins()
            if not manifest.exists():os.replace(pending,manifest)
            print('CACHED country '+str(output),flush=True);return
        capacity={'checkedUtc':now(),'freeBytes':shutil.disk_usage(work).free,'maximumOutputBytes':maximum,'maximumWorkBytes':scratch,'reservedFreeBytes':reserve,'requiredBytes':maximum+scratch+reserve,'host':physical_memory(),'aggregateStageCommitLimitBytes':args.memory_mib*1024**2,'scope':'Extraction and dependency verification only; not full-country generator capacity'}
        common.write(work/'capacity.json',capacity)
        if capacity['freeBytes']<capacity['requiredBytes']:raise RuntimeError('Country preparation capacity preflight failed')
        checkpoint=work/'extraction.complete.json'
        def stage(name,command):
            receipt=work/(name+'.memory.json')
            if receipt.exists():receipt=work/(name+'-'+__import__('uuid').uuid4().hex+'.memory.json')
            budget=max(2,int(args.maximum_seconds-(time.monotonic()-started)))
            run([sys.executable,ROOT/'scripts/run-windows-memory-bounded.py','--memory-mib',args.memory_mib,'--seconds',budget,'--receipt',receipt,'--',*command],work,name,environment,guard,ROOT)
            proof=read(receipt)
            if proof.get('status')!='complete' or proof.get('kernel',{}).get('aggregateCommitLimitBytes')!=args.memory_mib*1024**2 or proof['kernel']['limitFlags']!=0x2200:raise RuntimeError('Country native resource proof failed')
            check_pins();return receipt
        started_utc=now();proofs=[]
        if checkpoint.exists():
            saved=read(checkpoint)
            if saved.get('signatureSha256')!=digest or not staging.exists() or staging.stat().st_size!=saved.get('bytes') or sha(staging)!=saved.get('sha256'):raise ValueError('Country extraction checkpoint changed; preserve old work and choose fresh paths')
            for p in saved['artifacts']:
                if sha(Path(p['path']))!=p['sha256']:raise ValueError('Country extraction checkpoint evidence changed')
            proofs += [Path(p['path']) for p in saved['artifacts']]
            print('REUSED verified country extraction',flush=True)
        else:
            if staging.exists():raise ValueError('Unverified country staging exists; preserve it and use fresh work')
            native_config=work/'osmium-config.json';common.write(native_config,{'directory':str(work),'extracts':[{'output':staging.name,'bbox':spec['processingBounds'],'description':spec['id']+' complete required-member processing rectangle'}]})
            print('EXTRACT country '+spec['id'],flush=True)
            proof=stage('extract',[osmium,'extract','--config',native_config,'--strategy','smart','--option','types=multipolygon,boundary,waterway','--set-bounds','--verbose','--no-progress',source])
            if staging.stat().st_size>maximum:raise RuntimeError('Country extraction exceeds output budget')
            proofs += [proof,native_config];common.write(checkpoint,{'status':'verified-native-extraction','signatureSha256':digest,'bytes':staging.stat().st_size,'sha256':sha(staging),'artifacts':[{'path':str(p),'sha256':sha(p)} for p in proofs]})
        if staging.stat().st_size>maximum:raise RuntimeError('Country extraction exceeds output budget')
        proofs.append(stage('node-references',[osmium,'check-refs',staging]))
        proofs.append(stage('context',[sys.executable,ROOT/'scripts/check-osm-context.py',staging,'--work-directory',work/'context','--maximum-database-gib',args.maximum_context_gib]))
        proofs.append(stage('fileinfo',[osmium,'fileinfo','--extended','--json',staging]))
        info=read(work/'fileinfo.stdout.log');digest_out=sha(staging);area=read(Path(str(staging)+'.area-check.json'));river=read(Path(str(staging)+'.river-check.json'));verify_members(area,river,digest_out)
        check_pins();state={'status':'complete','kind':'country-validation-osm-v1','id':spec['id'],'signature':signature,'signatureSha256':digest,'inputSha256':identity['sha256'],'parentSourceSha256':identity['sha256'],'inputBytes':identity['bytes'],'path':str(output),'bytes':staging.stat().st_size,'sha256':digest_out,'processingBounds':spec['processingBounds'],'comparisonBounds':spec['comparisonBounds'],'countryOutline':spec['outline'],'nodeReferences':'complete','mappedAreaRelationReferences':area,'waterwayRelationReferences':river,'fileInfo':info,'spatialContext':{'scope':spec['spatialContext'],'globalClosureProven':False,'note':'Required member completeness does not establish transitive dissolve/rank/containment closure.'},'capacity':capacity,'artifacts':[{'path':str(p),'sha256':sha(p)} for p in [*proofs,work/'fileinfo.stdout.log',checkpoint]],'startedUtc':started_utc,'completedUtc':now()}
        common.write(pending,state);os.rename(staging,output);restore(state);os.replace(pending,manifest)
        print('READY country '+str(output)+' '+digest_out,flush=True)


if __name__=='__main__':main()
