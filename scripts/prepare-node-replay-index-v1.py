"""Rebuild diagnostic SDK RAM-index files from all conserved Europe node IDs.

Run inside the unchanged Windows aggregate resource wrapper. Never reopens a
retained coordinate file through a writing SDK factory. Outputs are new only.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack
from datetime import datetime,timezone
import hashlib,json
from pathlib import Path
import shutil,time
from lib.node_replay_index_v1 import build_part
from lib.windows_mapped_residency_v1 import ReadonlyFileLease

ROOT=Path(__file__).resolve().parents[1]
def sha(path):
    with Path(path).open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-directory',type=Path,required=True)
    parser.add_argument('--workers',type=int,default=4)
    args=parser.parse_args();out=args.output_directory.resolve()
    if out.exists() or not out.is_relative_to((ROOT/'test-output').resolve()) or not 1<=args.workers<=8:
        raise ValueError('Use fresh generated output and 1..8 bounded workers')
    if shutil.disk_usage(out.parent).free<16*1024**3:raise ValueError('Insufficient index/evidence disk headroom')
    parent=ROOT/'test-output/node-store-conservation-v1';qualification=ROOT/'test-output/node-replay-qualification-v1/result.json'
    request=json.loads((parent/'request.json').read_text());conserved=json.loads((parent/'result.json').read_text())
    qualified=json.loads(qualification.read_text())
    if conserved['status']!='pass' or conserved['nodeCoordinatesCompared']!=4_064_170_411 or qualified['status']!='pass':
        raise ValueError('Full conservation and actual original SDK fixture qualification are required')
    for name,digest in qualified['pins'].items():
        if sha(name)!=digest:raise ValueError('SDK fixture implementation changed: '+name)
    out.mkdir();started=time.monotonic()
    pins={str(p):sha(p) for p in [Path(__file__),ROOT/'scripts/lib/node_replay_index_v1.py',
        ROOT/'scripts/lib/windows_mapped_residency_v1.py',parent/'request.json',parent/'result.json',qualification]}
    state={'status':'starting','startedUtc':datetime.now(timezone.utc).isoformat(),'pins':pins,'workers':args.workers,
           'sourceSha256':request['sourceSha256'],'scope':'Dense SDK index metadata from same-source conserved node IDs; no coordinate conversion or tile acceptance'}
    try:
        group_start=node_start=0;parts=[]
        by_bucket={b['bucket']:b for b in conserved['buckets']}
        for original in request['parts']:
            part=dict(original);part.update(groupStart=group_start,nodeStart=node_start,
                keyStreamSha256=by_bucket[part['bucket']]['keyStreamSha256'])
            if part['keys']:
                group_end=(part['maximumNodeId']>>8)+1
                if group_end<group_start:raise ValueError('Overlapping key buckets')
                group_start=group_end
            node_start+=part['keys'];parts.append(part)
        with ExitStack() as guards:
            leases=[guards.enter_context(ReadonlyFileLease(part['path'])) for part in parts]
            for part in parts:
                p=Path(part['path']);expected=request['identities'][str(p)]
                if [p.stat().st_size,p.stat().st_mtime_ns]!=expected:raise ValueError('Conserved key identity changed')
            def work(part):return build_part(part,out/('part-'+str(part['bucket'])))
            with ThreadPoolExecutor(args.workers) as pool:results=list(pool.map(work,parts))
            total_groups=sum(r['groups'] for r in results)
            if total_groups!=group_start or sum(r['nodes'] for r in results)!=4_064_170_411:
                raise ValueError('Full index cardinality differs')
            def merge(name):
                dest=out/(name+'.bin')
                with dest.open('xb') as stream:
                    for part in results:
                        with Path(part['files'][name]['path']).open('rb') as source:shutil.copyfileobj(source,stream,4*1024**2)
                if dest.stat().st_size!=total_groups*(1 if name=='pads' else 8):raise ValueError('Merged index length differs')
                return name,{'path':str(dest),'sha256':sha(dest),'bytes':dest.stat().st_size}
            with ThreadPoolExecutor(3) as pool:files=dict(pool.map(merge,['sorted','sparse','pads']))
            for lease in leases:lease.validate()
        if any(sha(Path(p))!=h for p,h in pins.items()):raise ValueError('Index implementation/proof pins changed')
        state.update(status='pass',nodes=node_start,groups=total_groups,maximumNodeId=max(p['maximumNodeId'] or 0 for p in parts),
            parts=results,files=files,elapsedSeconds=time.monotonic()-started)
    except BaseException as error:state.update(status='failed',error=repr(error));raise
    finally:
        state['completedUtc']=datetime.now(timezone.utc).isoformat()
        (out/'manifest.json').write_text(json.dumps(state,indent=2)+'\n',encoding='utf-8',newline='')
    print('PASS',state['nodes'],'nodes;',state['groups'],'groups;',round(state['elapsedSeconds'],3),'seconds')
if __name__=='__main__':main()
