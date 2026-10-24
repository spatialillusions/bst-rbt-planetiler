"""Publish a fully verified owner rectangle without pausing its live parent build."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import uuid
from lib.building_owner_export import CommittedReader, copy_owner, subset_plan
from lib.building_shards import Assembly, canonical, file_sha
from lib.country_osm import bounds, contains
from lib.family_proofs import build_gate, inspect_family, verified
from lib.java_toolchain import java_executable
from lib.owned_process import now, run
from lib.windows_job import physical_memory

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('owner_export_common', ROOT/'scripts/prepare-global-places.py')
common = importlib.util.module_from_spec(spec); spec.loader.exec_module(common)
read, write, sha = common.read, common.write, file_sha


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--work-directory', type=Path, required=True)
    parser.add_argument('--maximum-output-gib', type=float, default=16)
    parser.add_argument('--maximum-work-gib', type=float, default=2)
    parser.add_argument('--reserve-free-gib', type=float, default=64)
    parser.add_argument('--additional-reserved-gib', type=float, default=80)
    args = parser.parse_args()
    request = read(args.config); output = args.output.resolve(); work = args.work_directory.resolve()
    if request.get('formatVersion') != 1 or request.get('kind') != 'committed-building-owner-export-v1':
        raise ValueError('Unsupported owner export request')
    bounds(request['comparisonBounds'])
    if not output.is_relative_to((ROOT/'test-output').resolve()) or not work.is_relative_to((ROOT/'test-output').resolve()) or output.is_relative_to(work) or work.is_relative_to(output):
        raise ValueError('Use separate generated output/work paths')
    if not 0 < args.maximum_output_gib <= 64 or not 0 < args.maximum_work_gib <= 8 or not 0 <= args.reserve_free_gib <= 1024 or not 0 <= args.additional_reserved_gib <= 1024:
        raise ValueError('Invalid owner export disk budgets')
    maximum = int(args.maximum_output_gib*1024**3); scratch = int(args.maximum_work_gib*1024**3)
    reserve = int((args.reserve_free_gib+args.additional_reserved_gib)*1024**3)
    work.mkdir(parents=True, exist_ok=True); output.parent.mkdir(parents=True, exist_ok=True)
    partial = Path(str(output)+'.partial.mbtiles'); receipt = Path(str(output)+'.build.json')
    sources = [Path(p).resolve() for p in request['sourcePaths']]
    if output in sources or partial in sources:
        raise ValueError('Output overlaps the parent assembly')
    def guard():
        if shutil.disk_usage(work).free < reserve:
            raise RuntimeError('Owner export reached reserved disk headroom')
        if partial.exists() and partial.stat().st_size > maximum:
            raise RuntimeError('Owner export exceeded output byte budget')
        total = 0
        for p in work.rglob('*'):
            try:
                if p.is_file(): total += p.stat().st_size
            except FileNotFoundError: pass
        if total > scratch:
            raise RuntimeError('Owner export exceeded work byte budget')
        if physical_memory()['availablePhysicalBytes'] < 8*1024**3:
            raise RuntimeError('Owner export reached host memory headroom')
    with common.lock(work/'manager.lock'), common.lock(Path(str(output)+'.export.lock')):
        native = work/'native-run.json'
        if native.exists() and (old := read(native)).get('status') == 'running' and common.alive(old['pid']):
            raise ValueError('Owner export validation worker is still live')
        contract = sha(ROOT/'config/layer-contract.json'); credits_sha = sha(ROOT/'config/source-credits.json')
        if output.exists():
            state = read(receipt) if receipt.exists() else read(work/'pending-publication.json')
            if any(sha(Path(p)) != digest for p, digest in state['signature']['pins'].items()) or read(Path(state['request'])) != request or state['request'] != str(args.config.resolve()) or any(state['signature'].get(key) != value for key, value in {'maximumOutputBytes': maximum, 'maximumWorkBytes': scratch, 'reservedFreeBytes': reserve}.items()):
                raise ValueError('Cached owner export pins/request differ')
            if not receipt.exists(): write(receipt, state)
            inspect_family(output, sha, contract, credits_sha)
            print('CACHED verified building owner export '+str(output), flush=True); return
        guard()
        capacity = {'checkedUtc': now(), 'freeBytes': shutil.disk_usage(work).free,
                    'requiredBytes': maximum+scratch+reserve, 'maximumOutputBytes': maximum,
                    'maximumWorkBytes': scratch, 'reservedFreeBytes': reserve, 'host': physical_memory()}
        if capacity['freeBytes'] < capacity['requiredBytes']:
            raise ValueError('Owner export capacity preflight failed')
        reader = CommittedReader(sources, guard)
        source_state = reader.state()
        if any(hashlib.sha256(source_state[key].encode()).hexdigest() != request[field]
               for key, field in [('plan', 'parentPlanCanonicalSha256'), ('signature', 'parentSignatureSha256')]):
            raise ValueError('Live parent plan/signature differs from export request')
        parent = json.loads(source_state['plan']); parent_signature = json.loads(source_state['signature'])
        selected = sorted(request['owners']); plan = subset_plan(parent, selected)
        if not contains(plan['outputBounds'], request['comparisonBounds']):
            raise ValueError('Selected building cells do not cover country comparison bounds')
        owners = reader.owners(selected)
        source_manifest = Path(request['sourceManifest']).resolve()
        if parent_signature['pins'].get(str(source_manifest)) != request['sourceManifestSha256'] or sha(source_manifest) != request['sourceManifestSha256']:
            raise ValueError('Parent building source manifest differs')
        profile_pin = [(p, digest) for p, digest in parent_signature['pins'].items() if p.replace('\\', '/').endswith('/frozen-profile.jar')]
        if len(profile_pin) != 1 or profile_pin[0][1] != request['profileArtifactSha256']:
            raise ValueError('Parent building profile differs')
        def check_parent():
            if reader.state() != source_state or reader.owners(selected) != owners:
                raise ValueError('Committed parent state/owners changed')
            if any(sha(Path(p)) != value for p, value in parent_signature['pins'].items()):
                raise ValueError('A live parent build pin changed')
        # Check all owner generation evidence before copying, including owners
        # with zero tiles. Do not trust a row count alone as a generation proof.
        for owner in owners.values():
            proof = json.loads(owner['evidence']); builds = []; validations = []; metrics = []
            if proof.get('profileArtifactSha256') != request['profileArtifactSha256']:
                raise ValueError('Selected owner profile differs')
            for item in proof['artifacts']:
                p = verified(item['path'], item['sha256'], sha)
                if p.name.endswith('.mbtiles.build.json'): builds.append(read(p))
                elif p.name.endswith('.validation.json'): validations.append(read(p))
                elif p.name == 'metrics.json': metrics.append(read(p))
            if len(builds) != 1 or len(validations) != 1 or len(metrics) != 1 or metrics[0].get('exitCode') != 0:
                raise ValueError('Selected owner generation/QA metrics are incomplete')
            build_gate(builds[0], request['profileArtifactSha256'], contract, ['building_polygon'])
            if builds[0].get('sourceCreditsSha256') != credits_sha or builds[0].get('osmPbfSourceRead') is not False or validations[0].get('errors') != 0 or validations[0].get('tiles', -1) < owner['tiles'] or validations[0].get('status') not in ('pass', 'pass-empty-owned-building-shard'):
                raise ValueError('Selected owner source/validation differs')
        snapshot_path = work/'source-owner-snapshot.json'; frozen = work/'frozen-profile.jar'
        if snapshot_path.exists():
            snapshot = read(snapshot_path)
            if snapshot['request'] != request or snapshot['sourceState'] != source_state or snapshot['owners'] != owners:
                raise ValueError('Owner export checkpoint differs')
            for item in snapshot['sourcePinCopies']: verified(item['copy'], item['sha256'], sha)
        else:
            if partial.exists() or frozen.exists():
                raise ValueError('Incomplete export setup; preserve it and choose fresh paths')
            check_parent(); copies = []; pin_dir = work/'source-pins'; pin_dir.mkdir(exist_ok=True)
            for index, (p, digest) in enumerate(sorted(parent_signature['pins'].items())):
                target = pin_dir/(str(index)+'-'+Path(p).name)
                with Path(p).open('rb') as src, target.open('xb') as dst: shutil.copyfileobj(src, dst)
                verified(target, digest, sha); copies.append({'original': p, 'copy': str(target), 'sha256': digest})
            with Path(profile_pin[0][0]).open('rb') as src, frozen.open('xb') as dst: shutil.copyfileobj(src, dst)
            snapshot = {'kind': 'committed-owner-snapshot-v1', 'observedUtc': now(), 'request': request,
                        'sourceState': source_state, 'owners': owners, 'sourcePinCopies': copies}
            write(snapshot_path, snapshot); write(work/'capacity.json', capacity)
        paths = [Path(__file__), ROOT/'scripts/lib/building_owner_export.py', ROOT/'scripts/lib/building_shards.py',
                 ROOT/'scripts/lib/family_proofs.py', ROOT/'scripts/lib/country_osm.py', ROOT/'scripts/lib/storage_paths.py', ROOT/'scripts/prepare-global-places.py',
                 ROOT/'scripts/lib/owned_process.py', ROOT/'scripts/lib/java_toolchain.py', ROOT/'scripts/lib/windows_job.py',
                 ROOT/'scripts/run-windows-memory-bounded.py', ROOT/'config/layer-contract.json', ROOT/'config/source-credits.json',
                 ROOT/'config/toolchain-lock.json', args.config.resolve(), snapshot_path, frozen,
                 ROOT/'.tools/planetiler/planetiler-d88cf89.jar']
        pins = {str(p): sha(p) for p in paths}
        signature = {'kind': 'verified-committed-owner-subset-v1', 'pins': pins,
                     'maximumOutputBytes': maximum, 'maximumWorkBytes': scratch, 'reservedFreeBytes': reserve}
        def check_pins():
            if any(sha(Path(p)) != value for p, value in pins.items()):
                raise ValueError('Owner exporter implementation/evidence pins changed')
        with Assembly(partial, plan, signature) as assembly:
            assembly.connection.execute('PRAGMA max_page_count='+str(maximum//assembly.connection.execute('PRAGMA page_size').fetchone()[0]))
            assembly.verify_contents()
            completed = assembly.completed()
            for job_id, prior in completed.items():
                if prior != dict(owners[job_id], evidence=json.loads(owners[job_id]['evidence'])):
                    raise ValueError('Existing exported owner evidence differs')
            for job_id in selected:
                if job_id not in completed:
                    count = copy_owner(reader, assembly, job_id, owners[job_id], maximum, guard)
                    print('EXPORTED '+job_id+': '+str(count)+' exact owned tiles', flush=True)
                write(work/'progress.json', {'status': 'running', 'stage': 'copy', 'completedOwners': len(assembly.completed()), 'totalOwners': len(selected), 'updatedUtc': now()})
            check_parent(); check_pins(); assembly.verify_contents()
            credits = read(ROOT/'config/source-credits.json')
            summary = assembly.finalize_metadata(credits['attribution'], credits['license'])
            with assembly.connection:
                assembly.connection.execute('INSERT OR REPLACE INTO metadata VALUES(?,?)', ('rbt:ownership_scope', 'complete-selected-owner-plan'))
            summary.update(scope='complete-selected-owner-plan', parentOwners=len(parent['jobs']))
        report = work/('subset-'+uuid.uuid4().hex+'.validation.json')
        memory = work/('validate-'+uuid.uuid4().hex+'.memory.json')
        java = java_executable(ROOT); sdk = ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
        run([ROOT/'.tools/geo/python.exe', ROOT/'scripts/run-windows-memory-bounded.py', '--memory-mib', '4096', '--seconds', '21600', '--receipt', memory, '--', java, '-Xmx2g', '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow', '-cp', str(frozen)+os.pathsep+str(sdk), 'org.releasablebasemaptiles.rbt.ValidateArchive', partial, report], work, 'validate', os.environ.copy(), guard, ROOT)
        validation = read(report); resource = read(memory)
        if validation.get('status') != 'pass' or validation.get('tiles') != summary['tiles'] or resource.get('status') != 'complete' or resource['kernel']['aggregateCommitLimitBytes'] != 4*1024**3:
            raise ValueError('Exported building subset QA/resource evidence failed')
        check_parent(); check_pins(); guard()
        state = {'status': 'partial-development', 'parityAccepted': False, 'processingFailures': 0,
                 'signature': signature, 'scope': 'Verified complete selected owner rectangle; other layers absent',
                 'outputSha256': sha(partial), 'outputBytes': partial.stat().st_size,
                 'profileArtifactSha256': request['profileArtifactSha256'], 'ownership': summary,
                 'sourceManifest': str(source_manifest), 'sourceManifestSha256': sha(source_manifest),
                 'validationReport': str(report), 'validationReportSha256': sha(report),
                 'request': str(args.config.resolve()),
                 'sourceExport': {'kind': 'verified-committed-owner-subset-v1', 'snapshot': str(snapshot_path), 'snapshotSha256': sha(snapshot_path),
                                  'queries': reader.queries, 'maximumObservedReadSeconds': reader.maximum_read_seconds,
                                  'sourceFileId': list(reader.file_id), 'memoryReceipt': str(memory), 'memoryReceiptSha256': sha(memory)},
                 'completedUtc': now()}
        write(work/'pending-publication.json', state)
        # Verify the exact publishable receipt against the temporary filename.
        temporary_receipt = Path(str(partial)+'.build.json'); write(temporary_receipt, state)
        inspect_family(partial, sha, contract, credits_sha)
        os.rename(partial, output); os.replace(temporary_receipt, receipt)
        write(work/'progress.json', {'status': 'complete', 'output': str(output), 'owners': len(selected), 'tiles': summary['tiles'], 'completedUtc': now()})
        print('READY verified building owner subset '+str(output), flush=True)


if __name__ == '__main__': main()
