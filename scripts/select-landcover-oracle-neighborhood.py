"""Select complete raw neighbourhood graphs from a frozen local land-cover parent.

Envelope selection deliberately overselects geometry. It does not clip/repair
source objects, compute a regional union closure or claim global context parity.
"""
import argparse
import hashlib
import importlib.util
import json
import math
import os
from pathlib import Path
import re
import shutil
import time

from lib.native_memory import memory_budget, MEMORY_LIMIT
from lib.owned_process import run, now

ROOT = Path(__file__).resolve().parents[1]


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, required=True)
    parser.add_argument('--expected-input-sha256', required=True)
    parser.add_argument('--bounds', required=True, help='WGS84 west,south,east,north')
    parser.add_argument('--work-directory', type=Path, required=True)
    args = parser.parse_args()
    source, work = args.input.resolve(), args.work_directory.resolve()
    bounds = list(map(float, args.bounds.split(',')))
    if (len(bounds) != 4 or not all(map(math.isfinite, bounds)) or
            not -180 <= bounds[0] < bounds[2] <= 180 or not -90 <= bounds[1] < bounds[3] <= 90):
        raise ValueError('Use a finite non-wrapping WGS84 rectangle')
    if not re.fullmatch('[0-9a-f]{64}', args.expected_input_sha256) or source.stat().st_size > 64*1024**2:
        raise ValueError('Use a checksum-pinned local parent no larger than 64 MiB')
    if work.exists() or not work.is_relative_to((ROOT / 'test-output').resolve()) or work == (ROOT / 'test-output').resolve():
        raise ValueError('Retain previous evidence and select a fresh work directory below test-output')
    work.mkdir(parents=True)
    peak = memory_budget()
    started = time.monotonic()
    initial = source.stat()
    native = ROOT / '.tools/geo/Library/bin/osmium.exe'
    if os.name != 'nt' or not native.is_file():
        raise ValueError('This selector currently uses the pinned Windows GIS environment')
    pins = {str(path): sha(path) for path in [Path(__file__), native, ROOT / 'config/geo-environment-win-64.lock', ROOT / 'scripts/lib/native_memory.py', ROOT / 'scripts/lib/owned_process.py', ROOT / 'scripts/audit-osm-relations.py']}
    report = {'formatVersion': 1, 'status': 'running', 'startedUtc': now(), 'source': str(source),
              'sourceSha256': args.expected_input_sha256, 'sourceBytes': initial.st_size, 'bounds': bounds, 'pins': pins,
              'scope': 'complete-graphs-of-envelope-selected-local-parent-objects', 'parityAccepted': False,
              'fullRegionalUnionContext': False, 'sourceTagsOrCoordinatesEdited': False,
              'limits': {'seconds': 600, 'processMemoryBytes': MEMORY_LIMIT, 'parentBytes': 64*1024**2,
                         'extractBytes': 256*1024, 'workBytes': 256*1024**2, 'reserveFreeBytes': 64*1024**3}}
    def write():
        (work / 'selection.json').write_text(json.dumps(report, indent=2, ensure_ascii=False)+'\n', encoding='utf-8', newline='')
    def guard():
        current = source.stat()
        if current.st_size != initial.st_size or current.st_mtime_ns != initial.st_mtime_ns:
            raise ValueError('Frozen local parent changed during selection')
        if time.monotonic()-started > 600 or shutil.disk_usage(work).free < 64*1024**3:
            raise ValueError('Selection exceeded time/free-space limits')
        if sum(path.stat().st_size for path in work.iterdir() if path.is_file()) > 256*1024**2:
            raise ValueError('Selection scratch budget exceeded')
        if (work / 'neighborhood.osm.pbf').exists() and (work / 'neighborhood.osm.pbf').stat().st_size > 256*1024:
            raise ValueError('Selected extract exceeds the existing native SQL 256-KiB cap; retain this failed selection')
    def execute(arguments, stage):
        run(arguments, work, stage, os.environ.copy(), guard, ROOT)
        report.setdefault('stages', []).append(json.loads((work / 'native-run.json').read_text(encoding='utf-8')))
    write()
    try:
        if sha(source) != args.expected_input_sha256:
            raise ValueError('Frozen parent SHA mismatch')
        import osmium
        class Inventory(osmium.SimpleHandler):
            def __init__(self):
                super().__init__(); self.ways = {}; self.relations = {}; self.nodes = 0
            def node(self, node):
                self.nodes += 1
                if self.nodes > 3_000_000:
                    raise ValueError('Local parent exceeds three million nodes')
                if self.nodes % 65536 == 0:
                    guard()
            def way(self, way):
                if len(self.ways) >= 200_000:
                    raise ValueError('Local parent exceeds 200,000 ways')
                coordinates = [(node.location.lon, node.location.lat) for node in way.nodes]
                if coordinates:
                    self.ways[way.id] = (min(p[0] for p in coordinates), min(p[1] for p in coordinates),
                                         max(p[0] for p in coordinates), max(p[1] for p in coordinates))
                else:
                    self.ways[way.id] = None
            def relation(self, relation):
                if len(self.relations) >= 10_000:
                    raise ValueError('Local parent exceeds 10,000 relations')
                self.relations[relation.id] = [(member.type, member.ref) for member in relation.members]
        inventory = Inventory()
        inventory.apply_file(str(source), locations=True, idx='sparse_mem_array')
        relation_bounds = {}
        def envelope(identifier, ancestors=()):
            if identifier in relation_bounds:
                return relation_bounds[identifier]
            if identifier in ancestors or len(ancestors) >= 64:
                raise ValueError('Cyclic/excessive relation nesting in local parent')
            boxes = []
            for kind, member in inventory.relations[identifier]:
                box = inventory.ways[member] if kind == 'w' else envelope(member, ancestors+(identifier,)) if kind == 'r' else None
                if box is not None:
                    boxes.append(box)
            result = (min(b[0] for b in boxes), min(b[1] for b in boxes), max(b[2] for b in boxes), max(b[3] for b in boxes)) if boxes else None
            relation_bounds[identifier] = result
            return result
        def intersects(box):
            return box is not None and box[0] <= bounds[2] and box[2] >= bounds[0] and box[1] <= bounds[3] and box[3] >= bounds[1]
        ways = sorted(identifier for identifier, box in inventory.ways.items() if intersects(box))
        relations = sorted(identifier for identifier in inventory.relations if intersects(envelope(identifier)))
        if not relations or len(relations) > 1000 or len(ways) > 10000:
            raise ValueError('Require 1–1000 relations and no more than 10,000 selected ways')
        ids = work / 'selected-ids.txt'
        ids.write_text(''.join(f'w{identifier}\n' for identifier in ways)+''.join(f'r{identifier}\n' for identifier in relations), encoding='utf-8', newline='')
        report.update(parentCounts={'nodes': inventory.nodes, 'ways': len(inventory.ways), 'relations': len(inventory.relations)},
                      selectedWayIds=ways, selectedRelationIds=relations, selectedIdsSha256=sha(ids))
        write()
        extract = work / 'neighborhood.osm.pbf'
        execute([native, 'getid', '-r', source, '-i', ids, '-o', extract, '--no-progress'], 'extract')
        execute([native, 'check-refs', '-r', extract], 'check-refs')
        spec = importlib.util.spec_from_file_location('relation_audit', ROOT / 'scripts/audit-osm-relations.py')
        audit = importlib.util.module_from_spec(spec); spec.loader.exec_module(audit)
        report['subgraph'] = audit.inspect(extract, relations)
        report['extract'] = {'path': str(extract), 'bytes': extract.stat().st_size, 'sha256': sha(extract)}
        if any(sha(Path(path)) != digest for path, digest in pins.items()) or sha(source) != args.expected_input_sha256:
            raise ValueError('Pinned selection code/tool/parent changed')
        guard()
        report.update(status='complete-selected-graphs', completedUtc=now(), peakProcessMemoryBytes=peak())
        write()
        print(json.dumps({'status': report['status'], 'selectedWays': len(ways), 'selectedRelations': len(relations), 'extract': report['extract']}))
    except BaseException as error:
        report.update(status='failed', error=str(error), completedUtc=now(), peakProcessMemoryBytes=peak())
        write()
        raise


if __name__ == '__main__':
    main()
