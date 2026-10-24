"""Compare bounded parallel water connectivity with a terminal core's retained roots.

Run under the Windows aggregate job wrapper with a fresh test-output directory.
The original source database is opened read-only. This checks every compact ID,
including isolated polygons and connected groups spanning processing batches.
"""
from lib.storage_paths import repository_relative
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import time
from lib.java_toolchain import java_executable

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--core-build', type=Path, required=True)
    parser.add_argument('--output-directory', type=Path, required=True)
    parser.add_argument('--workers', type=int, nargs='+', default=[1, 4, 8])
    args = parser.parse_args(); output = args.output_directory.resolve()
    if output.exists() or not output.is_relative_to((ROOT/'test-output').resolve()) or any(not 1 <= x <= 64 for x in args.workers):
        raise ValueError('Use fresh test-output directory and 1..64 workers')
    core = args.core_build.resolve(); state = json.loads(core.read_text(encoding='utf-8-sig'))
    if state.get('processingFailures') != 0:
        raise ValueError('Expected a terminal successful core build')
    expected = state['deferredGeometry']['water']; database = Path(expected['database'])
    identity = (database.stat().st_size, database.stat().st_mtime_ns)
    sdk = ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
    java = java_executable(ROOT)
    sources = [ROOT/'src/main/java/org/releasablebasemaptiles/rbt/geometry/ParallelWaterConnectivity.java',
               ROOT/'src/main/java/org/releasablebasemaptiles/rbt/geometry/IntComponents.java',
               ROOT/'src/test/java/org/releasablebasemaptiles/rbt/WaterConnectivityReplay.java']
    pins = {str(p): sha(p) for p in [Path(__file__).resolve(), ROOT/'scripts/lib/storage_paths.py', ROOT/'scripts/lib/java_toolchain.py', core, sdk, java, java.with_name('javac.exe'), *sources]}
    output.mkdir(parents=True); classes = output/'classes'; classes.mkdir()
    command = [str(java.with_name('javac.exe')), '--source-path', str(output/'empty-source-path'), '-implicit:none',
               '-cp', str(sdk), '-d', str(classes), *map(str, sources)]
    commands = [command]
    with (output/'compile.log').open('w', encoding='utf-8') as log:
        subprocess.run(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, check=True)
    runs = []; started = time.monotonic()
    for workers in dict.fromkeys(args.workers):
        report = output/f'workers-{workers}.json'
        command = [str(java), '-Xmx2g', '--enable-native-access=ALL-UNNAMED', '-cp', str(classes)+';'+str(sdk),
                   'org.releasablebasemaptiles.rbt.WaterConnectivityReplay', str(database), str(report), str(workers)]
        commands.append(command)
        (output/'commands.json').write_text(json.dumps(commands, indent=2)+'\n', encoding='utf-8')
        with (output/f'workers-{workers}.log').open('w', encoding='utf-8') as log:
            subprocess.run(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, check=True)
        run = json.loads(report.read_text(encoding='utf-8'))
        if run['records'] != expected['componentRecords'] or run['connectivity']['adjacencyPairs'] != expected['adjacencyPairs'] or run['mismatchesWithOriginalRoots'] != 0:
            raise AssertionError('Connectivity differs from the retained core')
        runs.append(run); print(f"workers={workers}: {run['elapsedSeconds']:.3f}s; zero root mismatches", flush=True)
    if any(r['orderedRootsSha256'] != runs[0]['orderedRootsSha256'] for r in runs) or identity != (database.stat().st_size, database.stat().st_mtime_ns) or any(sha(Path(p)) != digest for p, digest in pins.items()):
        raise RuntimeError('Graph, source identity or verification pins changed')
    result = {'status': 'exact-original-roots-match', 'sourcePins': pins, 'database': str(database),
              'databaseBytes': identity[0], 'databaseMtimeNs': identity[1], 'expected': expected,
              'elapsedSeconds': time.monotonic()-started, 'runs': runs,
              'artifacts': {str(repository_relative(p)): {'sha256': sha(p), 'bytes': p.stat().st_size} for p in output.rglob('*') if p.is_file()}}
    (output/'verification.json').write_text(json.dumps(result, indent=2)+'\n', encoding='utf-8')


if __name__ == '__main__':
    main()
