"""Compare complete land-cover cascade/native accounting with bounded disk storage.

Use after supported family publication and a complete parallel archive comparison.
Native request scheduling may differ; every input/output WKB digest must match.
"""
import argparse
import hashlib
import json
from pathlib import Path
import sqlite3
from contextlib import closing

ROOT = Path(__file__).resolve().parents[1]
FIELDS = ['operation', 'inputGeometries', 'inputVertices', 'inputBytes', 'inputSha256',
          'outputVertices', 'outputBytes', 'outputSha256']
LEVEL_FIELDS = ['zoom', 'sourceRows', 'sourceMetadataOnlyUpdates', 'sourceGeometryUpdates',
                'cellPolygonParts', 'cellGroups', 'crossCellAdjacencyPairs', 'crossCellClusters', 'outputPolygons']


def read(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def sessions(build):
    result = list(build.get('nativeGeometryPool', {}).get('closedSessions', []))
    for item in [build['landcoverSourceRepair'], build['deferredGeometry']['landcover']['nativeUnion']]:
        if 'directory' in item:
            result.append(item)
    return {str(Path(item['directory']).resolve()): item for item in result}.values()


def compare_native(reference, candidate, database):
    counts = []; inputs = {}
    with closing(sqlite3.connect(database)) as store:
        store.executescript('PRAGMA journal_mode=OFF; PRAGMA synchronous=OFF; PRAGMA cache_size=-8192; PRAGMA temp_store=FILE; '
                            'PRAGMA max_page_count=262144; CREATE TABLE signatures(kind INTEGER,key BLOB,reference INTEGER,candidate INTEGER,PRIMARY KEY(kind,key)) WITHOUT ROWID;')
        insert = 'INSERT INTO signatures VALUES(?,?,?,?) ON CONFLICT(kind,key) DO UPDATE SET reference=reference+excluded.reference,candidate=candidate+excluded.candidate'
        for side, build in enumerate([reference, candidate]):
            total = 0; batch = []
            for session in sessions(build):
                directory = Path(session['directory']); calls = directory/'calls.jsonl'; worker = directory/'worker.json'
                if sha(calls) != session['callsSha256'] or read(worker).get('status') != 'complete' or session.get('processAlive', False):
                    raise ValueError('Native session identity/closure failed: '+str(directory))
                inputs[str(calls)] = sha(calls); inputs[str(worker)] = sha(worker); count = 0
                with calls.open(encoding='utf-8') as stream:
                    for line in stream:
                        record = json.loads(line); count += 1
                        if record['call'] != count or record['operation'] not in ['union', 'make-valid']:
                            raise ValueError('Native call order/operation is invalid')
                        values = [record[field] for field in FIELDS]
                        for kind, value in [(0, values), (1, [record['context'], *values])]:
                            key = hashlib.sha256(json.dumps(value, separators=(',', ':'), ensure_ascii=True).encode()).digest()
                            batch.append((kind, key, int(side == 0), int(side == 1)))
                        if len(batch) >= 5000:
                            store.executemany(insert, batch); batch.clear(); store.commit()
                if count != session['completedCalls'] or read(worker)['calls'] != count:
                    raise ValueError('Native session call count differs')
                total += count
            if batch:
                store.executemany(insert, batch); store.commit()
            counts.append(total)
        mismatch = {str(kind): store.execute('SELECT count(*) FROM signatures WHERE kind=? AND reference!=candidate', (kind,)).fetchone()[0] for kind in [0, 1]}
    if any(sha(Path(path)) != digest for path, digest in inputs.items()):
        raise ValueError('Native evidence changed during comparison')
    return {'referenceCalls': counts[0], 'candidateCalls': counts[1], 'wkbMismatchSignatures': mismatch['0'],
            'contextMismatchSignatures': mismatch['1'], 'nativeEvidencePins': inputs,
            'sqliteCacheBytes': 8*1024**2, 'maximumDatabaseBytes': 1024**3}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference-build', type=Path, required=True)
    parser.add_argument('--candidate-build', type=Path, required=True)
    parser.add_argument('--archive-comparison', type=Path, required=True)
    parser.add_argument('--output-directory', type=Path, required=True)
    args = parser.parse_args(); output = args.output_directory.resolve()
    if output.exists() or not output.is_relative_to((ROOT/'test-output').resolve()):
        raise ValueError('Use fresh generated output')
    paths = [Path(__file__), args.reference_build.resolve(), args.candidate_build.resolve(), args.archive_comparison.resolve()]
    pins = {str(path): sha(path) for path in paths}
    reference = read(args.reference_build); candidate = read(args.candidate_build); archive = read(args.archive_comparison)
    if any(build.get('processingFailures') != 0 or build.get('sdkGeometryFailureCount') != 0 for build in [reference, candidate]):
        raise ValueError('Both builds must have zero processing/SDK losses')
    if not archive.get('featureSequenceEquivalent') or not archive.get('canonicalEquivalent') or archive['tiles'] != archive['byteIdenticalTiles']:
        raise ValueError('Complete unchanged-payload archive proof is required')
    for side, path in [('reference', args.reference_build), ('candidate', args.candidate_build)]:
        if Path(archive['sources'][side]['archive']).resolve() != Path(str(path.resolve()).removesuffix('.build.json')):
            raise ValueError('Archive comparison belongs to another build')
    left = reference['deferredGeometry']['landcover']; right = candidate['deferredGeometry']['landcover']
    levels = [[{key: level[key] for key in LEVEL_FIELDS} for level in item['levels']] for item in [left, right]]
    if levels[0] != levels[1] or left['sourceRows'] != right['sourceRows'] or reference['landcoverSourceRepair']['completedCalls'] != candidate['landcoverSourceRepair']['completedCalls']:
        raise AssertionError('Complete source/cascade accounting differs')
    output.mkdir(parents=True); native = compare_native(reference, candidate, output/'native-signatures.sqlite')
    if native['wkbMismatchSignatures'] or native['contextMismatchSignatures'] or native['referenceCalls'] != native['candidateCalls']:
        status = 'fail-native-conservation'
    else:
        status = 'exact-source-native-and-tile-conservation'
    if any(sha(Path(path)) != digest for path, digest in pins.items()):
        raise ValueError('Verification input changed')
    report = {'status': status, 'parityAccepted': False, 'sourcePins': pins, 'sourceRows': left['sourceRows'],
              'sourceMakeValidCalls': reference['landcoverSourceRepair']['completedCalls'], 'levels': levels[0], 'native': native,
              'tiles': archive['tiles'], 'scope': 'Complete converter-preservation control; original RBT/native/style/planet acceptance remains separate'}
    (output/'verification.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8'); print(status, native['candidateCalls'], flush=True)
    if status != 'exact-source-native-and-tile-conservation':
        raise AssertionError('Native conservation failed; preserve diagnostics')


if __name__ == '__main__':
    main()
