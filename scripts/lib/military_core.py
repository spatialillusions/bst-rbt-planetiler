"""Opt-in original military core recipe, frozen runtime and publication checks."""
from concurrent.futures import ThreadPoolExecutor
import hashlib
import json
from pathlib import Path
import re
import shutil
import zipfile
from .country_osm import read, sha

MODES = ('legacy', 'original')
OPTIONS = {'militaryGrid': 'tippecanoe', 'militaryLabels': 'tippecanoe',
           'militaryCleaner': 'wagyu', 'tinyPolygonReduction': 'military'}
RENDERERS = {'5806563c07d3ef2c219f7f198acb5ef3e1310ee25cc57cdf71b2d5f41ec605e1',
             '4cb096f3cb42444d2a034273d377ff550cb5057d617f1cc01c81915c097b15bf'}
RUNTIME_FILES = ('scripts/geometry-kernel-wagyu-worker.py', 'scripts/geometry-kernel-worker.py',
                 'scripts/landcover-union-worker.py', 'scripts/lib/native_memory.py', 'scripts/lib/wagyu_kernel.py',
                 'config/wagyu-kernel.json', 'config/geo-environment-win-64.lock',
                 '.tools/wagyu-kernel-v1/wagyu.dll', '.tools/geo/python.exe', '.tools/geo/python312.dll',
                 '.tools/geo/Library/bin/geos.dll', '.tools/geo/Library/bin/geos_c.dll')
PROCESS_LIMIT = 2*1024**3
MAX_CALLS = 1_000_000


def validate(mode):
    if mode not in MODES: raise ValueError('Unknown managed military mode')
    return mode


def require_profile(profile):
    """Reject old/raw-only profiles before hashing a large OSM source."""
    with zipfile.ZipFile(profile) as jar:
        required = {'org/releasablebasemaptiles/rbt/RbtMain.class': [b'militaryGrid', b'military_grid'],
                    'org/releasablebasemaptiles/rbt/RbtSources.class': [b'gdal-raw-linearized-disdi-v2'],
                    'org/releasablebasemaptiles/rbt/geometry/NativeMilitaryLabels.class': [b'__rbt_military_source_order'],
                    'org/releasablebasemaptiles/rbt/geometry/TippecanoePointGrid.class': [b'(Ljava/lang/String;)Z'],
                    'org/releasablebasemaptiles/rbt/geometry/TippecanoePolygonGrid.class': [b'(Ljava/lang/String;)Z']}
        for name, markers in required.items():
            if name not in jar.namelist() or any(marker not in jar.read(name) for marker in markers):
                raise ValueError('Profile lacks qualified scoped military/raw-source capability')
        name = 'com/onthegomap/planetiler/render/FeatureRenderer.class'
        if name not in jar.namelist() or hashlib.sha256(jar.read(name)).hexdigest() not in RENDERERS:
            raise ValueError('Profile has an unqualified scoped military renderer')


def identity(path, maximum=2*1024**3):
    path = Path(path).resolve(); before = path.stat()
    if not path.is_file() or not 0 < before.st_size <= maximum: raise ValueError('Military file exceeds its finite size budget')
    result = {'path': str(path), 'bytes': before.st_size, 'sha256': sha(path)}
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns): raise ValueError('Military file changed during hashing')
    return result


def source_inventory(root, data, manifest):
    root = Path(root); data = Path(data).resolve(); manifest = Path(manifest).resolve()
    declaration = identity(manifest, 16*1024**2); state = read(manifest)
    config = root/'config/disdi-source-preparation.json'; lock = read(config); config_sha = sha(config)
    parent = identity(root/lock['sourceManifest'], 16*1024**2); prepared = read(parent['path'])
    signature = state.get('signature', {})
    canonical = hashlib.sha256(json.dumps(signature, sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode()).hexdigest()
    expected = {row['layer']: (row['features'], row['fingerprintSha256']) for row in lock['layers']}
    layers = state.get('layers', [])
    actual = {row.get('layer'): (row.get('features'), row.get('fingerprintSha256')) for row in layers}
    if (state.get('status') != 'complete' or state.get('kind') != 'gdal-raw-linearized-disdi-v2' or
        Path(state.get('path', '')).resolve() != data or state.get('sourceSha256') != lock['rawArchiveSha256'] or
        state.get('configurationSha256') != config_sha or state.get('gdalVersion') != lock['gdalVersion'] or
        state.get('arcStepDegrees') != lock['arcStepDegrees'] or state.get('rawMembers') != lock['expectedMembers'] or
        len(layers) != len(expected) or actual != expected or state.get('sourceManifestSha256') != parent['sha256'] or
        prepared.get('status') != 'complete' or prepared.get('rawSha256') != lock['rawArchiveSha256']):
        raise ValueError('Managed military raw source/configuration/fingerprint receipt differs')
    if (canonical != state.get('signatureSha256') or signature.get('kind') != state['kind'] or
        signature.get('sourceSha256') != state['sourceSha256'] or signature.get('configurationSha256') != config_sha or
        Path(signature.get('output', '')).resolve() != data.parent or signature.get('arcStepDegrees') != lock['arcStepDegrees']):
        raise ValueError('Managed military preparation signature differs')
    package = identity(data)
    if any(package[key] != state.get(key) for key in ['bytes', 'sha256']): raise ValueError('Managed military package identity differs')
    return {'id': 'disdi', 'manifest': declaration, 'files': [package], 'rawPreparation': parent}


def freeze_runtime(root, work):
    root = Path(root).resolve(); work = Path(work).resolve()
    # Create the small directory skeleton before parallel file copies. Windows
    # can resolve a partially created path through transient 8.3 spellings.
    for name in RUNTIME_FILES:
        parent = work
        for part in ('military-runtime', *Path(name).parent.parts):
            parent = parent/part; parent.mkdir(exist_ok=True)
            parent = parent.resolve(strict=True)
            if not parent.is_relative_to(work): raise ValueError('Military snapshot directory escapes work')
    def freeze(name):
        actual = identity(root/name, 256*1024**2); snapshot = work/'military-runtime'/name
        if not snapshot.resolve().is_relative_to(work): raise ValueError('Military snapshot escapes work')
        snapshot.parent.mkdir(parents=True, exist_ok=True)
        if not snapshot.exists(): shutil.copyfile(actual['path'], snapshot)
        if snapshot.stat().st_size != actual['bytes'] or sha(snapshot) != actual['sha256']:
            raise ValueError('Frozen military runtime differs; preserve evidence and use fresh work')
        return name, dict(actual, snapshot=str(snapshot))
    with ThreadPoolExecutor(max_workers=4) as pool: records = dict(pool.map(freeze, RUNTIME_FILES))
    lock = read(root/'config/wagyu-kernel.json')
    if (lock.get('library') != '.tools/wagyu-kernel-v1/wagyu.dll' or
        lock.get('binarySha256') != records[lock['library']]['sha256'] or
        lock.get('maximumVertices') != 2_000_000 or lock.get('maximumBytes') != 64*1024**2):
        raise ValueError('Military kernel lock/library/budgets differ')
    return {'kind': 'military-shared-wagyu-runtime-v1', 'files': records}


def runtime_paths(runtime):
    return [Path(row[key]) for row in runtime['files'].values() for key in ['path', 'snapshot']]


def source_arguments(inventory):
    return ['--disdi-path='+inventory['files'][0]['path'], '--disdi-manifest='+inventory['manifest']['path']]


def native_root(signature):
    expected = (Path(__file__).resolve().parents[2]/'test-output/performance').resolve()
    if Path(signature['military']['performanceDirectory']).resolve() != expected:
        raise ValueError('Military performance directory escapes generated root')
    digest = hashlib.sha256(json.dumps(signature, sort_keys=True).encode()).hexdigest()
    return Path(signature['military']['performanceDirectory'])/('core_'+digest[:12])/'native-repairs/shared-native-pool'


def frozen_runtime(signature):
    military = signature.get('military', {}); runtime = military.get('runtime', {}); files = runtime.get('files', {})
    if military.get('mode') != 'original' or runtime.get('kind') != 'military-shared-wagyu-runtime-v1' or set(files) != set(RUNTIME_FILES):
        raise ValueError('Missing complete signed military runtime')
    work = Path(signature['workDirectory']).resolve(); pins = signature.get('pins', {})
    def check(item):
        name, row = item; snapshot = Path(row['snapshot']).resolve()
        if not snapshot.is_relative_to(work) or snapshot != (work/'military-runtime'/name).resolve() or pins.get(row['path']) != row['sha256'] or pins.get(str(snapshot)) != row['sha256']:
            raise ValueError('Military runtime is outside its signed snapshot/pins')
        if snapshot.stat().st_size != row['bytes'] or sha(snapshot) != row['sha256']:
            raise ValueError('Military runtime snapshot changed')
    with ThreadPoolExecutor(max_workers=4) as pool: list(pool.map(check, files.items()))
    return files


def _json(path):
    if not 0 < Path(path).stat().st_size <= 1024**2: raise ValueError('Native metadata exceeds bounded size')
    return read(path)


def verify_native(build, signature, expected_root=None):
    """Validate all real call/session files; return durable files for publication."""
    files = frozen_runtime(signature); execution = signature['execution']; workers = execution['geometryNativeWorkers']
    flags = dict(joinThreads='join-threads', finishRenderThreads='finish-render-threads', waterUnionThreads='water-union-threads',
                 geometryNativeWorkers='geometry-native-workers', jobMemoryMiB='geometry-job-memory-mib')
    if any(build.get(k) != execution[k] for k in ['joinThreads','finishRenderThreads','geometryNativeWorkers']) or not {
        '--'+flag+'='+str(execution[k]) for k,flag in flags.items()} <= set(build.get('commandArguments', [])):
        raise ValueError('Military execution arguments/actual worker settings differ')
    profile = build['profileArtifactSha256']; root = (native_root(signature) if expected_root is None else Path(expected_root)).resolve()
    if any(build.get(k) != v for k, v in OPTIONS.items()) or build.get('polygonGrid') != 'planetiler' or build.get('pointGrid') != 'planetiler':
        raise ValueError('Military-only profile options were ignored/differ')
    arguments = build.get('commandArguments', [])
    for required in source_arguments(signature['military']['source']):
        flag, expected = required.split('=', 1)
        actual = [a.split('=', 1)[1] for a in arguments if a.startswith(flag+'=')]
        if len(actual) != 1 or Path(actual[0]).resolve() != Path(expected).resolve():
            raise ValueError('Military source override was ignored/differs')
    expected_repair = root.parent
    repairs = [a.split('=', 1)[1] for a in arguments if a.startswith('--geometry-repair-directory=')]
    if len(repairs) != 1 or Path(repairs[0]).resolve() != expected_repair: raise ValueError('Military native evidence directory differs')
    lock = _json(files['config/wagyu-kernel.json']['snapshot'])
    if build.get('wagyuKernelLock') != lock or build.get('wagyuKernelLockSha256') != files['config/wagyu-kernel.json']['sha256']:
        raise ValueError('Actual military kernel configuration differs')
    pool = build.get('nativeGeometryPool', {}); counters = build.get('tinyPolygonDiagnostics', {})
    for name in ['inputTileFeatures', 'outputTileFeatures', 'droppedTileFeatures', 'emptyCommandTileFeatures']:
        if type(counters.get(name)) is not int or counters[name] < 0: raise ValueError('Missing military eligibility counters')
    if pool == {'completedCalls': 0, 'workers': 0}:
        if counters['outputTileFeatures'] != 0 or counters['inputTileFeatures'] != counters['droppedTileFeatures']:
            raise ValueError('Eligible military output lacks native cleanup')
        return []
    if (pool.get('failed') is not False or pool.get('workers') != workers or
        pool.get('processMemoryLimitBytesEach') != PROCESS_LIMIT or pool.get('maximumNativeProcessCommitBytes') != workers*PROCESS_LIMIT or
        type(pool.get('completedCalls')) is not int or not 0 < pool['completedCalls'] <= MAX_CALLS or
        pool['completedCalls'] < counters['outputTileFeatures'] or type(pool.get('peakConcurrentCalls')) is not int or
        not 1 <= pool['peakConcurrentCalls'] <= workers):
        raise ValueError('Military shared native pool counts/process/memory limits failed')
    sessions = pool.get('closedSessions', [])
    directories = [Path(s['directory']).resolve() for s in sessions]
    if not 1 <= len(sessions) <= workers or len(set(directories)) != len(directories) or len({s['pid'] for s in sessions}) != len(sessions):
        raise ValueError('Military shared sessions are missing/duplicated')
    expected_hashes = {'originalHelperSha256': 'scripts/landcover-union-worker.py', 'mixedHelperSha256': 'scripts/geometry-kernel-worker.py',
                       'geosLibrarySha256': '.tools/geo/Library/bin/geos_c.dll', 'geosCoreLibrarySha256': '.tools/geo/Library/bin/geos.dll',
                       'environmentLockSha256': 'config/geo-environment-win-64.lock', 'wagyuConfigSha256': 'config/wagyu-kernel.json',
                       'wagyuLibrarySha256': '.tools/wagyu-kernel-v1/wagyu.dll'}
    wagyu_names = ['config/wagyu-kernel.json', '.tools/wagyu-kernel-v1/wagyu.dll', 'scripts/lib/wagyu_kernel.py', 'scripts/geometry-kernel-worker.py']
    def verify_session(summary):
        directory = Path(summary['directory']).resolve()
        if directory.parent != root or summary.get('processAlive') is not False: raise ValueError('Native session escapes run or is still alive')
        session_path = directory/'session.json'; worker_path = directory/'worker.json'; calls_path = directory/'calls.jsonl'
        session = _json(session_path); worker = _json(worker_path)
        for obj in [session, summary]:
            if (obj.get('pid') != summary['pid'] or obj.get('completedCalls') != summary['completedCalls'] or
                obj.get('helperSha256') != files['scripts/geometry-kernel-wagyu-worker.py']['sha256'] or
                obj.get('memoryHelperSha256') != files['scripts/lib/native_memory.py']['sha256'] or
                Path(obj.get('directory', '')).resolve() != directory): raise ValueError('Native session/helper identity differs')
        runtime_pins = {Path(k).as_posix(): v for k,v in session.get('wagyuRuntimePins', {}).items()}
        if (session.get('status') != 'complete' or 'error' in session or session.get('profileArtifactSha256') != profile or
            runtime_pins != {name: files[name]['sha256'] for name in wagyu_names}): raise ValueError('Native profile/kernel session evidence differs')
        if (worker != summary.get('worker') or worker.get('status') != 'complete' or 'error' in worker or worker.get('pid') != summary['pid'] or
            worker.get('formatVersion') != 2 or worker.get('operation') != 'mixed' or worker.get('operations') != ['union','make-valid','wagyu-clean'] or
            worker.get('maximumVertices') != 2_000_000 or worker.get('maximumBytesPerRequest') != 64*1024**2 or
            worker.get('processMemoryLimitBytes') != PROCESS_LIMIT or type(worker.get('peakCommittedMemoryBytes')) is not int or
            not 0 < worker['peakCommittedMemoryBytes'] <= PROCESS_LIMIT or
            any(worker.get(key) != files[name]['sha256'] for key,name in expected_hashes.items())):
            raise ValueError('Native worker status/kernel/runtime/limits differ')
        if not 0 < calls_path.stat().st_size <= 256*1024**2: raise ValueError('Native call log exceeds finite bound')
        digest = hashlib.sha256(); count = 0; last = None
        with calls_path.open('rb') as stream:
            while line := stream.readline(16*1024+1):
                if len(line) > 16*1024: raise ValueError('Native call row exceeds bound')
                digest.update(line); row = json.loads(line); count += 1
                if (count > MAX_CALLS or row.get('call') != count or row.get('operation') != 'wagyu-clean' or
                    not re.fullmatch(r'military-(per-feature|coalesced)-z(9|1[0-3])', row.get('context', '')) or
                    row.get('inputGeometries') != 1 or row.get('nonGridCoordinateValues') != 0 or row.get('maximumGridDistanceMetres') != 0):
                    raise ValueError('Native call sequence/operation/context/grid proof differs')
                for field, maximum in [('inputVertices',2_000_000), ('outputVertices',2_000_000), ('inputBytes',64*1024**2), ('outputBytes',64*1024**2)]:
                    if type(row.get(field)) is not int or not 0 <= row[field] <= maximum: raise ValueError('Native call exceeds vertex/byte limits')
                if any(not re.fullmatch('[0-9a-f]{64}', row.get(field, '')) for field in ['inputSha256','outputSha256']): raise ValueError('Native call lacks input/output hashes')
                last = {k:v for k,v in row.items() if k not in ['context','nonGridCoordinateValues','maximumGridDistanceMetres']}
        if digest.hexdigest() != summary.get('callsSha256') or count != summary['completedCalls'] or count != worker.get('calls') or worker.get('lastCall') != last:
            raise ValueError('Native call receipt hash/count/final response differs')
        return count, [session_path, worker_path, calls_path]
    with ThreadPoolExecutor(max_workers=workers) as executor: verified = list(executor.map(verify_session, sessions))
    if sum(count for count,_ in verified) != pool['completedCalls']: raise ValueError('Native pool/session totals differ')
    return [p for _, paths in verified for p in paths]
