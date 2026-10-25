"""One immutable, supervised stock OpenMapTiles Europe performance experiment.

Not an RBT build or publication. No source deletion, force, layer exclusions,
building-merge disablement, or reduced maximum zoom. Generation ends with an
explicit independent-QA-pending state; full archive QA is a separate step.
"""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request
import uuid
import zipfile

ROOT = Path.cwd().resolve()
WORK = Path(__file__).resolve().parent
PYTHON = ROOT / '.tools/geo/python.exe'
JAVA = Path(os.environ['LOCALAPPDATA']) / 'Programs/Eclipse Adoptium/jdk-25.0.4.1+1/bin/java.exe'
SDK = ROOT / '.tools/planetiler/planetiler-d88cf89.jar'
OSM = (ROOT / 'test-data/extracts/europe-processing-v1.osm.pbf').resolve()
SOURCES = Path('D:/geodata/Planetiler/openmaptiles-sources-20261025-v1')
TELEMETRY = ROOT / 'test-output/europe-large-core-v1/telemetry.ps1'
OUTPUT = WORK / 'openmaptiles-europe.mbtiles'
TMP = WORK / 'tmp'
GIB = 1024**3
EXPECTED_OSM = 'bdfbb169f702d498d17fe600973b78969119b1bdb25574f7d216c5eb7e40e0a6'
EXPECTED_SDK = '356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e'
URLS = {
    'lake_centerline.shp.zip': 'https://github.com/acalcutt/osm-lakelines/releases/download/latest/lake_centerline.shp.zip',
    'water-polygons-split-3857.zip': 'https://osmdata.openstreetmap.de/download/water-polygons-split-3857.zip',
    'natural_earth_vector.sqlite.zip': 'https://naciscdn.org/naturalearth/packages/natural_earth_vector.sqlite.zip',
}


def now():
    return datetime.now(timezone.utc).isoformat()


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


state = {'status': 'preflight', 'startedUtc': now(), 'driverPid': os.getpid(),
         'purpose': 'stock OpenMapTiles engine/resource benchmark, not RBT parity',
         'samplingErrors': [], 'stateWriteRetries': 0, 'stages': [], 'samples': 0}


def save():
    # A locked observer snapshot must not interrupt the supervised build.
    temporary = WORK / ('state.json.tmp-' + uuid.uuid4().hex)
    temporary.write_text(json.dumps(state, indent=2) + '\n', encoding='utf-8')
    for attempt in range(20):
        try:
            os.replace(temporary, WORK / 'state.json')
            return
        except PermissionError:
            state['stateWriteRetries'] += 1
            time.sleep(.05 * (attempt + 1))
    state['samplingErrors'].append({'utc': now(), 'error': 'snapshot locked; retained ' + str(temporary)})


def write_once(name, value):
    with (WORK / name).open('x', encoding='utf-8') as stream:
        json.dump(value, stream, indent=2)
        stream.write('\n')


def identity(path):
    p = Path(path)
    st = p.stat()
    return {'path': str(p.resolve()), 'bytes': st.st_size, 'mtimeNs': st.st_mtime_ns, 'sha256': sha(p)}


def head(item):
    name, url = item
    with urllib.request.urlopen(urllib.request.Request(url, method='HEAD'), timeout=30) as response:
        return name, {'url': url, 'observedUtc': now(), 'headers': dict(response.headers)}


def disk_guard(stage):
    free = shutil.disk_usage(WORK).free
    scratch = sum(p.stat().st_size for p in TMP.rglob('*') if p.is_file()) if TMP.exists() else 0
    output = OUTPUT.stat().st_size if OUTPUT.exists() else 0
    if free < 144 * GIB or scratch > 512 * GIB or output > 128 * GIB:
        raise RuntimeError('Stock benchmark disk guard reached: ' + json.dumps({'stage': stage, 'free': free, 'scratch': scratch, 'output': output}))
    return {'freeDiskBytes': free, 'scratchApparentBytes': scratch, 'outputBytes': output}


def run_stage(stage, java_command, memory_mib, seconds):
    command = [str(PYTHON), str(ROOT / 'scripts/run-windows-large-job.py'), '--memory-mib', str(memory_mib),
               '--seconds', str(seconds), '--receipt', str(WORK / (stage + '.memory.json')), '--', *java_command]
    write_once(stage + '.command.json', {'utc': now(), 'command': command})
    record = {'stage': stage, 'startedUtc': now(), 'command': command}
    state['stages'].append(record)
    state['status'] = stage
    save()
    tick = time.monotonic()
    last_time, last_cpu = None, None
    child = None
    try:
        with (WORK / (stage + '.stdout.log')).open('xb') as stdout, (WORK / (stage + '.stderr.log')).open('xb') as stderr, (WORK / (stage + '.telemetry.jsonl')).open('x', encoding='utf-8') as log:
            child = subprocess.Popen(command, cwd=ROOT, stdin=subprocess.DEVNULL, stdout=stdout, stderr=stderr, creationflags=subprocess.CREATE_NO_WINDOW)
            record['resourceWrapperPid'] = child.pid
            save()
            while child.poll() is None:
                disk = disk_guard(stage)
                try:
                    result = subprocess.run(['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', str(TELEMETRY), '-RootProcessId', str(child.pid)], capture_output=True, creationflags=subprocess.CREATE_NO_WINDOW, timeout=30)
                    if result.returncode:
                        if child.poll() is not None:
                            break
                        raise RuntimeError(result.stderr.decode(errors='replace')[-1500:])
                    sample = json.loads(result.stdout)
                    moment = time.monotonic()
                    cpu = sum(p['cpuSeconds'] for p in sample['processes'])
                    sample.update(utc=now(), stage=stage, elapsedSeconds=moment-tick, **disk)
                    sample['aggregatePrivateBytes'] = sum(p['privateBytes'] for p in sample['processes'])
                    sample['aggregateWorkingSetBytes'] = sum(p['workingSetBytes'] for p in sample['processes'])
                    if last_time is not None:
                        sample['intervalEffectiveCores'] = max(0, (cpu-last_cpu)/(moment-last_time))
                    last_time, last_cpu = moment, cpu
                    log.write(json.dumps(sample) + '\n')
                    log.flush()
                    state['lastSample'] = sample
                    state['samples'] += 1
                except (OSError, ValueError, subprocess.TimeoutExpired, RuntimeError) as error:
                    state['samplingErrors'].append({'utc': now(), 'stage': stage, 'error': repr(error)})
                save()
                if child.poll() is None:
                    time.sleep(8)
            child.wait()
            record.update(completedUtc=now(), elapsedSeconds=time.monotonic()-tick, exitCode=child.returncode)
            save()
            if child.returncode:
                raise RuntimeError(stage + ' failed; preserve logs/resource receipt')
    except BaseException:
        if child is not None and child.poll() is None:
            # child is our uncollected Popen handle; descendants remain in its
            # kernel job. This PID cannot be reused before the owned child exits.
            subprocess.run(['taskkill', '/PID', str(child.pid), '/T', '/F'], capture_output=True, creationflags=subprocess.CREATE_NO_WINDOW, timeout=30)
            child.wait(timeout=30)
        raise


def verify_source(item):
    name, metadata = item
    path = SOURCES / name
    result = identity(path)
    expected_length = int(next(v for k, v in metadata['headers'].items() if k.lower() == 'content-length'))
    if result['bytes'] != expected_length:
        raise RuntimeError('Downloaded source length differs from initial upstream HEAD: ' + name)
    with zipfile.ZipFile(path) as archive:
        bad = archive.testzip()
        if bad:
            raise RuntimeError('Invalid ZIP member: ' + bad)
        result['zipMembers'] = len(archive.namelist())
    result['upstream'] = metadata
    return result


try:
    if (WORK / 'request.json').exists() or SOURCES.exists() or OUTPUT.exists() or TMP.exists():
        raise ValueError('Fresh experiment and auxiliary directories required')
    if shutil.disk_usage(WORK).free < (512+128+144) * GIB:
        raise ValueError('Insufficient free disk for bounded experiment plus reserve')
    save()
    with ThreadPoolExecutor(4) as pool:
        pins = list(pool.map(identity, [OSM, SDK, JAVA, Path(__file__), TELEMETRY]))
    if pins[0]['sha256'] != EXPECTED_OSM or pins[1]['sha256'] != EXPECTED_SDK:
        raise ValueError('Existing input or unmodified SDK differs')
    with ThreadPoolExecutor(3) as pool:
        headers = dict(pool.map(head, URLS.items()))
    SOURCES.mkdir(parents=True, exist_ok=False)
    common = ['--osm-path=' + str(OSM), '--bounds=-34,28.5,50,83', '--download-dir=' + str(SOURCES),
              '--output=' + str(OUTPUT), '--tmpdir=' + str(TMP), '--nodemap-type=array', '--storage=mmap',
              '--threads=' + str(os.cpu_count()), '--use-wikidata=false', '--fetch-wikidata=false',
              '--download-osm-tile-weights=false', '--color=false', '--loginterval=10s',
              '--lake-centerlines-url=' + URLS['lake_centerline.shp.zip'],
              '--water-polygons-url=' + URLS['water-polygons-split-3857.zip'],
              '--natural-earth-url=' + URLS['natural_earth_vector.sqlite.zip']]
    generation = [str(JAVA), '-Xmx20g', '--enable-native-access=ALL-UNNAMED', '-jar', str(SDK), *common]
    request = {'formatVersion': 1, 'createdUtc': now(), 'pins': pins, 'auxiliaryHead': headers,
               'stockCommit': 'd88cf89f88b7feed75f2e5c9c87d6e7793c4e614', 'stockVersion': '0.10.3-SNAPSHOT',
               'latestStableObserved': 'v0.10.2', 'generationCommand': generation,
               'logicalProcessors': os.cpu_count(), 'heapGiB': 20, 'aggregateMiB': 32768,
               'scratchLimitGiB': 512, 'outputLimitGiB': 128, 'minimumFreeGiB': 144,
               'schema': 'stock OpenMapTiles, full default layers / zooms 0-14 / building merge enabled',
               'deviationsFromNetworkPlanetExample': ['Existing same-source Europe PBF instead of downloading another planet', 'Explicit same processing bounds', 'No Wikidata network enrichment; existing OSM names retained', 'Upstream lake/Natural Earth endpoints replace MapTiler mirrors returning HTTP 403'],
               'limitations': ['Different schema/auxiliary versions from RBT; no direct end-to-end speedup or RBT parity claim', 'OS cache is uncontrolled; telemetry includes host-wide disk counters', 'Sampling can miss short-lived peaks; kernel commit cap is not a resident/cache cap', 'Generation success still requires separate full parallel stock archive QA']}
    write_once('request.json', request)
    download = [str(JAVA), '-Xmx1g', '--enable-native-access=ALL-UNNAMED', '-jar', str(SDK), *common,
                '--only-download', '--download-threads=4', '--download-chunk-size-mb=100']
    run_stage('download', download, 4096, 7200)
    with ThreadPoolExecutor(3) as pool:
        sources = list(pool.map(verify_source, headers.items()))
    write_once('sources.json', sources)
    # Every build command now runs offline against complete, verified archives.
    run_stage('generate', generation, 32768, 43200)
    with ThreadPoolExecutor(4) as pool:
        final_pins = list(pool.map(identity, [Path(p['path']) for p in pins + sources]))
    for before, after in zip(pins + sources, final_pins):
        if any(before[k] != after[k] for k in ['path', 'bytes', 'mtimeNs', 'sha256']):
            raise RuntimeError('Pinned input/runtime/driver changed during stock build')
    write_once('generation-result.json', {'status': 'stock-generation-complete-independent-qa-pending',
               'completedUtc': now(), 'output': identity(OUTPUT), 'sourcePinsPreserved': True,
               'fullArchiveQaAccepted': False, 'rbtParityAccepted': False})
    state.update(status='stock-generation-complete-independent-qa-pending', completedUtc=now())
    save()
except BaseException as error:
    state.update(status='failed', completedUtc=now(), error=repr(error))
    save()
    raise
