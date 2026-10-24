"""Merge a verified same-planet dependency supplement and publish audited input."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import sys
import time
import uuid
from lib.country_osm import load_spec, input_identity, read, sha, verify_members
from lib.owned_process import run, now
from lib.windows_job import physical_memory

ROOT = Path(__file__).resolve().parents[1]
module = importlib.util.spec_from_file_location('country_completion_common', ROOT/'scripts/prepare-global-places.py')
common = importlib.util.module_from_spec(module); module.loader.exec_module(common)
write = common.write


def memory_proof(path, limit=None):
    state = read(path); kernel = state.get('kernel', {})
    actual = kernel.get('aggregateCommitLimitBytes', 0)
    if state.get('status') != 'complete' or state.get('exitCode') != 0 or kernel.get('limitFlags') != 0x2200 or kernel.get('processCommitLimitBytes') != 0 or not 64*1024**2 <= actual <= 16*1024**3 or actual != state.get('admission', {}).get('aggregateCommitLimitBytes') or limit is not None and actual != limit:
        raise ValueError('Missing/incompatible successful aggregate memory proof: '+str(path))
    return state


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--config', type=Path, required=True)
    parser.add_argument('--base-work', type=Path, required=True)
    parser.add_argument('--diagnostic-work', type=Path, required=True)
    parser.add_argument('--diagnostic-resource', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--work-directory', type=Path, required=True)
    parser.add_argument('--memory-mib', type=int, default=8192)
    parser.add_argument('--maximum-seconds', type=int, default=21600)
    parser.add_argument('--maximum-output-gib', type=float, default=16)
    parser.add_argument('--maximum-work-gib', type=float, default=24)
    parser.add_argument('--maximum-context-gib', type=float, default=4)
    parser.add_argument('--reserve-free-gib', type=float, default=64)
    parser.add_argument('--additional-reserved-gib', type=float, default=80)
    args = parser.parse_args()
    spec = load_spec(args.config, ROOT)
    base = args.base_work.resolve(); diagnostic = args.diagnostic_work.resolve()
    work = args.work_directory.resolve(); output = args.output.resolve()
    allowed = (ROOT/'test-output').resolve()
    if os.name != 'nt' or any(not p.is_relative_to(allowed) for p in [base, diagnostic, work]) or work == allowed or work in [base, diagnostic] or any(work.is_relative_to(p) or p.is_relative_to(work) for p in [base, diagnostic]) or output.is_relative_to(work) or not any(output.is_relative_to((ROOT/p).resolve()) for p in ['test-output', 'test-data/extracts']):
        raise ValueError('Use separate generated Windows completion output/work and retained evidence directories')
    if not 256 <= args.memory_mib <= 16384 or not 30 <= args.maximum_seconds <= 21600 or not 0 < args.maximum_output_gib <= 64 or not 0 < args.maximum_work_gib <= 128 or not 0 < args.maximum_context_gib <= 16 or not 0 <= args.reserve_free_gib <= 1024 or not 0 <= args.additional_reserved_gib <= 1024:
        raise ValueError('Invalid country completion resource budgets')
    source = base/'country.staging.osm.pbf'; supplement_report = diagnostic/'diagnostic.json'
    source_initial = source.stat(); supplement_initial = None
    resource_path = (args.diagnostic_resource or diagnostic/'resource.json').resolve()
    output.parent.mkdir(parents=True, exist_ok=True); work.mkdir(parents=True, exist_ok=True)
    partial = work/'country.merged.osm.pbf'; manifest = Path(str(output)+'.source.json')
    pending = work/'pending-publication.json'; checkpoint_path = work/'merge.complete.json'
    maximum = int(args.maximum_output_gib*1024**3); scratch = int(args.maximum_work_gib*1024**3)
    reserve = int((args.reserve_free_gib+args.additional_reserved_gib)*1024**3); started = time.monotonic()
    def guard():
        if time.monotonic()-started > args.maximum_seconds:
            raise RuntimeError('Country member completion deadline exceeded')
        if shutil.disk_usage(work).free < reserve or physical_memory()['availablePhysicalBytes'] < 8*1024**3:
            raise RuntimeError('Country member completion reached reserved host capacity')
        size = 0
        for p in work.rglob('*'):
            try:
                if p.is_file(): size += p.stat().st_size
            except FileNotFoundError: pass
        if size > scratch or partial.exists() and partial.stat().st_size > maximum:
            raise RuntimeError('Country member completion exceeded output/work capacity')
        if (source.stat().st_size, source.stat().st_mtime_ns) != (source_initial.st_size, source_initial.st_mtime_ns):
            raise RuntimeError('Preserved country extraction changed during completion')
        if supplement_initial is not None and (supplement.stat().st_size, supplement.stat().st_mtime_ns) != (supplement_initial.st_size, supplement_initial.st_mtime_ns):
            raise RuntimeError('Recovered supplement changed during completion')
    with common.lock(work/'manager.lock'), common.lock(Path(str(output)+'.prepare.lock')):
        native = work/'native-run.json'
        if native.exists() and (old := read(native)).get('status') == 'running' and common.alive(old['pid']):
            raise ValueError('Completion native worker is still live')
        guard(); parent = (ROOT/spec['input']).resolve()
        parent_identity = input_identity(parent, spec['inputSha256'], spec['inputBytes'])
        original = read(base/'extraction.complete.json'); recovery = read(supplement_report)
        if original.get('status') != 'verified-native-extraction' or sha(source) != original['sha256'] or source.stat().st_size != original['bytes'] or recovery.get('status') != 'complete-dependency-supplement-not-country-publication' or recovery['sourceSha256'] != original['sha256'] or recovery['parent'] != parent_identity:
            raise ValueError('Base extraction or recovered dependency provenance differs')
        for item in [*original['artifacts'], *recovery['artifacts']]:
            if sha(Path(item['path'])) != item['sha256']:
                raise ValueError('Original extraction/recovery evidence changed')
        for p, digest in recovery['pins'].items():
            if sha(Path(p)) != digest:
                raise ValueError('Recovery source/code pins changed')
        if recovery['pins'].get(str(args.config.resolve())) != sha(args.config):
            raise ValueError('Recovery used a different country recipe')
        supplement = Path(recovery['path']).resolve()
        supplement_initial = supplement.stat()
        if supplement.parent != diagnostic or supplement.stat().st_size != recovery['bytes'] or sha(supplement) != recovery['sha256']:
            raise ValueError('Recovered supplement bytes differ')
        resource = memory_proof(resource_path)
        command = resource['command']
        expected_flags = {'--base-work': base, '--config': args.config.resolve(), '--work-directory': diagnostic}
        if len(command) != 8 or Path(command[0]).resolve() != (ROOT/'.tools/geo/python.exe').resolve() or Path(command[1]).resolve() != (ROOT/'scripts/diagnose-country-member-gaps.py').resolve() or {command[i]: Path(command[i+1]).resolve() for i in range(2, 8, 2)} != expected_flags:
            raise ValueError('Recovery memory receipt belongs to a different command/input')
        osmium = ROOT/'.tools/geo/Library/bin/osmium.exe'
        # Native extraction receipt ties the rejected bytes to the same frozen
        # parent and geometric selection, rather than trusting an arbitrary PBF.
        original_receipt = base/'extract.memory.json'; native_config = base/'osmium-config.json'
        evidence = {str(Path(x['path']).resolve()): x['sha256'] for x in original['artifacts']}
        if any(evidence.get(str(p)) != sha(p) for p in [original_receipt, native_config]):
            raise ValueError('Original extraction command/config evidence is missing')
        original_resource = memory_proof(original_receipt)
        expected_command = list(map(str, [osmium, 'extract', '--config', native_config, '--strategy', 'smart', '--option', 'types=multipolygon,boundary,waterway', '--set-bounds', '--verbose', '--no-progress', parent]))
        config = read(native_config)
        if original_resource['command'] != expected_command or Path(config['directory']).resolve() != base or len(config['extracts']) != 1 or config['extracts'][0]['output'] != source.name or config['extracts'][0]['bbox'] != spec['processingBounds']:
            raise ValueError('Original extraction was not the declared parent/selection')
        ids = diagnostic/'missing-way-ids.txt'
        paths = [Path(__file__), ROOT/'scripts/check-country-merge-inputs.py', ROOT/'scripts/lib/country_completion.py',
                 ROOT/'scripts/lib/country_osm.py', ROOT/'scripts/lib/storage_paths.py', ROOT/'scripts/lib/owned_process.py', ROOT/'scripts/lib/windows_job.py',
                 ROOT/'scripts/run-windows-memory-bounded.py', ROOT/'scripts/prepare-global-places.py', ROOT/'scripts/check-osm-context.py',
                 ROOT/'config/osm-area-rules.json', ROOT/'config/osm-relation-member-rules.json', ROOT/'config/geo-environment-win-64.lock',
                 args.config.resolve(), ROOT/spec['outline']['path'], osmium, supplement_report, resource_path,
                 base/'extraction.complete.json', ids, original_receipt, native_config]
        pins = {str(p.resolve()): sha(p) for p in paths}
        signature = {'kind': 'country-member-completed-osm-v1', 'recipe': spec, 'parent': parent_identity,
                     'baseSha256': original['sha256'], 'supplementSha256': recovery['sha256'], 'pins': pins,
                     'memoryMiB': args.memory_mib, 'maximumOutputBytes': maximum, 'maximumWorkBytes': scratch,
                     'maximumContextBytes': int(args.maximum_context_gib*1024**3), 'reservedFreeBytes': reserve}
        signature_sha = hashlib.sha256(json.dumps(signature, sort_keys=True).encode()).hexdigest()
        def check_pins():
            guard()
            if any(sha(Path(p)) != digest for p, digest in pins.items()):
                raise ValueError('Country completion pinned inputs/helpers changed')
            if input_identity(parent, spec['inputSha256'], spec['inputBytes']) != parent_identity:
                raise ValueError('Frozen parent identity changed')
        def restore(state):
            for suffix, key in [('.area-check.json', 'mappedAreaRelationReferences'), ('.river-check.json', 'waterwayRelationReferences')]:
                p = Path(str(output)+suffix)
                if p.exists() and read(p) != state[key]: raise ValueError('Published member sidecar changed')
                if not p.exists(): write(p, state[key])
        if output.exists():
            state = read(manifest if manifest.exists() else pending)
            if state.get('status') != 'complete' or state.get('signatureSha256') != signature_sha or state['bytes'] != output.stat().st_size or state['sha256'] != sha(output):
                raise ValueError('Existing completed country output has incompatible identity/budgets')
            for item in state['artifacts']:
                if sha(Path(item['path'])) != item['sha256']: raise ValueError('Completion evidence changed')
            verify_members(state['mappedAreaRelationReferences'], state['waterwayRelationReferences'], state['sha256'])
            check_pins(); restore(state)
            if not manifest.exists(): os.replace(pending, manifest)
            print('CACHED member-completed country '+str(output), flush=True); return
        capacity = {'checkedUtc': now(), 'freeBytes': shutil.disk_usage(work).free, 'requiredBytes': maximum+scratch+reserve,
                    'maximumOutputBytes': maximum, 'maximumWorkBytes': scratch, 'reservedFreeBytes': reserve,
                    'aggregateNativeCommitLimitBytes': args.memory_mib*1024**2, 'host': physical_memory()}
        if capacity['freeBytes'] < capacity['requiredBytes']: raise ValueError('Country completion capacity preflight failed')
        write(work/'capacity.json', capacity)
        stage_logs = {}
        def stage(name, arguments):
            attempt = name+'-'+uuid.uuid4().hex
            receipt = work/(attempt+'.memory.json')
            stage_logs[name] = work/(attempt+'.stdout.log')
            run([sys.executable, ROOT/'scripts/run-windows-memory-bounded.py', '--memory-mib', args.memory_mib,
                 '--seconds', max(2, int(args.maximum_seconds-(time.monotonic()-started))), '--receipt', receipt,
                 '--', *arguments], work, attempt, os.environ.copy(), guard, ROOT)
            memory_proof(receipt, args.memory_mib*1024**2); check_pins(); return receipt
        if checkpoint_path.exists():
            checkpoint = read(checkpoint_path)
            if checkpoint['signatureSha256'] != signature_sha or not partial.exists() or partial.stat().st_size != checkpoint['bytes'] or sha(partial) != checkpoint['sha256']:
                raise ValueError('Merged checkpoint differs; preserve it and use fresh paths')
            for item in checkpoint['artifacts']:
                if sha(Path(item['path'])) != item['sha256']: raise ValueError('Merged checkpoint evidence changed')
            proofs = [Path(item['path']) for item in checkpoint['artifacts']]
            print('REUSED verified merged country checkpoint', flush=True)
        else:
            if partial.exists(): raise ValueError('Unverified merge exists; preserve it and choose fresh work')
            overlap = work/('merge-inputs-'+uuid.uuid4().hex+'.json')
            proofs = [stage('base-fileinfo', [osmium, 'fileinfo', '--extended', '--json', source])]
            proofs.append(stage('merge-inputs', [sys.executable, ROOT/'scripts/check-country-merge-inputs.py', '--base', source,
                         '--base-sha256', original['sha256'], '--supplement', supplement, '--supplement-sha256', recovery['sha256'], '--ids', ids, '--output', overlap]))
            base_info_path = stage_logs['base-fileinfo']
            proofs.append(overlap); proofs.append(base_info_path)
            base_info = read(base_info_path)
            if not base_info['data']['objects_ordered'] or base_info['data']['multiple_versions']:
                raise ValueError('Base country input is not an ordered single snapshot')
            proofs.append(stage('merge', [osmium, 'merge', source, supplement, '--verbose', '--no-progress', '-o', partial]))
            checkpoint = {'status': 'verified-native-merge', 'signatureSha256': signature_sha, 'bytes': partial.stat().st_size,
                          'sha256': sha(partial), 'overlapReport': str(overlap), 'baseFileInfo': str(base_info_path),
                          'artifacts': [{'path': str(p), 'sha256': sha(p)} for p in proofs]}
            write(checkpoint_path, checkpoint)
        proofs.append(stage('node-references', [osmium, 'check-refs', partial]))
        proofs.append(stage('context', [sys.executable, ROOT/'scripts/check-osm-context.py', partial, '--work-directory', work/'context', '--maximum-database-gib', args.maximum_context_gib]))
        proofs.append(stage('fileinfo', [osmium, 'fileinfo', '--extended', '--json', partial]))
        info_path = stage_logs['fileinfo']
        info = read(info_path); base_info = read(Path(checkpoint['baseFileInfo'])); overlap = read(Path(checkpoint['overlapReport']))
        if not info['data']['objects_ordered'] or info['data']['multiple_versions'] or overlap.get('status') != 'pass':
            raise ValueError('Merged input ordering/snapshot/overlap audit failed')
        expected_counts = {key: count+overlap['newObjects'][key] for key, count in base_info['data']['count'].items()}
        if info['data']['count'] != expected_counts or overlap['supplement']['ways'] != recovery['missingWays']:
            raise ValueError('Merged input object counts differ from exact supplement union')
        digest = sha(partial); area = read(Path(str(partial)+'.area-check.json')); river = read(Path(str(partial)+'.river-check.json'))
        verify_members(area, river, digest); check_pins()
        if sha(source) != original['sha256'] or sha(supplement) != recovery['sha256']:
            raise ValueError('Country merge source bytes changed before publication')
        state = {'status': 'complete', 'kind': 'country-member-completed-osm-v1', 'id': spec['id'],
                 'signature': signature, 'signatureSha256': signature_sha, 'path': str(output), 'bytes': partial.stat().st_size, 'sha256': digest,
                 'inputSha256': parent_identity['sha256'], 'parentSourceSha256': parent_identity['sha256'], 'inputBytes': parent_identity['bytes'],
                 'processingBounds': spec['processingBounds'], 'comparisonBounds': spec['comparisonBounds'], 'countryOutline': spec['outline'],
                 'nodeReferences': 'complete', 'mappedAreaRelationReferences': area, 'waterwayRelationReferences': river, 'fileInfo': info,
                 'completion': {'baseSha256': original['sha256'], 'supplementSha256': recovery['sha256'], 'missingWaysRecovered': recovery['missingWays'], 'objectConservation': overlap, 'expectedObjectCounts': expected_counts},
                 'spatialContext': {'scope': spec['spatialContext'], 'globalClosureProven': False, 'note': 'Required members repaired; no global dissolve/rank/containment closure claim.'},
                 'capacity': capacity, 'artifacts': [{'path': str(p), 'sha256': sha(p)} for p in [*proofs, checkpoint_path, info_path, supplement_report, resource_path]],
                 'completedUtc': now()}
        write(pending, state); os.rename(partial, output); restore(state); os.replace(pending, manifest)
        print('READY member-completed country '+str(output)+' '+digest, flush=True)


if __name__ == '__main__': main()
