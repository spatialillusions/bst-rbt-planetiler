"""Generate the disjoint 54-layer country core with explicit bounded parallel workers.

Versioned controller: legacy producers and completed source pins stay unchanged.

Buildings, land cover and cemeteries retain their separate context-aware
controllers. Successful publication is structural/source QA, not parity approval.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import shutil
import sys
import zipfile
from lib import core_family as core
from lib import graph_keys
from lib import military_core
from lib import hardware_policy
from lib.country_osm import bounds, contains, read, sha
from lib.java_toolchain_portable import java_executable
from lib.generated_files import apparent_bytes
from lib.owned_process import now, run

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('country_core_common', ROOT/'scripts/prepare-global-places.py')
common = importlib.util.module_from_spec(spec); spec.loader.exec_module(common)
write = common.write
OPTIONS = {'tagCompatibility': 'reference-2026-09', 'nodeCoordinates': 'imposm', 'multipolygonSegments': 'planetiler',
           'polygonRepairOrder': 'planetiler', 'polygonGrid': 'planetiler', 'pointGrid': 'planetiler',
           'pointPlacement': 'planetiler', 'tinyPolygonReduction': 'off', 'landcoverSimplifier': 'jts',
           'landcoverUnion': 'jts', 'pointOrder': 'tippecanoe', 'lineOrder': 'tippecanoe'}


def profile_options(mode, military_mode='legacy'):
    military_core.validate(military_mode)
    return {**OPTIONS, 'jtsGraphKeys': graph_keys.validate(mode), **(military_core.OPTIONS if military_mode == 'original' else {})}


def profile_arguments(options):
    flags = {'tagCompatibility':'tag-compatibility', 'nodeCoordinates':'node-coordinates', 'multipolygonSegments':'multipolygon-segments',
             'polygonRepairOrder':'polygon-repair-order', 'polygonGrid':'polygon-grid', 'pointGrid':'point-grid', 'pointPlacement':'point-placement',
             'tinyPolygonReduction':'tiny-polygon-reduction', 'landcoverSimplifier':'landcover-simplifier', 'landcoverUnion':'landcover-union',
             'pointOrder':'point-order', 'lineOrder':'line-order', 'jtsGraphKeys':'jts-graph-keys',
             'militaryGrid':'military-grid', 'militaryLabels':'military-labels', 'militaryCleaner':'military-cleaner'}
    return ['--'+flags[key]+'='+value for key,value in options.items()]


def generated(path):
    path = path.resolve(); allowed = (ROOT/'test-output').resolve()
    if path == allowed or not path.is_relative_to(allowed): raise ValueError('Core output/work must be inside test-output')
    return path


def memory_proof(path, maximum, minimum):
    state = read(path); kernel = state.get('kernel', {})
    if state.get('status') != 'complete' or state.get('exitCode') != 0 or kernel.get('limitFlags') != 0x2200 or kernel.get('processCommitLimitBytes') != 0 or kernel.get('aggregateCommitLimitBytes') != maximum or state.get('minimumHostFreeBytes') != minimum:
        raise ValueError('Core stage has missing/failed/different aggregate memory proof')


def execution_controls(args):
    values = [args.join_threads, args.finish_render_threads, args.water_union_threads, args.qa_threads]
    if any(not 1 <= value <= 32 for value in values) or not 1 <= args.geometry_native_workers <= 8:
        raise ValueError('Invalid shared core worker budget')
    # Conservative reservation, even though the current core recipe excludes LC/native repairs.
    native_mib = 4096 if args.geometry_native_workers == 1 else args.geometry_native_workers * 2048
    if int(args.heap[:-1])*1024 + native_mib + 2048 > args.memory_mib:
        raise ValueError('Core heap plus native reservation and overhead exceeds aggregate cap')
    return dict(joinThreads=args.join_threads, finishRenderThreads=args.finish_render_threads,
                waterUnionThreads=args.water_union_threads, geometryNativeWorkers=args.geometry_native_workers,
                qaThreads=args.qa_threads, jobMemoryMiB=args.memory_mib)


def execution_arguments(execution):
    flags = dict(joinThreads='join-threads', finishRenderThreads='finish-render-threads',
                 waterUnionThreads='water-union-threads', geometryNativeWorkers='geometry-native-workers',
                 jobMemoryMiB='geometry-job-memory-mib')
    return ['--'+flag+'='+str(execution[key]) for key, flag in flags.items()]


def require_parallel_profile(profile):
    graph_keys.require_profile(profile)
    if not profile.is_file(): raise ValueError('Stage a qualified isolated profile in WORK/frozen-profile.jar')
    with zipfile.ZipFile(profile) as jar:
        required = {'org/releasablebasemaptiles/rbt/RbtMain.class', 'com/onthegomap/planetiler/VectorTile.class',
                    'org/releasablebasemaptiles/rbt/geometry/NativeGeometryWorkers.class',
                    'org/releasablebasemaptiles/rbt/geometry/ParallelFinishRenderer.class',
                    'org/releasablebasemaptiles/rbt/geometry/CompletionWorkQueue.class'}
        if not required <= set(jar.namelist()): raise ValueError('Core requires a qualified parallel overlay profile')


def verify_execution(build, execution, signature=None):
    if any(build.get(key) != execution[key] for key in ['joinThreads', 'finishRenderThreads', 'geometryNativeWorkers']):
        raise ValueError('Actual core worker settings differ from request')
    if not set(execution_arguments(execution)) <= set(build.get('commandArguments', [])):
        raise ValueError('Actual core execution arguments differ from request')
    if signature is not None and 'military' in signature:
        return military_core.verify_native(build, signature)
    pool = build.get('nativeGeometryPool', {})
    if pool.get('failed') or pool.get('completedCalls', 0) != 0:
        raise ValueError('Unexpected native work in the non-LC, native-repair-disabled core recipe')
    return []


def hash_paths(paths, threads=4):
    with ThreadPoolExecutor(max_workers=threads) as pool:
        return dict(zip(map(str, paths), pool.map(sha, paths)))


def verify_parallel_qa(qa, execution):
    workers = qa.get('workers', {})
    if workers.get('threads') != execution['qaThreads'] or workers.get('completed') != qa.get('tiles'):
        raise ValueError('Core full QA lacks the requested complete parallel execution proof')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--expected-parent-sha256', required=True)
    parser.add_argument('--dam-context', type=Path, required=True)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--work-directory', type=Path, required=True)
    parser.add_argument('--bounds', help='Optional emission rectangle within the verified country processing bounds')
    parser.add_argument('--heap', default='24g'); parser.add_argument('--threads', type=hardware_policy.worker_argument, default='auto')
    parser.add_argument('--memory-mib', type=int, default=32768)
    parser.add_argument('--join-threads', type=hardware_policy.worker_argument, default='auto')
    parser.add_argument('--finish-render-threads', type=hardware_policy.worker_argument, default='auto')
    parser.add_argument('--water-union-threads', type=hardware_policy.worker_argument, default='auto')
    parser.add_argument('--geometry-native-workers', type=hardware_policy.worker_argument, default='auto')
    parser.add_argument('--qa-threads', type=hardware_policy.worker_argument, default='auto')
    parser.add_argument('--jts-graph-keys', choices=graph_keys.MODES, default='legacy')
    parser.add_argument('--military-mode', choices=military_core.MODES, default='legacy')
    parser.add_argument('--disdi-path', type=Path)
    parser.add_argument('--disdi-manifest', type=Path)
    parser.add_argument('--maximum-seconds', type=int, default=43200)
    parser.add_argument('--minimum-host-free-mib', type=int, default=8192)
    parser.add_argument('--reserve-host-mib', type=int, default=16384)
    parser.add_argument('--reserve-other-mib', type=int, default=10240)
    parser.add_argument('--maximum-output-gib', type=float, default=32)
    parser.add_argument('--maximum-scratch-gib', type=float, default=128)
    parser.add_argument('--reserve-free-gib', type=float, default=64)
    parser.add_argument('--additional-reserved-gib', type=float, default=80)
    args = parser.parse_args(); source = args.input.resolve(); work = generated(args.work_directory); output = generated(args.output)
    if work.is_relative_to(output) or output.is_relative_to(work) or output == source or not re.fullmatch('[0-9a-f]{64}', args.expected_parent_sha256):
        raise ValueError('Use separate core input/output/work and a pinned planet parent')
    if not re.fullmatch('[1-9][0-9]*g', args.heap) or not 4096 <= args.memory_mib <= 45056 or int(args.heap[:-1])*1024 > args.memory_mib-2048 or not 30 <= args.maximum_seconds <= 86400:
        raise ValueError('Invalid core heap/aggregate/deadline budget')
    if any(not 0 <= x <= 65536 for x in [args.minimum_host_free_mib, args.reserve_host_mib, args.reserve_other_mib]) or not 0 < args.maximum_output_gib <= 64 or not 0 < args.maximum_scratch_gib <= 128 or any(not 0 <= x <= 1024 for x in [args.reserve_free_gib, args.additional_reserved_gib]):
        raise ValueError('Invalid core host/disk capacity budget')
    options = profile_options(args.jts_graph_keys, args.military_mode)
    original_military = args.military_mode == 'original'
    if original_military and (args.disdi_path is None or args.disdi_manifest is None) or not original_military and (args.disdi_path is not None or args.disdi_manifest is not None):
        raise ValueError('Use both explicit raw DISDI paths only with --military-mode=original')
    work.mkdir(parents=True, exist_ok=True); output.parent.mkdir(parents=True, exist_ok=True)
    with common.lock(work/'manager.lock'), common.lock(Path(str(output)+'.core.lock')):
        profile = work/'frozen-profile.jar'; require_parallel_profile(profile)
        selected_disdi = None; military = None
        if original_military:
            military_core.require_profile(profile)
            selected_disdi = military_core.source_inventory(ROOT, args.disdi_path, args.disdi_manifest)
            military = {'mode': 'original', 'source': selected_disdi, 'runtime': military_core.freeze_runtime(ROOT, work),
                        'performanceDirectory': str((ROOT/'test-output/performance').resolve())}
        controller = work/'frozen-controller.py'
        if controller.exists():
            if sha(controller) != sha(Path(__file__)): raise ValueError('Frozen controller differs; choose fresh work')
        else: shutil.copyfile(Path(__file__), controller)
        hardware_path = work/'hardware-plan.json'
        hardware = hardware_policy.resolve_arguments(args, hardware_path, args.memory_mib)
        execution = execution_controls(args)
        print('WORKERS '+json.dumps(hardware['selected'], sort_keys=True), flush=True)
        receipt = Path(str(output)+'.core.json'); manifest = Path(str(source)+'.source.json'); state = read(manifest)
        actual = core.verify_country(source, state, args.expected_parent_sha256, sha(ROOT/'config/osm-area-rules.json'))
        emission = bounds(list(map(float, args.bounds.split(',')))) if args.bounds else state['processingBounds']
        if not contains(state['processingBounds'], emission): raise ValueError('Core emission bounds exceed verified country processing context')
        layers = core.core_layers(ROOT/'config/layer-contract.json'); inventory = core.auxiliary_inventory(ROOT, selected_disdi)
        dam = args.dam_context.resolve(); dam_proof = core.verify_dam(dam, core.dam_identity(ROOT, actual['sha256'], profile, options['tagCompatibility'], options['jtsGraphKeys']))
        java = java_executable(ROOT); sdk = ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
        if not java: raise ValueError('Initialize the pinned JDK')
        paths = [Path(__file__), controller, ROOT/'scripts/lib/generated_files.py', ROOT/'scripts/lib/core_family.py', ROOT/'scripts/lib/country_osm.py', ROOT/'scripts/lib/storage_paths.py', ROOT/'scripts/lib/owned_process.py',
                 ROOT/'scripts/prepare-global-places.py', ROOT/'scripts/run-windows-large-job.py', ROOT/'scripts/lib/windows_large_job.py',
                 ROOT/'scripts/lib/windows_job.py', ROOT/'scripts/lib/java_toolchain_portable.py', ROOT/'scripts/Run-Rbt.ps1', ROOT/'scripts/Measure-Rbt.ps1',
                 ROOT/'scripts/Use-Toolchain.ps1', ROOT/'scripts/Resolve-SharedJava.ps1', manifest, profile, sdk, Path(java), Path(java).parent.parent/'release',
                 ROOT/'config/layer-contract.json', ROOT/'config/source-credits.json', ROOT/'config/toolchain-lock.json', ROOT/'config/source-geometry-exceptions.json',
                 ROOT/'config/osm-area-rules.json', dam, Path(str(dam)+'.source.json'), ROOT/'vendor/rbt-schema/import/imposm_base.yml']
        paths.append(ROOT/'scripts/lib/graph_keys.py')
        paths.append(ROOT/'scripts/lib/military_core.py')
        paths += [ROOT/'scripts/lib/hardware_policy.py', hardware_path]
        if original_military:
            paths += [ROOT/'config/disdi-source-preparation.json', Path(selected_disdi['rawPreparation']['path']), *military_core.runtime_paths(military['runtime'])]
        paths += sorted((ROOT/'vendor/rbt-schema/import/osm').glob('*.yml'))
        paths += [Path(row['path']) for group in inventory for row in [group['manifest'], *group['files']]]
        paths = list(dict.fromkeys(Path(p).resolve() for p in paths))
        pins = hash_paths(paths, hardware['selected']['hash_threads'])
        signature = {'kind': 'country-core-family-v1', 'input': str(source), 'sourceSha256': actual['sha256'], 'parentSourceSha256': args.expected_parent_sha256,
                     'execution': execution, 'layers': layers, 'processingBounds': state['processingBounds'], 'bounds': emission, 'heap': args.heap, 'threads': args.threads,
                     'nodemapType': 'sortedtable', 'nodemapStorage': 'mmap', 'profileOptions': options, 'damContext': dam_proof,
                     'memoryMiB': args.memory_mib, 'maximumSeconds': args.maximum_seconds, 'minimumHostFreeMiB': args.minimum_host_free_mib,
                     'reserveHostMiB': args.reserve_host_mib, 'reserveOtherMiB': args.reserve_other_mib,
                     'maximumOutputGiB': args.maximum_output_gib, 'maximumScratchGiB': args.maximum_scratch_gib,
                     'reserveFreeGiB': args.reserve_free_gib, 'additionalReservedGiB': args.additional_reserved_gib,
                     'output': str(output), 'workDirectory': str(work), 'hardwarePlan': str(hardware_path), 'pins': pins}
        if original_military: signature['military'] = military
        digest = hashlib.sha256(json.dumps(signature, sort_keys=True).encode()).hexdigest()
        if output.exists():
            old = read(receipt) if receipt.exists() else {}
            if old.get('status') != 'validated-core-family-development' or old.get('signatureSha256') != digest or old.get('outputSha256') != sha(output) or old.get('outputBytes') != output.stat().st_size:
                raise ValueError('Existing core output has different/unverified provenance; use fresh paths')
            for item in old['artifacts']:
                if sha(item['path']) != item['sha256']: raise ValueError('Core publication evidence changed')
            if original_military:
                core.publication_context(old, read(str(output)+'.build.json'), layers, sha(ROOT/'config/layer-contract.json'), sha(ROOT/'config/source-credits.json'))
            print('CACHED country core '+str(output), flush=True); return
        native = work/'native-run.json'
        if native.exists() and read(native).get('status') == 'running' and common.alive(read(native)['pid']): raise ValueError('Core child is still alive')
        if receipt.exists() or (work/'request.json').exists(): raise ValueError('Preserve failed core evidence and use fresh output/work')
        maximum = int(args.maximum_output_gib*1024**3); scratch = int(args.maximum_scratch_gib*1024**3); reserve = int((args.reserve_free_gib+args.additional_reserved_gib)*1024**3)
        capacity = {'checkedUtc': now(), 'freeBytes': shutil.disk_usage(work).free, 'requiredBytes': maximum+scratch+reserve,
                    'maximumOutputBytes': maximum, 'maximumScratchBytes': scratch, 'reservedFreeBytes': reserve}
        write(work/'capacity.json', capacity)
        if capacity['freeBytes'] < capacity['requiredBytes']: raise ValueError('Core disk capacity preflight failed')
        write(work/'request.json', signature)
        run_id = 'core_'+digest[:12]; performance = ROOT/'test-output/performance'/run_id
        stat_paths = [source, *map(Path, pins)]
        stats = {p: (p.stat().st_size, p.stat().st_mtime_ns) for p in stat_paths}
        def guard():
            if shutil.disk_usage(work).free < reserve or sum(apparent_bytes(directory) for directory in [work, performance]) > scratch or output.exists() and output.stat().st_size > maximum:
                raise RuntimeError('Core disk/output/scratch capacity exhausted')
            if any((p.stat().st_size, p.stat().st_mtime_ns) != value for p, value in stats.items()): raise RuntimeError('Core source/helper/runtime changed')
        def check_pins():
            guard()
            if sha(source) != actual['sha256'] or hash_paths(list(map(Path, pins)), hardware['selected']['hash_threads']) != pins: raise ValueError('Core frozen source/pins changed')
        def stage(name, command, memory):
            resource = work/(name+'.memory.json')
            bounded = [sys.executable, ROOT/'scripts/run-windows-large-job.py', '--memory-mib', memory, '--seconds', args.maximum_seconds,
                       '--receipt', resource, '--minimum-host-free-mib', args.minimum_host_free_mib, '--reserve-host-mib', args.reserve_host_mib,
                       '--reserve-other-mib', args.reserve_other_mib, '--', *command]
            run(bounded, work, name, environment, guard, ROOT)
            memory_proof(resource, memory*1024**2, args.minimum_host_free_mib*1024**2); check_pins()
            return resource
        def file(name): return next(row['files'][0]['path'] for row in inventory if row['id'] == name)
        environment = os.environ.copy(); environment['RBT_HEAP'] = args.heap; environment['RBT_PROFILE_ARTIFACT'] = str(profile)
        arguments = ['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', ROOT/'scripts/Measure-Rbt.ps1', '-RunId', run_id,
                     '--layers='+','.join(layers), '--osm-path='+str(source), '--output='+str(output), '--bounds='+','.join(map(str, emission)),
                     '--region=country-core', '--minzoom=0', '--maxzoom=13', '--threads='+str(args.threads), '--nodemap-type=sortedtable', '--nodemap-storage=mmap',
                     '--nga-places-path='+file('nga_geonames_populated_places'), '--nga-places-manifest='+str(ROOT/'test-data/auxiliary/nga-rest/global/populated_places/records.source.json'),
                     '--nga-places-index='+file('nga_places_index'), '--hydrographic-path='+file('hydrographic_labels'),
                     '--admin-path='+str(ROOT/'test-data/prepared/adapters/admin'), '--dam-context='+str(dam)]
        arguments += profile_arguments(options)
        arguments += execution_arguments(execution)
        if original_military: arguments += military_core.source_arguments(selected_disdi)
        generate_resource = stage('generate', arguments, args.memory_mib)
        build_path = Path(str(output)+'.build.json'); build = read(build_path); metrics = performance/'metrics.json'
        core.verify_build(build, signature, inventory, sha(profile), sha(ROOT/'config/layer-contract.json'), sha(ROOT/'config/source-credits.json'))
        native_artifacts = verify_execution(build, execution, signature)
        if read(metrics).get('exitCode') != 0: raise ValueError('Core generation metrics failed')
        report = work/'archive.validation.json'
        validate_resource = stage('validate', [java, '-Xmx2g', '--enable-native-access=ALL-UNNAMED', '--sun-misc-unsafe-memory-access=allow', '-cp', str(profile)+os.pathsep+str(sdk), 'org.releasablebasemaptiles.rbt.ValidateArchive', output, report, '--threads', args.qa_threads], 4096)
        qa = read(report)
        if qa.get('status') != 'pass' or qa.get('errors') != 0 or qa.get('archiveBytes') != output.stat().st_size or not set(qa.get('layers', {})) <= set(layers): raise ValueError('Complete core archive QA failed')
        verify_parallel_qa(qa, execution)
        check_pins()
        artifacts = [controller, hardware_path, build_path, metrics, report, profile, manifest, generate_resource, validate_resource, work/'request.json']
        if original_military:
            artifacts += native_artifacts + [Path(row['snapshot']) for row in military['runtime']['files'].values()]
        write(receipt, {'status': 'validated-core-family-development', 'parityAccepted': False, 'signature': signature, 'signatureSha256': digest,
                        'execution': execution, 'output': str(output), 'outputBytes': output.stat().st_size, 'outputSha256': sha(output), 'auxiliaryInventory': inventory,
                        'sourceContext': state['spatialContext'], 'artifacts': [{'path': str(p), 'sha256': sha(p)} for p in artifacts], 'capacity': capacity, 'completedUtc': now()})
        print('READY country core '+str(output), flush=True)


if __name__ == '__main__': main()
