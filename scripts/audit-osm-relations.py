"""Read-only complete-subgraph diagnostics; never approves a source exception.

Extract selected raw relations with all dependencies, inspect endpoint graphs,
and run independent libosmium polygon assembly. No snapping/repair is applied.
"""
import argparse
from collections import Counter
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import time
from lib.owned_process import run, now

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def relation_ids(text):
    values = text.split()
    if not values or len(values) > 1000 or any(not v.isascii() or not v.isdecimal() or int(v) <= 0 or int(v) >= 2**63 for v in values):
        raise ValueError('Expected 1–1000 positive signed-64-bit relation IDs')
    ids = list(map(int, values))
    if len(set(ids)) != len(ids):
        raise ValueError('Duplicate relation IDs')
    return sorted(ids)


def endpoint_graph(members, ways, nodes, role):
    selected = [m for m in members if m['type'] == 'w' and (m['role'] in ('', 'outer') if role == 'outer' else m['role'] == 'inner')]
    missing = sorted({m['ref'] for m in selected if m['ref'] not in ways})
    degree, closed, empty = Counter(), [], []
    for member in selected:
        refs = ways.get(member['ref'])
        if refs is None:
            continue
        if len(refs) < 2:
            empty.append(member['ref'])
        elif refs[0] == refs[-1]:
            closed.append(member['ref'])
        else:
            degree[refs[0]] += 1
            degree[refs[-1]] += 1
    odd = sorted(n for n, count in degree.items() if count % 2)
    # Keep the full endpoint list, but bound the quadratic gap diagnostic.
    nearest = None
    if len(odd) <= 2000:
        for i, a in enumerate(odd):
            for b in odd[i+1:]:
                if a not in nodes or b not in nodes:
                    continue
                x, y = nodes[a], nodes[b]
                distance = math.hypot(x[0]-y[0], x[1]-y[1])
                if nearest is None or distance < nearest['degreesEuclidean']:
                    nearest = {'nodes': [a, b], 'degreesEuclidean': distance, 'coordinates': [x, y]}
    return {'selectedMembers': len(selected), 'duplicateWayReferences': {str(k): v for k, v in Counter(m['ref'] for m in selected).items() if v > 1},
            'missingWays': missing, 'closedWays': closed, 'shortWays': empty,
            'openEndpointDegrees': {str(k): v for k, v in sorted(degree.items())}, 'oddEndpointNodes': odd,
            'nearestOddEndpointPair': nearest, 'gapSearchSkipped': len(odd) > 2000,
            'interpretation': 'Graph diagnostic only. Even endpoint degrees do not prove a valid polygon; odd nodes can coexist with usable closed parts. Gap units are Euclidean degrees, not ground distance.'}


def inspect(source, ids):
    import osmium
    nodes, ways, relations = {}, {}, {}
    refs_count = 0
    for obj in osmium.FileProcessor(str(source)):
        if isinstance(obj, osmium.osm.Node):
            if len(nodes) >= 2_000_000:
                raise ValueError('Diagnostic exceeds two million nodes')
            nodes[obj.id] = [obj.location.lon, obj.location.lat]
        elif isinstance(obj, osmium.osm.Way):
            refs = [n.ref for n in obj.nodes]
            refs_count += len(refs)
            if len(ways) >= 200_000 or refs_count > 5_000_000:
                raise ValueError('Diagnostic exceeds way/reference memory budget')
            ways[obj.id] = refs
        elif isinstance(obj, osmium.osm.Relation):
            if len(relations) >= 10_000:
                raise ValueError('Diagnostic exceeds relation budget')
            relations[obj.id] = {'id': obj.id, 'version': obj.version, 'tags': dict(obj.tags),
                                 'members': [{'type': m.type, 'ref': m.ref, 'role': m.role} for m in obj.members]}
    missing_relations = sorted(set(ids)-relations.keys())
    missing_nodes = sorted({n for refs in ways.values() for n in refs if n not in nodes})
    missing_members = [{'relation': r['id'], **m} for r in relations.values() for m in r['members']
                       if m['ref'] not in {'n': nodes, 'w': ways, 'r': relations}[m['type']]]
    if missing_relations or missing_nodes or missing_members:
        raise ValueError(f'Incomplete diagnostic subgraph: relations={missing_relations[:10]}, nodes={missing_nodes[:10]}, members={missing_members[:10]}')
    return {'nodes': len(nodes), 'ways': len(ways), 'relations': len(relations), 'wayNodeReferences': refs_count,
            'missingReferences': 0, 'cases': [{**relations[r], 'outer': endpoint_graph(relations[r]['members'], ways, nodes, 'outer'),
                                             'inner': endpoint_graph(relations[r]['members'], ways, nodes, 'inner')} for r in ids]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--expected-input-sha256', required=True)
    parser.add_argument('--relations-file', type=Path, required=True)
    parser.add_argument('--work-directory', type=Path, required=True)
    parser.add_argument('--reserve-free-gib', type=float, default=304)
    args = parser.parse_args()
    source, work = args.input.resolve(), args.work_directory.resolve()
    if not work.is_relative_to((ROOT/'test-output').resolve()) or work.exists() or source.is_relative_to(work):
        raise ValueError('Choose a fresh diagnostic work directory below test-output')
    if args.reserve_free_gib < 64 or not math.isfinite(args.reserve_free_gib):
        raise ValueError('Retain at least 64 GiB free-space reserve')
    if len(args.expected_input_sha256) != 64 or any(c not in '0123456789abcdef' for c in args.expected_input_sha256):
        raise ValueError('Expected a lowercase SHA-256 source identity')
    ids = relation_ids(args.relations_file.read_text(encoding='utf-8-sig'))
    work.mkdir(parents=True)
    native = ROOT/'.tools/geo/Library/bin/osmium.exe'
    pins = {str(p): sha(p) for p in [Path(__file__), ROOT/'scripts/lib/owned_process.py', native, args.relations_file.resolve(), ROOT/'config/geo-environment-win-64.lock']}
    initial = source.stat()
    report = {'status': 'running', 'parityAccepted': False, 'sourceExceptionApproved': False, 'startedUtc': now(),
              'source': str(source), 'sourceBytes': initial.st_size, 'expectedSourceSha256': args.expected_input_sha256, 'relationIds': ids, 'pins': pins,
              'limits': {'workBytes': 4*1024**3, 'extractBytes': 1024**3, 'reserveBytes': int(args.reserve_free_gib*1024**3), 'stageSeconds': 1800},
              'scope': 'Selected complete raw relation subgraphs and independent libosmium assembly; no full ABT/Imposm run or source-defect waiver.'}
    def write():
        (work/'audit.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
    stage_start = time.monotonic()
    def guard():
        if source.stat().st_size != initial.st_size or source.stat().st_mtime_ns != initial.st_mtime_ns:
            raise RuntimeError('Source changed during audit')
        if time.monotonic()-stage_start > 1800 or shutil.disk_usage(work).free < report['limits']['reserveBytes']:
            raise RuntimeError('Diagnostic time/free-space reserve exceeded')
        size = 0
        for p in work.rglob('*'):
            try:
                if p.is_file():
                    size += p.stat().st_size
            except FileNotFoundError:
                pass
        if size > report['limits']['workBytes'] or (work/'relations.osm.pbf').exists() and (work/'relations.osm.pbf').stat().st_size > report['limits']['extractBytes']:
            raise RuntimeError('Diagnostic scratch/extract budget exceeded')
    def execute(arguments, name):
        nonlocal stage_start
        stage_start = time.monotonic()
        run(arguments, work, name, os.environ.copy(), guard, ROOT)
        report.setdefault('stages', []).append(json.loads((work/'native-run.json').read_text(encoding='utf-8')))
    write()
    try:
        report['sourceSha256'] = sha(source)
        if report['sourceSha256'] != args.expected_input_sha256:
            raise ValueError('Diagnostic source SHA differs')
        guard()
        extract = work/'relations.osm.pbf'
        execute([native, 'getid', '-r', source, *('r'+str(r) for r in ids), '-o', extract, '--no-progress'], 'extract')
        execute([native, 'check-refs', '-r', extract], 'check-refs')
        report['subgraph'] = inspect(extract, ids)
        report['extract'] = {'path': str(extract), 'bytes': extract.stat().st_size, 'sha256': sha(extract)}
        exported = work/'areas.geojsonseq'
        execute([native, 'export', extract, '--geometry-types=polygon', '--add-unique-id=type_id', '--show-errors', '-o', exported, '-f', 'geojsonseq', '--no-progress', '--index-type=sparse_mem_array'], 'export')
        features = []
        with exported.open(encoding='utf-8') as stream:
            for line in stream:
                value = json.loads(line.lstrip('\x1e'))
                features.append({'id': value.get('id'), 'properties': value['properties']})
                if len(features) > 200_000:
                    raise ValueError('Independent export exceeds feature budget')
        report['independentExport'] = {'features': features, 'outputSha256': sha(exported),
                                       'diagnostics': {name: {'path': str(work/name), 'sha256': sha(work/name)} for name in ['export.stdout.log', 'export.stderr.log']},
                                       'interpretation': 'Inspect explicit relation errors and emitted IDs together. A missing exported feature alone does not prove a source defect or exact Imposm behavior.'}
        if any(sha(Path(p)) != h for p, h in pins.items()):
            raise RuntimeError('Diagnostic code/tool/input-list changed')
        guard()
        report.update(status='complete-diagnostic', completedUtc=now())
        write()
        print(json.dumps({'status': report['status'], 'relations': len(ids), 'extractBytes': extract.stat().st_size, 'report': str(work/'audit.json')}), flush=True)
    except BaseException as error:
        report.update(status='failed', error=str(error), completedUtc=now())
        write()
        raise


if __name__ == '__main__':
    main()
