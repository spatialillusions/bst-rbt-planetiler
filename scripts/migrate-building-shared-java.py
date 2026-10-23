"""Recover the paused global building job through a narrow shared-JDK migration.

Backs up the complete checkpoint; verifies byte-identical complete JDK trees,
all historical data/proofs and the two reviewed helper replacements; commits
the already validated pending owner under its original signature, then changes
only helper/dependency pins in one metadata transaction. Never starts a job.
"""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil

from lib.building_java_migration import REPLACEMENTS, ADDITIONS, revised_signature, transition
from lib.building_relocation import digest
from lib.building_shards import Assembly, file_sha, canonical
from lib.java_toolchain import java_executable
from lib.owned_process import run

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('java_migration_common', ROOT / 'scripts/prepare-global-places.py')
common = importlib.util.module_from_spec(spec)
spec.loader.exec_module(common)
read, write = common.read, common.write


def generated(path):
    path = path.resolve()
    allowed = (ROOT / 'test-output').resolve()
    if path == allowed or not path.is_relative_to(allowed):
        raise ValueError('Migration artifacts must stay under test-output')
    return path


def java_tree(directory):
    if not (directory / 'release').is_file() or 'IMPLEMENTOR_VERSION="Temurin-25.0.4.1+1"' not in (directory / 'release').read_text():
        raise ValueError('Migration requires the exact original Temurin build')
    result = {}
    for path in sorted(directory.rglob('*')):
        if path.is_file():
            result[path.relative_to(directory).as_posix()] = {'bytes': path.stat().st_size, 'sha256': file_sha(path)}
    if not result or 'bin/java.exe' not in result or 'lib/modules' not in result:
        raise ValueError('Java runtime tree is incomplete')
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plan', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--work-directory', type=Path, required=True)
    parser.add_argument('--pause-receipt', type=Path, required=True)
    parser.add_argument('--record-directory', type=Path, required=True)
    args = parser.parse_args()
    work, output, record = map(generated, [args.work_directory, args.output, args.record_directory])
    partial = Path(str(output) + '.partial.mbtiles')
    if record.exists() or record.is_relative_to(work) or output.exists() or not partial.is_file():
        raise ValueError('Use a fresh separate recovery directory and a paused partial assembly')
    pause = read(args.pause_receipt)
    if pause.get('status') != 'paused' or pause.get('committedContentDigests') != 'pass' or pause.get('committedEvidenceHashes') != 'pass':
        raise ValueError('Complete verified paused recovery evidence is required')
    record.mkdir(parents=True)
    final_receipt = record / 'migration.json'
    report = {'status': 'preparing', 'kind': 'owned-building-shared-java-v1', 'startedUtc': common.now(),
              'migrationScriptSha256': file_sha(Path(__file__)), 'migrationLibrarySha256': file_sha(ROOT / 'scripts/lib/building_java_migration.py')}
    write(final_receipt, report)
    reserve = 64 * 1024**3

    def guard():
        if shutil.disk_usage(record).free < reserve:
            raise RuntimeError('Migration reached its 64-GiB free-space reserve')

    try:
        java = Path(java_executable(ROOT)).resolve()
        portable = ROOT / '.tools/jdk/jdk-25.0.4.1+1'
        shared = java.parent.parent
        if portable.resolve() == shared:
            raise ValueError('The shared JDK is not selected; migration would be unnecessary')
        print('Verifying both complete Java runtime trees', flush=True)
        original_runtime = java_tree(portable)
        shared_runtime = java_tree(shared)
        if original_runtime != shared_runtime:
            raise ValueError('Portable/shared Java runtime bytes differ; no migration permitted')
        runtime_proof = {'portable': str(portable), 'shared': str(shared), 'files': len(shared_runtime),
                         'bytes': sum(r['bytes'] for r in shared_runtime.values()), 'treeSha256': digest(shared_runtime),
                         'selectedJava': str(java), 'identical': True}
        report['runtimeIdentity'] = runtime_proof
        write(record / 'runtime-files.json', shared_runtime)
        with common.lock(work / 'manager.lock'), common.lock(Path(str(output) + '.assemble.lock')):
            native = read(work / 'native-run.json')
            if native.get('status') == 'running' and common.alive(native['pid']):
                raise ValueError('An associated owned stage is still running')
            import sqlite3
            with sqlite3.connect(partial.as_uri() + '?mode=ro', uri=True) as db:
                original = json.loads(db.execute("SELECT value FROM _rbt_state WHERE key='signature'").fetchone()[0])
            originals = {}
            for item in pause['pins']:
                relative = Path(item['path']).resolve().relative_to(ROOT).as_posix()
                if relative in REPLACEMENTS:
                    originals[relative] = item['recoveryCopy']
            reviewed = {p: file_sha(ROOT / p) for p in REPLACEMENTS | ADDITIONS}
            revised = revised_signature(original, ROOT, originals, reviewed, file_sha)
            report.update(oldSignature=original, newSignature=revised, reviewedHelpers=reviewed,
                          oldSignatureSha256=digest(original), newSignatureSha256=digest(revised), runtimeIdentical=True)
            write(record / 'reviewed-plan.json', report)
            plan = read(args.plan)
            with Assembly(partial, plan, original) as assembly:
                print('Verifying all committed tiles and historical evidence before backup', flush=True)
                assembly.verify_contents()
                owners = assembly.completed()
                tiles = assembly.connection.execute('SELECT count(*) FROM tiles').fetchone()[0]
                if len(owners) != pause['completedOwners'] or tiles != pause['committedTiles'] or partial.stat().st_size != pause['partialBytes']:
                    raise ValueError('Checkpoint differs from the exact verified pause')
                for owner in owners.values():
                    for artifact in owner['evidence']['artifacts']:
                        if file_sha(artifact['path']) != artifact['sha256']:
                            raise ValueError('Historical owner evidence changed')
                source = next(Path(p) for p in original['pins'] if p.endswith('overture-inputs\\global\\manifest.json') or p.endswith('overture-inputs/global/manifest.json'))
                raw = read(source)
                for row in raw['files']:
                    path = Path(row['path'])
                    stat = path.stat()
                    if stat.st_size != row['bytes'] or stat.st_mtime_ns != row['mtimeNs'] or file_sha(str(path) + '.source.json') != row['downloadManifestSha256']:
                        raise ValueError('Frozen raw source metadata/provenance changed: ' + str(path))
                if shutil.disk_usage(record).free < partial.stat().st_size + reserve:
                    raise RuntimeError('Insufficient space for the complete checkpoint backup')
                backup = record / 'before-shared-java.partial.mbtiles'
                print('Copying and hashing complete checkpoint backup', flush=True)
                shutil.copyfile(partial, backup)
                before_sha = file_sha(partial)
                if file_sha(backup) != before_sha:
                    raise ValueError('Complete checkpoint backup does not match')
                report.update(backup=str(backup), backupSha256=before_sha, backupBytes=backup.stat().st_size,
                              backupVerified=True, ownersBefore=len(owners), committedTilesBefore=tiles,
                              rawSourceMetadataAndReceiptsVerified=len(raw['files']))
                write(final_receipt, report)
                pending = pause['pendingOwner']
                if pending in owners or pending not in assembly.jobs:
                    raise ValueError('Pending owner differs from the exact paused state')
                candidate = work / 'shards' / (pending + '.mbtiles')
                selection = candidate.with_suffix('.selection.json')
                build = Path(str(candidate) + '.build.json')
                state = read(build)
                profile = work / 'frozen-profile.jar'
                sdk = ROOT / '.tools/planetiler/planetiler-d88cf89.jar'
                metrics = ROOT / 'test-output/performance' / ('bldg_' + digest(original)[:12] + '_' + pending) / 'metrics.json'
                if (file_sha(candidate) != pause['pendingArchiveSha256'] or state.get('status') != 'partial-development' or
                    state.get('processingFailures') != 0 or state.get('sdkGeometryFailureCount') != 0 or
                    state.get('osmPbfSourceRead') is not False or state.get('profileArtifactSha256') != file_sha(profile) or
                    state.get('buildingSelection', {}).get('sha256') != file_sha(selection) or
                    read(selection) != assembly.jobs[pending]['selection'] or read(metrics).get('exitCode') != 0):
                    raise ValueError('Pending owner identity/generation/measurement gate failed')
                validation = record / 'pending-owner.validation.json'
                print('Validating pending owner with the original frozen profile and identical shared Java', flush=True)
                run([java, '-Xmx2g', '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow',
                     '-Drbt.profile.sha256=' + file_sha(profile), '-cp', str(profile) + os.pathsep + str(sdk),
                     'org.releasablebasemaptiles.rbt.ValidateArchive', candidate, validation, '--allow-empty-owned-building-shard'],
                    record, 'validate-pending', os.environ.copy(), guard, ROOT)
                if read(validation).get('status') not in ('pass', 'pass-empty-owned-building-shard') or file_sha(candidate) != pause['pendingArchiveSha256']:
                    raise ValueError('Pending owner full QA/immutability gate failed')
                proof = {'archiveSha256': file_sha(candidate), 'profileArtifactSha256': file_sha(profile),
                         'artifacts': [{'path': str(p), 'sha256': file_sha(p)} for p in [selection, build, validation, metrics]]}
                owned = assembly.ingest(pending, candidate, proof, 64 * 1024**3, guard)
                report.update(pendingOwnerCommitted=pending, pendingOwnedTiles=owned, ownersAfter=len(assembly.completed()),
                              committedTilesAfter=assembly.connection.execute('SELECT count(*) FROM tiles').fetchone()[0])
                if revised_signature(original, ROOT, originals, reviewed, file_sha) != revised or java_tree(shared) != shared_runtime:
                    raise ValueError('Reviewed helper or Java runtime identity changed during validation')
                transition(assembly.connection, original, revised, report)
                print('Verifying every committed tile after the metadata transition', flush=True)
                assembly.verify_contents()
            with Assembly(partial, plan, revised):
                pass
            report.update(status='migrated-and-verified', completedUtc=common.now(), outputBytes=partial.stat().st_size,
                          committedContentDigests='pass', historicalEvidenceHashes='pass', resumeBlockedUntilPinReconciliation=False)
            write(final_receipt, report)
            progress = read(work / 'progress.json')
            progress.update(status='paused-ready-to-resume', completedOwners=report['ownersAfter'],
                            latestOwner=pending, latestOwnedTiles=owned, migrationEvidence=str(final_receipt),
                            resumeBlockedUntilPinReconciliation=False, updatedUtc=common.now())
            write(work / 'progress.json', progress)
            record_path = ROOT / 'test-data/download-logs/building-shards-run.json'
            previous = read(record_path)
            previous.update(status='paused-ready-to-resume', migrationEvidence=str(final_receipt),
                            resumeBlockedUntilPinReconciliation=False)
            write(record_path, previous)
        print(json.dumps({'status': report['status'], 'owners': report['ownersAfter'], 'tiles': report['committedTilesAfter'],
                          'pins': len(revised['pins']), 'receipt': str(final_receipt)}), flush=True)
    except BaseException as error:
        report.update(status='failed', error=str(error), completedUtc=common.now())
        write(final_receipt, report)
        raise


if __name__ == '__main__':
    main()
