"""Compose validated disjoint layer families with bounded CPU workers.

Run under run-windows-large-job.py (8 GiB initially). This version retains
legacy producer/helpers unchanged and requires an explicitly frozen parallel
validator profile. Every source proof and opaque Layer payload is conserved.

This creates a development archive. It does not establish reference parity or
extend any family's geographic/source context. Incomplete work is retained;
choose a fresh output/work pair after failure.
"""
import argparse
import importlib.util
import json
import os
from pathlib import Path
import shutil
from concurrent.futures import ThreadPoolExecutor

from lib.family_proofs_v7 import inspect_family
from lib.owned_process import run
from lib.java_toolchain_portable import java_executable

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('rbt_common',ROOT/'scripts/prepare-global-places.py')
common=importlib.util.module_from_spec(spec);spec.loader.exec_module(common)
sha=common.sha;read=common.read;write=common.write

def generated(path):
    path=path.resolve();allowed=(ROOT/'test-output').resolve()
    if path==allowed or not path.is_relative_to(allowed):raise ValueError('Merge artifacts must be inside test-output, excluding its root')
    return path

def metadata(sources):
    layers=[];attributions=set();licenses=set();bounds=[];lo=13;hi=0
    for source in sources:
        current=source['metadata'];layers.extend(source['vectors']);attributions.add(current.get('attribution',''));licenses.add(current.get('license',''))
        box=list(map(float,current['bounds'].split(',')))
        if len(box)!=4 or not -180<=box[0]<=box[2]<=180 or not -90<=box[1]<=box[3]<=90:raise ValueError('Invalid family coverage bounds')
        bounds.append(box);lo=min(lo,int(current['minzoom']));hi=max(hi,int(current['maxzoom']))
    coverage=[{'layers':s['layers'],'bounds':s['metadata']['bounds'],'minzoom':s['metadata']['minzoom'],'maxzoom':s['metadata']['maxzoom'],'context':s['context']} for s in sources]
    box=[min(b[0] for b in bounds),min(b[1] for b in bounds),max(b[2] for b in bounds),max(b[3] for b in bounds)]
    return {'name':'Planetiler RBT development family assembly','format':'pbf','type':'baselayer','version':'0.1.0','minzoom':str(lo),'maxzoom':str(hi),'bounds':','.join(map(str,box)),
            'center':f'{(box[0]+box[2])/2},{(box[1]+box[3])/2},{lo}','json':json.dumps({'vector_layers':sorted(layers,key=lambda row:row['id'])}),
            'attribution':' | '.join(sorted(attributions-{''})),'license':json.dumps(sorted(licenses-{''})),
            'rbt:status':'partial-development','rbt:assembly':'disjoint-layer-payload-conservation','rbt:implemented_layers':','.join(sorted(l['id'] for l in layers)),
            'rbt:declared_layers':','.join(sorted(name for source in sources for name in source['layers'])),
            'rbt:family_coverage':json.dumps(coverage),'rbt:known_gaps':'Coverage differs by family; inspect rbt:family_coverage. Other layers/contours absent. Reference parity is unapproved.'}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input',type=Path,action='append',required=True)
    parser.add_argument('--output',type=Path,required=True);parser.add_argument('--work-directory',type=Path,required=True)
    parser.add_argument('--threads',type=int,default=8)
    parser.add_argument('--validator-profile',type=Path,required=True)
    parser.add_argument('--maximum-output-gib',type=float,default=8);parser.add_argument('--maximum-scratch-gib',type=float,default=2)
    parser.add_argument('--reserve-free-gib',type=float,default=64);parser.add_argument('--additional-reserved-gib',type=float,default=80)
    args=parser.parse_args();output=generated(args.output);work=generated(args.work_directory)
    if not 1<=args.threads<=32:raise ValueError('Worker count must be 1..32')
    if len(args.input)<2 or len(args.input)>64 or output.is_relative_to(work) or work.is_relative_to(output):raise ValueError('Provide 2-64 inputs and separate output/work paths')
    if not 0<args.maximum_output_gib<=256 or not 0<args.maximum_scratch_gib<=32 or not 0<=args.reserve_free_gib<=1024 or not 0<=args.additional_reserved_gib<=1024:raise ValueError('Invalid merge capacity budgets')
    if len({p.resolve() for p in args.input})!=len(args.input) or output in [p.resolve() for p in args.input]:raise ValueError('Source paths overlap')
    work.mkdir(parents=True,exist_ok=True);output.parent.mkdir(parents=True,exist_ok=True)
    receipt=Path(str(output)+'.merge.json');partial=Path(str(output)+'.partial.mbtiles')
    with common.lock(work/'manager.lock'),common.lock(Path(str(output)+'.merge.lock')):
        native=work/'native-run.json'
        if native.exists() and read(native).get('status')=='running' and common.alive(read(native)['pid']):raise ValueError('Merge child is still alive')
        if output.exists() or receipt.exists() or partial.exists() or (work/'wire.plan.json').exists():raise ValueError('Retain existing evidence and select a fresh output/work pair')
        contract=sha(ROOT/'config/layer-contract.json');credits=sha(ROOT/'config/source-credits.json')
        with ThreadPoolExecutor(max_workers=min(4,args.threads)) as readers:
            sources=list(readers.map(lambda path:inspect_family(path,sha,contract,credits),args.input))
        all_layers=[name for source in sources for name in source['layers']];known={row['id'] for row in read(ROOT/'config/layer-contract.json')['layers']}
        if len(all_layers)!=len(set(all_layers)) or not set(all_layers)<=known:raise ValueError('Families overlap layer ownership or have unknown layers')
        profile=work/'frozen-validator.jar'
        with profile.open('xb') as destination,args.validator_profile.resolve().open('rb') as source:shutil.copyfileobj(source,destination)
        sdk=ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
        node=next((ROOT/'.tools/node').glob('**/node.exe'),None) if os.name=='nt' else shutil.which('node')
        java=java_executable(ROOT)
        if not node or not java:raise ValueError('Initialize pinned Node/JDK')
        paths=[Path(__file__),ROOT/'scripts/lib/family_proofs_v7.py',ROOT/'scripts/lib/core_family_v2.py',ROOT/'scripts/lib/core_family_v3.py',ROOT/'scripts/lib/core_family_v4.py',ROOT/'scripts/lib/core_family_v5.py',ROOT/'scripts/lib/core_family_v6.py',ROOT/'scripts/lib/receipt_publication_v1.py',ROOT/'scripts/lib/atomic_json_publisher_v1.py',ROOT/'scripts/lib/residency_workers_v1.py',ROOT/'scripts/lib/jvm_policy_v1.py',ROOT/'scripts/lib/building_owner_export.py',ROOT/'scripts/lib/building_shards.py',ROOT/'scripts/lib/owned_process.py',ROOT/'scripts/merge-layer-archives-parallel.mjs',ROOT/'scripts/lib/archive-layer-merge-parallel.mjs',ROOT/'scripts/lib/ordered-worker-pool.mjs',ROOT/'scripts/lib/ordered-worker-bridge.mjs',ROOT/'scripts/lib/tile-merge-task.mjs',ROOT/'scripts/lib/mvt-layer-merge.mjs',ROOT/'scripts/lib/output-path.mjs',ROOT/'config/layer-contract.json',ROOT/'config/source-credits.json',ROOT/'config/toolchain-lock.json',profile,sdk]
        paths += [ROOT/'scripts/lib/core_family.py',ROOT/'scripts/lib/country_osm.py', ROOT/'scripts/lib/storage_paths.py']
        paths += [ROOT/'scripts/lib/java_toolchain_portable.py',ROOT/'scripts/prepare-global-places.py',Path(java),Path(node)]
        pins={str(path):sha(path) for path in paths}
        maximum=int(args.maximum_output_gib*1024**3);scratch=int(args.maximum_scratch_gib*1024**3);reserve=int((args.reserve_free_gib+args.additional_reserved_gib)*1024**3)
        capacity={'checkedUtc':common.now(),'freeBytes':shutil.disk_usage(work).free,'maximumOutputBytes':maximum,'maximumScratchBytes':scratch,'reservedFreeBytes':int(args.reserve_free_gib*1024**3),'additionalReservedBytes':int(args.additional_reserved_gib*1024**3),'requiredBytes':maximum+scratch+reserve}
        write(work/'capacity.json',capacity)
        if capacity['freeBytes']<capacity['requiredBytes']:raise ValueError('Merge capacity preflight failed')
        def guard():
            if shutil.disk_usage(work).free<reserve:raise RuntimeError('Merge consumed reserved free/concurrent-job capacity')
            if sum(p.stat().st_size for p in work.rglob('*') if p.is_file())>scratch:raise RuntimeError('Merge scratch budget exceeded')
            if partial.exists() and partial.stat().st_size>maximum:raise RuntimeError('Merge output budget exceeded')
        def check_pins():
            if any(sha(Path(path))!=value for path,value in pins.items()):raise ValueError('Merge implementation/validator pins changed')
        wire=work/'wire.validation.json';plan=work/'wire.plan.json'
        write(plan,{'threads':args.threads,'sources':sources,'output':str(partial),'report':str(wire),'maximumOutputBytes':maximum,'metadata':metadata(sources)})
        pins[str(plan)]=sha(plan)
        write(work/'progress.json',{'status':'running','stage':'wire-merge','startedUtc':common.now(),'sources':sources,'pins':pins,'capacity':capacity})
        run([node,'--max-old-space-size=1536',ROOT/'scripts/merge-layer-archives-parallel.mjs',plan],work,'wire-merge',os.environ.copy(),guard,ROOT);check_pins()
        wire_state=read(wire)
        merge_workers=wire_state.get('workers',{}).get('merge',{})
        all_workers=wire_state.get('workers',{}).get('all',{})
        if (merge_workers.get('threads')!=args.threads or merge_workers.get('submitted')!=wire_state['tiles'] or
                merge_workers.get('completed')!=wire_state['tiles'] or all_workers.get('completed')!=2*wire_state['tiles']):
            raise ValueError('Parallel wire execution proof differs')
        for source in sources:
            for name,count in source['expectedFeaturesByLayer'].items():
                if wire_state['layerCounts'].get(name,{}).get('features')!=count:raise ValueError('Merged family feature count differs from source QA')
        report=work/'archive.validation.json'
        run([java,'-Xmx2g','--enable-native-access=ALL-UNNAMED','--sun-misc-unsafe-memory-access=allow','-cp',str(profile)+os.pathsep+str(sdk),'org.releasablebasemaptiles.rbt.ValidateArchive',partial,report,'--threads',str(args.threads)],work,'validate',os.environ.copy(),guard,ROOT)
        validation=read(report)
        if validation.get('workers',{}).get('threads')!=args.threads or validation.get('workers',{}).get('completed')!=wire_state['tiles']:
            raise ValueError('Parallel archive validation proof differs; select a qualified validator')
        if validation.get('status')!='pass' or validation.get('tiles')!=wire_state['tiles'] or validation.get('layers')!={name:count['features'] for name,count in wire_state['layerCounts'].items() if count['features']}:raise ValueError('Whole-assembly QA/count conservation failed')
        with ThreadPoolExecutor(max_workers=min(4,args.threads)) as readers:
            final_sources=list(readers.map(lambda source:inspect_family(Path(source['archive']),sha,contract,credits),sources))
        if final_sources!=sources:raise ValueError('Family/evidence changed during merge')
        check_pins();guard()
        state={'status':'validated-family-assembly-development','parityAccepted':False,'output':str(output),'outputBytes':partial.stat().st_size,'outputSha256':sha(partial),'contractSha256':contract,'execution':{'tileWorkers':args.threads,'independentFileReaders':min(4,args.threads),'mode':'bounded-parallel-v1'},'sources':sources,'pins':pins,'capacity':capacity,
               'artifacts':[{'path':str(p),'sha256':sha(p)} for p in [plan,wire,report,profile]],'completedUtc':common.now()}
        write(work/'pending-publication.json',state);os.replace(partial,output);write(receipt,state)
        write(work/'progress.json',{'status':'complete','output':str(output),'receipt':str(receipt),'completedUtc':common.now()})
        print('READY disjoint-family assembly '+str(output),flush=True)

if __name__=='__main__':main()
