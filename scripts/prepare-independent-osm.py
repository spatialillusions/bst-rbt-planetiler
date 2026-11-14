"""Native, reference-complete input for explicitly reviewed independent layer families.

All ranks/containment use the complete parent input. A regional parent is a
regional control, not a claim that regional ranks equal full-planet ranks.
"""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import sys
import uuid

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('rbt_independent_base',ROOT/'scripts/prepare-base-osm.py')
base=importlib.util.module_from_spec(spec);spec.loader.exec_module(base)
common=base.common
read=common.read;write=common.write;sha=common.sha;now=common.now

def family_recipe(family,config,area_rules):
    if family not in ('cemeteries','landcover') or config.get('formatVersion')!=1:raise ValueError('Independent OSM family requires an implemented/reviewed recipe')
    recipe=config['families'][family]
    if recipe['areaRulesSha256']!=sha(area_rules):raise ValueError('Mapping snapshot changed; review independent source coverage')
    if family=='cemeteries':
        if set(recipe['filters'])!={'nwr/landuse=cemetery','nwr/amenity=grave_yard','nwr/cemetery','nwr/memorial=graveyard'} or len(recipe['filters'])!=4 or set(recipe['completeLayers'])!={'cemetery_polygon','cemetery_label'} or len(recipe['completeLayers'])!=2 or recipe.get('contextScope')!='complete-parent-input':raise ValueError('Cemetery filter/scope changed; review source coverage before claiming complete layers')
    else:
        if recipe.get('mappingTable')!='landcover_polygon' or set(recipe.get('completeLayers',[]))!={'landcover_polygon','landcover_label'} or len(recipe['completeLayers'])!=2 or recipe.get('contextScope')!='complete-parent-input' or recipe.get('minzoom')!=4 or recipe.get('maxzoom')!=13 or 'filters' in recipe:raise ValueError('Land-cover mapping/scope/zooms changed; review complete context first')
        tables=[row for row in read(area_rules) if row['table']==recipe['mappingTable']]
        if len(tables)!=1 or not tables[0].get('mapping'):raise ValueError('Missing unique land-cover inclusion mapping')
        # Inclusion only: preserve all matching whole ways/relations and their
        # dependencies. SQL eligibility is applied later by the real profile.
        filters=[]
        for key,values in sorted(tables[0]['mapping'].items()):
            if not values or any(any(c in value for c in ',\n\r') for value in [key,*values]):raise ValueError('Unsupported land-cover filter syntax')
            filters.append('nwr/'+key+('' if '__any__' in values else '='+','.join(sorted(values))))
        recipe=dict(recipe,filters=filters)
    return recipe

def verify_reports(area,river,digest):
    if any(row.get('status')!='complete' or row.get('inputSha256')!=digest or row.get('missingRequiredWayMembers')!=0 for row in [area,river]) or area.get('missingIgnoredWayMembers')!=0:raise ValueError('Independent-family source has incomplete/different member evidence')

def restore_reports(output,state):
    for suffix,field in [('.area-check.json','areaMembers'),('.river-check.json','waterwayMembers')]:
        path=Path(str(output)+suffix)
        if path.exists() and read(path)!=state[field]:raise ValueError('Existing independent-source member sidecar differs')
        if not path.exists():write(path,state[field])

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--family',choices=['cemeteries','landcover'],required=True)
    parser.add_argument('--input',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--work-directory',type=Path,required=True)
    parser.add_argument('--maximum-output-gib',type=float,default=2)
    parser.add_argument('--maximum-context-gib',type=float,default=1)
    parser.add_argument('--reserve-free-gib',type=float,default=64)
    parser.add_argument('--additional-reserved-gib',type=float,default=80)
    parser.add_argument('--source-catalog',type=Path,default=ROOT/'config/auxiliary-sources.json')
    args=parser.parse_args();source=args.input.resolve();output=args.output.resolve();work=args.work_directory.resolve()
    if source==output or output.is_relative_to(work) or not work.is_relative_to((ROOT/'test-output').resolve()) or not any(output.is_relative_to((ROOT/p).resolve()) for p in ['test-output','test-data/extracts']):raise ValueError('Choose separate generated source/work paths outside original inputs')
    if not 0<args.maximum_output_gib<=32 or not 0<args.maximum_context_gib<=16 or not 0<=args.reserve_free_gib<=1024 or not 0<=args.additional_reserved_gib<=1024:raise ValueError('Invalid independent-source budgets')
    config_path=ROOT/'config/independent-osm-families.json';area_rules=ROOT/'config/osm-area-rules.json'
    recipe=family_recipe(args.family,read(config_path),area_rules)
    output.parent.mkdir(parents=True,exist_ok=True);work.mkdir(parents=True,exist_ok=True)
    with common.lock(work/'prepare.lock'),common.lock(Path(str(output)+'.prepare.lock')):
        native=work/'native-run.json'
        if native.exists():
            old=read(native)
            if old.get('status')=='running' and common.alive(old['pid']):raise RuntimeError('Recorded independent-source worker is still alive')
        initial=source.stat();digest=sha(source)
        if source.stat().st_size!=initial.st_size or source.stat().st_mtime_ns!=initial.st_mtime_ns:raise RuntimeError('Parent input changed while hashing')
        parent_path=Path(str(source)+'.source.json');parent=read(parent_path) if parent_path.exists() else None
        if parent and (parent.get('status')!='complete' or parent.get('sha256')!=digest or parent.get('bytes')!=initial.st_size):raise ValueError('Complete parent-source provenance differs from actual input')
        pins=[Path(__file__),ROOT/'scripts/prepare-base-osm.py',ROOT/'scripts/prepare-global-places.py',ROOT/'scripts/check-osm-context.py',config_path,area_rules,ROOT/'config/osm-relation-member-rules.json',ROOT/'config/geo-environment-win-64.lock']
        if parent_path.exists():pins.append(parent_path)
        signature={'family':args.family,'parentSourceSha256':digest,'parentBytes':initial.st_size,'parentMtimeNs':initial.st_mtime_ns,'pins':{str(p):sha(p) for p in pins},'recipe':recipe}
        signature_sha=hashlib.sha256(json.dumps(signature,sort_keys=True).encode()).hexdigest();manifest=Path(str(output)+'.source.json');pending=work/'completed.source.json'
        if output.exists():
            state=read(manifest if manifest.exists() else pending) if manifest.exists() or pending.exists() else {}
            if state.get('status')!='complete' or state.get('signatureSha256')!=signature_sha or state.get('bytes')!=output.stat().st_size or state.get('sha256')!=sha(output):raise ValueError('Existing independent source has changed/unverified provenance; preserve it and use a fresh path')
            verify_reports(state['areaMembers'],state['waterwayMembers'],state['sha256']);restore_reports(output,state)
            if not manifest.exists():os.replace(pending,manifest)
            print('CACHED '+str(output),flush=True);return
        maximum=int(args.maximum_output_gib*1024**3);context=int(args.maximum_context_gib*1024**3);reserve=int((args.reserve_free_gib+args.additional_reserved_gib)*1024**3)
        pending_bytes=base.pending_download_bytes(args.source_catalog)
        capacity={'checkedUtc':now(),'freeBytes':shutil.disk_usage(work).free,'maximumOutputBytes':maximum,'contextAndSortBytes':2*context,'reservedFreeBytes':int(args.reserve_free_gib*1024**3),'additionalReservedBytes':int(args.additional_reserved_gib*1024**3),'pendingCatalogBytes':pending_bytes,'requiredBytes':maximum+2*context+reserve+pending_bytes}
        write(work/'capacity.json',capacity)
        if capacity['freeBytes']<capacity['requiredBytes']:raise RuntimeError('Independent-source capacity preflight failed')
        osmium=shutil.which('osmium')
        if not osmium or not Path(osmium).is_file():raise ValueError('Initialize the pinned Osmium toolchain')
        if os.name=='nt':osmium=str(Path(osmium).with_suffix('.exe'))
        staging=work/'family.partial.osm.pbf';started=now()
        if staging.exists():staging.rename(staging.with_name(staging.name+'.abandoned-'+uuid.uuid4().hex))
        expressions=work/'filters.txt';expressions.write_text('\n'.join(recipe['filters'])+'\n',encoding='utf-8')
        base.native([osmium,'tags-filter',source,'-e',expressions,'-o',staging],work,'filter',staging,maximum,reserve)
        base.native([osmium,'check-refs',staging],work,'node-references',staging,maximum,reserve)
        base.native([sys.executable,ROOT/'scripts/check-osm-context.py',staging,'--work-directory',work/'context','--maximum-database-gib',args.maximum_context_gib],work,'member-references',staging,maximum,reserve)
        digest_out=sha(staging);area=read(Path(str(staging)+'.area-check.json'));river=read(Path(str(staging)+'.river-check.json'));verify_reports(area,river,digest_out)
        if source.stat().st_size!=initial.st_size or source.stat().st_mtime_ns!=initial.st_mtime_ns or any(sha(p)!=signature['pins'][str(p)] for p in pins):raise RuntimeError('Independent source input/code changed during preparation')
        state={'status':'complete','kind':'independent-osm-family-v1','family':args.family,'parentSourceSha256':digest,'parentSource':str(source),'parentBytes':initial.st_size,'parentProcessingBounds':parent.get('processingBounds') if parent else None,'signature':signature,'signatureSha256':signature_sha,'sha256':digest_out,'bytes':staging.stat().st_size,'nodeReferences':'complete','areaMembers':area,'waterwayMembers':river,'sourceSelection':{'completeLayers':recipe['completeLayers'],'contextScope':'complete-parent-input','auxiliaryOnlyLayers':[],'auxiliaryOnlyMaxzoom':-1},'scope':'Entire selected family over the supplied parent; global ranks require a complete global parent. Auxiliary/other base layers are not claimed.','capacity':capacity,'startedUtc':started,'completedUtc':now()}
        write(pending,state);os.rename(staging,output);restore_reports(output,state);os.replace(pending,manifest)
        print('READY '+args.family+' '+str(output)+' '+digest_out,flush=True)

if __name__=='__main__':main()
