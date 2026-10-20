"""Bounded native OSM prefilter for all RBT base-layer OSM dependencies.

This is a mapping superset, not a simplification step. Ordinary OSM buildings
are omitted because visible footprints come from Overture; selected internal
building dependencies and referenced objects remain complete.
"""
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
import uuid

ROOT=Path(__file__).resolve().parents[1]
COMMON=ROOT/'scripts/prepare-global-places.py'
spec=importlib.util.spec_from_file_location('rbt_filter_common',COMMON);common=importlib.util.module_from_spec(spec);spec.loader.exec_module(common)
read=common.read;write=common.write;sha=common.sha;now=common.now

def pending_download_bytes(catalog):
    if not catalog.exists():return 0
    total=0
    for entry in read(catalog)['entries']:
        expected=entry.get('expectedBytes',0)
        if not expected:continue
        file=ROOT/'test-data'/entry['path'];sidecar=Path(str(file)+'.source.json')
        try:state=read(sidecar) if sidecar.exists() else {}
        except FileNotFoundError:state={}
        if state.get('status')=='complete' and file.exists() and file.stat().st_size==expected:continue
        partial=Path(str(file)+'.part')
        try:resident=partial.stat().st_size if partial.exists() else 0
        except FileNotFoundError:resident=0
        total+=max(0,expected-resident)
    return total

def native(arguments,work,stage,staging,maximum,reserve):
    print('RUN '+stage,flush=True);record=work/'native-run.json'
    with (work/(stage+'.stdout.log')).open('wb') as stdout,(work/(stage+'.stderr.log')).open('wb') as stderr:
        process=subprocess.Popen(list(map(str,arguments)),cwd=ROOT,stdout=stdout,stderr=stderr,creationflags=subprocess.CREATE_NO_WINDOW if os.name=='nt' else 0)
        state={'stage':stage,'pid':process.pid,'status':'running','arguments':list(map(str,arguments)),'startedUtc':now()};write(record,state)
        failure=None
        try:
            while process.poll() is None:
                if staging.exists() and staging.stat().st_size>maximum:failure='Filtered output exceeds the configured byte budget; preserve the partial file and reassess capacity'
                elif shutil.disk_usage(work).free<reserve:failure='Build volume fell below the reserved free-space budget'
                if failure:process.terminate();break
                time.sleep(2)
            code=process.wait()
        finally:
            if process.poll() is None:process.terminate();process.wait()
        state.update(status='failed' if failure or code else 'complete',exitCode=code,completedUtc=now(),error=failure);write(record,state)
        if failure:raise RuntimeError(failure)
        if code:raise RuntimeError(f'{stage} failed ({code}); inspect {work}/{stage}.stderr.log and stdout.log')

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--input',type=Path,default=ROOT/'test-data/openstreetmap/planet-260921.osm.pbf')
    parser.add_argument('--output',type=Path,default=ROOT/'test-data/extracts/global-base.osm.pbf')
    parser.add_argument('--work-directory',type=Path,default=ROOT/'test-output/extraction/global-base')
    parser.add_argument('--maximum-output-gib',type=float,default=64)
    parser.add_argument('--reserve-free-gib',type=float,default=80)
    parser.add_argument('--maximum-context-gib',type=float,default=8)
    parser.add_argument('--source-catalog',type=Path,default=ROOT/'config/auxiliary-sources.json')
    parser.add_argument('--rehash-input',action='store_true')
    args=parser.parse_args();source=args.input.resolve();output=args.output.resolve();work=args.work_directory.resolve()
    if not any(output.is_relative_to((ROOT/p).resolve()) for p in ['test-data/extracts','test-output']) or output==source:raise ValueError('Choose a generated output outside original inputs')
    if not work.is_relative_to((ROOT/'test-output').resolve()):raise ValueError('Scratch must be under test-output')
    if not 0<args.maximum_output_gib<=256 or not 0<=args.reserve_free_gib<=1024 or not 0<args.maximum_context_gib<=64:raise ValueError('Invalid disk budgets')
    maximum=int(args.maximum_output_gib*1024**3);reserve=int(args.reserve_free_gib*1024**3)
    work.mkdir(parents=True,exist_ok=True);output.parent.mkdir(parents=True,exist_ok=True)
    with common.lock(Path(str(output)+'.prepare.lock')),common.lock(work/'prepare.lock'):
        record=work/'native-run.json'
        if record.exists():
            previous=read(record)
            if previous.get('status')=='running' and common.alive(previous['pid']):raise RuntimeError('Recorded native worker is still alive; do not start a second writer')
        initial=source.stat();identity={'path':str(source),'bytes':initial.st_size,'mtimeNs':initial.st_mtime_ns};cache=Path(str(source)+'.sha256.json');cached=read(cache) if cache.exists() else {}
        if not args.rehash_input and cached.get('status')=='complete' and all(cached.get(k)==v for k,v in identity.items()):identity['sha256']=cached['sha256']
        else:
            print('Hashing source '+str(source),flush=True);identity['sha256']=sha(source)
            if source.stat().st_size!=initial.st_size or source.stat().st_mtime_ns!=initial.st_mtime_ns:raise RuntimeError('Source changed while hashing')
            write(cache,dict(identity,status='complete',verifiedUtc=now()))
        source_manifest=Path(str(source)+'.source.json');filters=ROOT/'config/osm-base-filters.json';contract=ROOT/'config/layer-contract.json'
        pinned=[Path(__file__),COMMON,filters,contract,ROOT/'scripts/check-osm-context.py',ROOT/'config/osm-area-rules.json',ROOT/'config/osm-relation-member-rules.json',ROOT/'config/geo-environment-win-64.lock']
        if source_manifest.exists():pinned.append(source_manifest)
        signature={'input':identity,'pins':{str(p.relative_to(ROOT)) if p.is_relative_to(ROOT) else str(p):sha(p) for p in pinned}}
        digest=hashlib.sha256(json.dumps(signature,sort_keys=True).encode()).hexdigest();manifest=Path(str(output)+'.source.json');pending=Path(str(manifest)+'.pending')
        filter_digest=hashlib.sha256(json.dumps({'input':identity,'filtersSha256':sha(filters),'geoEnvironmentSha256':sha(ROOT/'config/geo-environment-win-64.lock'),'filterCommandVersion':1},sort_keys=True).encode()).hexdigest()
        if output.exists():
            state=read(manifest if manifest.exists() else pending) if manifest.exists() or pending.exists() else {}
            if state.get('status')=='complete' and state.get('signatureSha256')==digest and output.stat().st_size==state.get('bytes') and sha(output)==state.get('sha256'):
                for suffix,field in [('.area-check.json','mappedAreaRelationReferences'),('.river-check.json','waterwayRelationReferences')]:
                    sidecar=Path(str(output)+suffix)
                    if sidecar.exists() and read(sidecar)!=state[field]:raise RuntimeError('Existing context sidecar differs from the prepared manifest')
                    if not sidecar.exists():write(sidecar,state[field])
                if not manifest.exists():os.replace(pending,manifest)
                print('CACHED '+str(output),flush=True);return
            raise ValueError('Existing output has different/unverified provenance; preserve it and choose a fresh path')
        outstanding=pending_download_bytes(args.source_catalog);free=shutil.disk_usage(work).free
        context_database=int(args.maximum_context_gib*1024**3);required=maximum+reserve+2*context_database+outstanding
        capacity={'freeBytes':free,'maximumOutputBytes':maximum,'reservedFreeBytes':reserve,'contextScratchBudgetBytes':2*context_database,'contextDatabaseBudgetBytes':context_database,'pendingCatalogBytes':outstanding,'requiredBytes':required,'checkedUtc':now()};write(work/'capacity.json',capacity)
        if free<required:raise RuntimeError('Capacity preflight failed; inspect capacity.json before starting the native filter')
        osmium=shutil.which('osmium')
        if not osmium:raise ValueError('Initialize the pinned GIS toolchain first')
        if os.name=='nt':osmium=str(Path(osmium).with_suffix('.exe'))
        staging=work/'base.partial.osm.pbf';marker=work/'filter-complete.json';complete=read(marker) if marker.exists() else {};started=now()
        if not(staging.exists() and complete.get('filterSignatureSha256')==filter_digest and complete.get('sha256')==sha(staging)):
            if staging.exists():staging.rename(staging.with_name(staging.name+'.abandoned-'+uuid.uuid4().hex))
            expression_file=work/'filters.txt';expression_file.write_text('\n'.join(read(filters))+'\n',encoding='utf-8')
            native([osmium,'tags-filter',source,'-e',expression_file,'-o',staging],work,'filter',staging,maximum,reserve)
            write(marker,{'status':'complete','signatureSha256':digest,'filterSignatureSha256':filter_digest,'sha256':sha(staging),'completedUtc':now()})
        native([osmium,'check-refs',staging],work,'node-references',staging,maximum,reserve)
        native([sys.executable,ROOT/'scripts/check-osm-context.py',staging,'--work-directory',work/'context','--maximum-database-gib',args.maximum_context_gib],work,'member-references',staging,maximum,reserve)
        native([osmium,'fileinfo','-e','-j',staging],work,'fileinfo',staging,maximum,reserve)
        information=read(work/'fileinfo.stdout.log')
        if not information.get('data',{}).get('count',{}).get('nodes'):raise ValueError('Filtered output is empty')
        if source.stat().st_size!=initial.st_size or source.stat().st_mtime_ns!=initial.st_mtime_ns:raise RuntimeError('Source changed during filtering')
        for p in pinned:
            key=str(p.relative_to(ROOT)) if p.is_relative_to(ROOT) else str(p)
            if sha(p)!=signature['pins'][key]:raise RuntimeError('Preparation code/config/source provenance changed in flight: '+str(p))
        area=read(Path(str(staging)+'.area-check.json'));river=read(Path(str(staging)+'.river-check.json'))
        state={'status':'complete','id':'base-osm','path':str(output),'signature':signature,'signatureSha256':digest,'sha256':sha(staging),'bytes':staging.stat().st_size,'inputSha256':identity['sha256'],'inputBytes':initial.st_size,'inputProvenance':read(source_manifest) if source_manifest.exists() else None,'nodeReferences':'complete','mappedAreaRelationReferences':area,'waterwayRelationReferences':river,'fileInfo':information,'sourceSelection':{'completeLayers':[l['id'] for l in read(contract)['layers']],'omittedOsmTables':['ordinary building_polygon/building_relation rows; selected utility/radar dependencies retained']},'scope':'OSM mapping superset of the provided input extent; Overture and other auxiliary sources remain independent requirements','capacity':capacity,'startedUtc':started,'completedUtc':now()}
        write(pending,state);os.rename(staging,output)
        for suffix in ['.area-check.json','.river-check.json']:os.replace(Path(str(staging)+suffix),Path(str(output)+suffix))
        os.replace(pending,manifest)
        print(f'READY {output}: {state["bytes"]:,} bytes, SHA256 {state["sha256"]}',flush=True)

if __name__=='__main__':main()
