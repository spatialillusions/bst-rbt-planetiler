"""Relocate a paused building checkpoint without rewriting historical proofs.

Requires an old-root directory alias, identical pinned files and raw-source
metadata/receipts. Backs up the complete database, validates/commits a pending
generated owner under its original signature, then changes path identities in
one metadata transaction. Source data, profiles and existing tiles stay intact.
"""
import argparse
import importlib.util
import json
import os
from pathlib import Path
import shutil

from lib.building_relocation import digest,rebase_signature,transition
from lib.building_shards import Assembly,file_sha,validate_plan
from lib.owned_process import run
from lib.java_toolchain import java_executable

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('rbt_relocation_common',ROOT/'scripts/prepare-global-places.py')
common=importlib.util.module_from_spec(spec);spec.loader.exec_module(common)
read=common.read;write=common.write

def generated(value):
    value=Path(value).resolve();allowed=(ROOT/'test-output').resolve()
    if value==allowed or not value.is_relative_to(allowed):raise ValueError('Relocation artifacts must be under test-output')
    return value

def verify_raw(source):
    state=read(source)
    if state.get('status')!='complete' or not state.get('files'):raise ValueError('Raw source is incomplete')
    for row in state['files']:
        path=Path(row['path']);stat=path.stat()
        if not path.resolve().is_relative_to(ROOT) or stat.st_size!=row['bytes'] or stat.st_mtime_ns!=row['mtimeNs'] or file_sha(str(path)+'.source.json')!=row['downloadManifestSha256']:raise ValueError('Raw source metadata/receipt differs: '+str(path))
    return len(state['files'])

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--old-root',type=Path,required=True)
    parser.add_argument('--plan',type=Path,required=True);parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--work-directory',type=Path,required=True);parser.add_argument('--pause-receipt',type=Path,required=True)
    parser.add_argument('--record-directory',type=Path,required=True)
    args=parser.parse_args();work=generated(args.work_directory);output=generated(args.output);record=generated(args.record_directory)
    partial=Path(str(output)+'.partial.mbtiles');plan=read(args.plan.resolve());validate_plan(plan)
    if args.old_root.absolute()==ROOT or args.old_root.resolve()!=ROOT:raise ValueError('Old namespace must be an alias of this relocated checkout')
    if record.exists():raise ValueError('Keep existing relocation evidence; choose a fresh record directory')
    if record.is_relative_to(work/'shards') or output.is_relative_to(record):raise ValueError('Record path overlaps shard/output storage')
    pause=read(args.pause_receipt.resolve())
    if pause.get('status')!='paused' or pause.get('committedContentDigests')!='pass' or pause.get('committedEvidenceHashes')!='pass':raise ValueError('Verified paused checkpoint required')
    record.mkdir(parents=True)
    reserve=64*1024**3
    if shutil.disk_usage(record).free<reserve+partial.stat().st_size+4*1024**3:raise ValueError('Relocation backup/free-space budget does not fit')
    with common.lock(work/'manager.lock'),common.lock(Path(str(output)+'.assemble.lock')):
        native=read(work/'native-run.json')
        if native.get('status')!='complete':raise ValueError('Paused generation child must have completed; inspect its actual process identity')
        import sqlite3
        connection=sqlite3.connect(partial.as_uri()+'?mode=ro',uri=True)
        try:original=json.loads(connection.execute("SELECT value FROM _rbt_state WHERE key='signature'").fetchone()[0])
        finally:connection.close()
        relocated,mapping=rebase_signature(original,args.old_root,ROOT,file_sha)
        source=next(Path(item['actual']) for item in mapping if item['actual'].replace('\\','/').endswith('/test-data/prepared/overture-inputs/global/manifest.json'))
        raw_count=verify_raw(source);backup=record/'assembly-before.mbtiles'
        write(record/'progress.json',{'status':'running','stage':'verify-and-backup','startedUtc':common.now()})
        with Assembly(partial,plan,original) as assembly:
            assembly.verify_contents();owners=assembly.completed()
            if len(owners)!=pause['completedOwners'] or assembly.connection.execute('SELECT count(*) FROM tiles').fetchone()[0]!=pause['committedTiles']:raise ValueError('Assembly differs from expected paused checkpoint')
            for owner in owners.values():
                for artifact in owner['evidence']['artifacts']:
                    if file_sha(artifact['path'])!=artifact['sha256']:raise ValueError('Historical owner evidence differs')
            shutil.copyfile(partial,backup)
            before_sha=file_sha(partial)
            if file_sha(backup)!=before_sha:raise ValueError('Database backup differs')
            pending=pause.get('pendingOwner');pending_owned=0
            if pending:
                if pending not in assembly.jobs or pending in owners:raise ValueError('Unexpected pending owner')
                shards=work/'shards';candidate=shards/(pending+'.mbtiles');build=Path(str(candidate)+'.build.json');selection=shards/(pending+'.selection.json')
                state=read(build);run_id='bldg_'+digest(original)[:12]+'_'+pending;metrics=ROOT/'test-output/performance'/run_id/'metrics.json'
                if file_sha(candidate)!=pause.get('pendingArchiveSha256') or state.get('status')!='partial-development' or state.get('processingFailures')!=0 or state.get('sdkGeometryFailureCount')!=0 or state.get('osmPbfSourceRead') is not False or state.get('profileArtifactSha256')!=file_sha(work/'frozen-profile.jar') or state.get('buildingSelection',{}).get('sha256')!=file_sha(selection) or read(selection)!=assembly.jobs[pending]['selection'] or read(metrics).get('exitCode')!=0:raise ValueError('Pending owner identity/generation gate failed')
                report=record/'pending-owner.validation.json';profile=work/'frozen-profile.jar';sdk=ROOT/'.tools/planetiler/planetiler-d88cf89.jar';java=java_executable(ROOT)
                def guard():
                    if shutil.disk_usage(record).free<reserve:raise RuntimeError('Relocation consumed reserved free space')
                run([java,'-Xmx2g','--enable-native-access=ALL-UNNAMED','--sun-misc-unsafe-memory-access=allow','-Drbt.profile.sha256='+file_sha(profile),'-cp',str(profile)+os.pathsep+str(sdk),'org.releasablebasemaptiles.rbt.ValidateArchive',candidate,report,'--allow-empty-owned-building-shard'],record,'validate-pending',os.environ.copy(),guard,ROOT)
                if read(report).get('status') not in ('pass','pass-empty-owned-building-shard') or file_sha(candidate)!=pause['pendingArchiveSha256']:raise ValueError('Pending full QA/immutable input gate failed')
                proof={'archiveSha256':file_sha(candidate),'profileArtifactSha256':file_sha(profile),'artifacts':[{'path':str(p),'sha256':file_sha(p)} for p in [selection,build,report,metrics]]}
                pending_owned=assembly.ingest(pending,candidate,proof,64*1024**3,guard)
            checked,_=rebase_signature(original,args.old_root,ROOT,file_sha)
            if checked!=relocated:raise ValueError('Relocation pins changed during validation')
            payload={'kind':'owned-building-path-relocation-v1','oldRoot':str(args.old_root.absolute()),'newRoot':str(ROOT),'oldSignatureSha256':digest(original),'newSignatureSha256':digest(relocated),'oldSignature':original,'newSignature':relocated,'pinMapping':mapping,'backup':str(backup),'backupSha256':before_sha,'pauseReceipt':str(args.pause_receipt.resolve()),'pauseReceiptSha256':file_sha(args.pause_receipt.resolve()),'rawFilesVerified':raw_count,'rawVerification':'Original sizes/mtime and download-receipt hashes; payload hashes remain acquisition provenance, not a full rehash here.','ownersBefore':len(owners),'pendingOwnerCommitted':pending,'pendingOwnedTiles':pending_owned,'ownersAfter':len(assembly.completed()),'migrationScriptSha256':file_sha(Path(__file__)),'createdUtc':common.now()}
            write(record/'relocation.pending.json',payload)
            receipt_sha=transition(assembly.connection,original,relocated,payload)
        with Assembly(partial,plan,relocated) as assembly:
            assembly.verify_contents();after=len(assembly.completed());tiles=assembly.connection.execute('SELECT count(*) FROM tiles').fetchone()[0]
        write(record/'relocation.json',{'status':'complete','parityAccepted':False,'receiptSha256':receipt_sha,'receipt':payload,'owners':after,'tiles':tiles,'completedUtc':common.now()})
        write(record/'progress.json',{'status':'complete','owners':after,'tiles':tiles,'completedUtc':common.now()})
        print('READY relocated building assembly '+str(after)+' owners / '+str(tiles)+' tiles; signature '+digest(relocated),flush=True)

if __name__=='__main__':main()
