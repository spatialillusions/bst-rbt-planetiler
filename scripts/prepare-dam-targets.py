"""Native dam-only source superset, preserving references and complete parent identity.

This is input for PrepareDamContext, never a replacement for the base-map PBF.
Independent concurrent jobs must be charged through --additional-reserved-gib.
"""
import argparse
import hashlib
import importlib.util
import json
import os
import re
from pathlib import Path
import shutil
import sys
import uuid

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('rbt_dam_base',ROOT/'scripts/prepare-base-osm.py')
base=importlib.util.module_from_spec(spec);spec.loader.exec_module(base)
common=base.common
read=common.read;write=common.write;sha=common.sha;now=common.now


def parent_source_digest(source):
    """Reuse a fully parsed planet receipt only for its unchanged physical file."""
    initial=source.stat()
    manifest=Path(str(source)+'.source.json')
    parent=read(manifest) if manifest.exists() else None
    if parent and parent.get('status')=='verified-planet-source':
        identity=dict(device=initial.st_dev,inode=initial.st_ino,size=initial.st_size,mtime_ns=initial.st_mtime_ns)
        if (parent.get('validation',{}).get('full_parse') is not True
            or parent.get('source_stamp')!=identity or parent.get('size')!=initial.st_size
            or Path(parent.get('path','')).resolve()!=source
            or not re.fullmatch('[0-9a-f]{64}',parent.get('sha256',''))):
            raise ValueError('Parent source provenance does not match')
        digest=parent['sha256']
    else:
        digest=sha(source)
        if parent and (parent.get('status')!='complete' or parent.get('sha256')!=digest or parent.get('bytes')!=initial.st_size):
            raise ValueError('Parent source provenance does not match')
    final=source.stat()
    if (final.st_dev,final.st_ino,final.st_size,final.st_mtime_ns)!=(initial.st_dev,initial.st_ino,initial.st_size,initial.st_mtime_ns):
        raise RuntimeError('Parent source changed during verification')
    return initial,digest,manifest

def verify_member_reports(area,river,digest):
    if any(report.get('status')!='complete' or report.get('inputSha256')!=digest or report.get('missingRequiredWayMembers')!=0 for report in [area,river]) or area.get('missingIgnoredWayMembers')!=0:
        raise ValueError('Dam target source has missing members or mismatched verification')

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--work-directory',type=Path,required=True)
    parser.add_argument('--maximum-output-gib',type=float,default=2)
    parser.add_argument('--maximum-context-gib',type=float,default=1)
    parser.add_argument('--reserve-free-gib',type=float,default=64)
    parser.add_argument('--additional-reserved-gib',type=float,default=0)
    args=parser.parse_args();source=args.input.resolve();output=args.output.resolve();work=args.work_directory.resolve()
    if not any(output.is_relative_to((ROOT/p).resolve()) for p in ['test-data/extracts','test-output']) or output==source or output.is_relative_to(work) or not work.is_relative_to((ROOT/'test-output').resolve()):raise ValueError('Choose separate generated output and test-output scratch paths')
    if not 0<args.maximum_output_gib<=16 or not 0<args.maximum_context_gib<=16 or not 0<=args.reserve_free_gib<=1024 or not 0<=args.additional_reserved_gib<=1024:raise ValueError('Invalid capacity budgets')
    output.parent.mkdir(parents=True,exist_ok=True);work.mkdir(parents=True,exist_ok=True)
    filters_path=ROOT/'config/dam-target-filters.json';filters=read(filters_path)
    expected={'nwr/waterway=dam,weir,sluice_gate,flood_gate','nwr/water=dam,weir,sluice_gate,flood_gate'}
    if len(filters)!=2 or set(filters)!=expected:raise ValueError('Dam target predicate changed; review preparation/Java scope together')
    with common.lock(work/'prepare.lock'),common.lock(Path(str(output)+'.prepare.lock')):
        native=work/'native-run.json'
        if native.exists():
            old=read(native)
            if old.get('status')=='running' and common.alive(old['pid']):raise RuntimeError('Recorded target-preparation worker is still alive')
        initial,source_digest,source_manifest=parent_source_digest(source)
        pins=[Path(__file__),ROOT/'scripts/prepare-base-osm.py',ROOT/'scripts/prepare-global-places.py',ROOT/'scripts/check-osm-context.py',filters_path,ROOT/'config/osm-area-rules.json',ROOT/'config/osm-relation-member-rules.json']
        if source_manifest.exists():pins.append(source_manifest)
        signature={'parentSourceSha256':source_digest,'parentBytes':initial.st_size,'parentMtimeNs':initial.st_mtime_ns,'pins':{str(p):sha(p) for p in pins},'filters':filters,'osmRuntime':common.osm_runtime_signature()}
        signature_digest=hashlib.sha256(json.dumps(signature,sort_keys=True).encode()).hexdigest();manifest=Path(str(output)+'.source.json')
        if output.exists():
            state=read(manifest) if manifest.exists() else {}
            if state.get('status')=='complete' and state.get('signatureSha256')==signature_digest and state.get('bytes')==output.stat().st_size and state.get('sha256')==sha(output):
                verify_member_reports(state['areaMembers'],state['waterwayMembers'],state['sha256']);print('CACHED '+str(output),flush=True);return
            raise ValueError('Existing target output has different/unverified provenance; preserve it and choose a fresh path')
        maximum=int(args.maximum_output_gib*1024**3);context=int(args.maximum_context_gib*1024**3)
        reserve=int((args.reserve_free_gib+args.additional_reserved_gib)*1024**3)
        pending=base.pending_download_bytes(ROOT/'config/auxiliary-sources.json');required=maximum+2*context+reserve+pending
        capacity={'checkedUtc':now(),'freeBytes':shutil.disk_usage(work).free,'maximumOutputBytes':maximum,'contextDatabaseBytes':context,'contextAndSortBytes':2*context,'reserveFreeBytes':int(args.reserve_free_gib*1024**3),'additionalReservedBytes':int(args.additional_reserved_gib*1024**3),'pendingCatalogBytes':pending,'requiredBytes':required}
        write(work/'capacity.json',capacity)
        if capacity['freeBytes']<required:raise RuntimeError('Target preparation capacity preflight failed; inspect capacity.json')
        osmium=shutil.which('osmium')
        if not osmium or not Path(osmium).is_file():raise ValueError('Initialize the pinned Osmium toolchain')
        if os.name=='nt':osmium=str(Path(osmium).with_suffix('.exe'))
        staging=work/'targets.partial.osm.pbf'
        if staging.exists():staging.rename(staging.with_name(staging.name+'.abandoned-'+uuid.uuid4().hex))
        expression=work/'filters.txt';expression.write_text('\n'.join(filters)+'\n',encoding='utf-8');started=now()
        base.native([osmium,'tags-filter',source,'-e',expression,'-o',staging],work,'filter',staging,maximum,reserve)
        base.native([osmium,'check-refs',staging],work,'node-references',staging,maximum,reserve)
        base.native([sys.executable,ROOT/'scripts/check-osm-context.py',staging,'--work-directory',work/'context','--maximum-database-gib',args.maximum_context_gib],work,'member-references',staging,maximum,reserve)
        digest=sha(staging);area=read(Path(str(staging)+'.area-check.json'));river=read(Path(str(staging)+'.river-check.json'))
        verify_member_reports(area,river,digest)
        if source.stat().st_size!=initial.st_size or source.stat().st_mtime_ns!=initial.st_mtime_ns or any(sha(p)!=signature['pins'][str(p)] for p in pins):raise RuntimeError('Dam preparation parent/code changed in flight')
        state={'status':'complete','kind':'dam-targets-v1','parentSourceSha256':source_digest,'parentSource':str(source),'parentBytes':initial.st_size,'signature':signature,'signatureSha256':signature_digest,'filters':filters,'sha256':digest,'bytes':staging.stat().st_size,'nodeReferences':'complete','areaMembers':area,'waterwayMembers':river,'sourceSelection':{'completeLayers':[],'auxiliaryOnlyLayers':[],'auxiliaryOnlyMaxzoom':-1},'scope':'Only PrepareDamContext target discovery; no complete tile layer is claimed','capacity':capacity,'startedUtc':started,'completedUtc':now()}
        pending_manifest=work/'completed.source.json';write(pending_manifest,state)
        os.rename(staging,output)
        for suffix in ['.area-check.json','.river-check.json']:os.replace(Path(str(staging)+suffix),Path(str(output)+suffix))
        os.replace(pending_manifest,manifest);print('READY '+str(output)+' '+digest,flush=True)

if __name__=='__main__':main()
