"""Replay retained, terminal core water components against the exact serial SDK union.

Run inside run-windows-large-job.py (4 GiB / heap 2g is suitable for Sweden).
The source database is opened read-only; the fresh output must be under test-output.
This verifies union geometry bytes, not a complete MVT build or whole-planet capacity.
"""
from lib.storage_paths import repository_relative
import argparse
import gzip
import hashlib
import json
import os
from pathlib import Path
import sqlite3
import struct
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
    parser.add_argument('--workers', type=int, nargs='+', default=[4, 8])
    parser.add_argument('--largest', type=int, default=0, help='0: every component in production order; positive: largest N by source WKB bytes')
    args = parser.parse_args()
    output = args.output_directory.resolve()
    if output.exists() or not output.is_relative_to((ROOT/'test-output').resolve()) or args.largest < 0 or any(not 1 <= x <= 64 for x in args.workers):
        raise ValueError('Use fresh test-output directory, nonnegative component limit and 1..64 workers')
    core = args.core_build.resolve()
    state = json.loads(core.read_text(encoding='utf-8-sig'))
    if state.get('processingFailures') != 0:
        raise ValueError('Expected a successful terminal core build with zero processing failures')
    profile = Path(state['profileArtifactPath']).resolve()
    if not profile.is_file() or sha(profile) != state['profileArtifactSha256']:
        raise ValueError('Replay requires the exact recorded production profile')
    graph_keys = state.get('jtsGraphKeys', 'legacy')
    if graph_keys not in ['legacy', 'uniform']: raise ValueError('Unknown production graph-key mode')
    database = Path(state['deferredGeometry']['water']['database']).resolve()
    identity = (database.stat().st_size, database.stat().st_mtime_ns)
    replay_source = ROOT/'src/test/java/org/releasablebasemaptiles/rbt/WaterUnionReplay.java'
    sdk = ROOT/'.tools/planetiler/planetiler-d88cf89.jar'
    sources = [Path(__file__).resolve(), ROOT/'scripts/lib/storage_paths.py', core, replay_source, sdk, profile]
    pins = {str(p): sha(p) for p in sources}
    output.mkdir(parents=True)
    classes = output/'classes'; classes.mkdir()
    capture = output/'components.wkb.gz'
    started = time.monotonic()
    with sqlite3.connect(database.as_uri()+'?mode=ro', uri=True) as connection:
        connection.execute('PRAGMA query_only=ON'); connection.execute('PRAGMA cache_size=-16384')
        if args.largest:
            roots = [r[0] for r in connection.execute('SELECT cluster FROM water_clusters JOIN features USING(fid) GROUP BY cluster ORDER BY sum(length(geom)) DESC,cluster LIMIT ?', (args.largest,))]
        else:
            roots = [r[0] for r in connection.execute('SELECT DISTINCT cluster FROM water_clusters ORDER BY cluster')]
        with capture.open('wb') as raw, gzip.GzipFile(fileobj=raw, mode='wb', mtime=0) as stream:
            stream.write(struct.pack('>ii', 0x57415431, len(roots)))
            for root in roots:
                count = connection.execute('SELECT count(*) FROM water_clusters WHERE cluster=?', (root,)).fetchone()[0]
                stream.write(struct.pack('>qi', root, count))
                for row in connection.execute('SELECT geom FROM water_clusters JOIN features USING(fid) WHERE cluster=? ORDER BY fid', (root,)):
                    stream.write(struct.pack('>i', len(row[0]))); stream.write(row[0])
    java = java_executable(ROOT)
    compile_command = [str(java.with_name('javac.exe')), '--source-path', str(output/'empty-source-path'),
                       '-implicit:none', '-cp', os.pathsep.join(map(str,[profile,sdk])), '-d', str(classes), str(replay_source)]
    with (output/'compile.log').open('w', encoding='utf-8') as log:
        subprocess.run(compile_command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, check=True)
    runs = []
    for workers in [0, *dict.fromkeys(args.workers)]:
        report = output/f'workers-{workers}.json'
        command = [str(java), '-Xmx2g', '-cp', os.pathsep.join(map(str,[classes,profile,sdk])),
                   'org.releasablebasemaptiles.rbt.WaterUnionReplay', str(capture), str(report), str(workers), graph_keys]
        (output/f'workers-{workers}.command.json').write_text(json.dumps(command, indent=2)+'\n', encoding='utf-8')
        with (output/f'workers-{workers}.log').open('w', encoding='utf-8') as log:
            subprocess.run(command, cwd=ROOT, stdout=log, stderr=subprocess.STDOUT, check=True)
        runs.append(json.loads(report.read_text(encoding='utf-8')))
        if runs[-1].get('jtsGraphKeys') != graph_keys: raise ValueError('Replay ignored production graph-key mode')
        print(f"workers={workers}: {runs[-1]['elapsedSeconds']:.3f}s, {len(runs[-1]['components'])} components", flush=True)
    def results(run):
        return [(r['root'], r['inputVertices'], r['wkbBytes'], r['wkbSha256']) for r in run['components']]
    for run in runs[1:]:
        if results(run) != results(runs[0]) or run['orderedWkbSha256'] != runs[0]['orderedWkbSha256']:
            raise AssertionError(f"Parallel water geometry differs: workers={run['workers']}")
    if identity != (database.stat().st_size, database.stat().st_mtime_ns) or any(sha(p) != pins[str(p)] for p in sources):
        raise RuntimeError('Source database or pinned verification input changed')
    report = {'status': 'exact-ordered-wkb-match', 'scope': 'Water union replay; includes decoding, precision reduction, hashing and validity checks; excludes connectivity and MVT emission',
              'coreBuild': str(core), 'database': str(database), 'databaseBytes': identity[0], 'databaseMtimeNs': identity[1],
              'profileSha256': sha(profile), 'jtsGraphKeys': graph_keys,
              'sourcePins': pins, 'captureSha256': sha(capture), 'captureBytes': capture.stat().st_size,
              'components': len(roots), 'compileCommand': compile_command, 'elapsedSeconds': time.monotonic()-started,
              'runs': [{k: v for k, v in r.items() if k != 'components'} for r in runs],
              'artifacts': {str(repository_relative(p)): {'sha256': sha(p), 'bytes': p.stat().st_size} for p in output.rglob('*') if p.is_file()}}
    (output/'verification.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
    print('Exact ordered WKB matches for every selected component.', flush=True)


if __name__ == '__main__':
    main()
