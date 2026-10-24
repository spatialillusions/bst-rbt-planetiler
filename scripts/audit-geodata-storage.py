"""Read-only, bounded parallel verification before sharing existing geodata copies.

Run under run-windows-large-job.py. This never moves or removes source data.
"""
import argparse
import concurrent.futures
import hashlib
import json
from pathlib import Path
import time

ROOT = Path(__file__).resolve().parents[1]


def compare(pair):
    left, right = pair
    before = [p.stat() for p in pair]
    if before[0].st_size != before[1].st_size:
        raise ValueError('Different source sizes: '+str(left))
    hashes = [hashlib.sha256(), hashlib.sha256()]
    started = time.monotonic()
    with left.open('rb') as first, right.open('rb') as second:
        while True:
            a, b = first.read(4*1024**2), second.read(4*1024**2)
            if a != b:
                raise ValueError('Different source bytes: '+str(left))
            if not a:
                break
            hashes[0].update(a); hashes[1].update(b)
    for path, stat in zip(pair, before):
        after = path.stat()
        if (stat.st_size, stat.st_mtime_ns, stat.st_ino) != (after.st_size, after.st_mtime_ns, after.st_ino):
            raise ValueError('Source changed while auditing: '+str(path))
    result = {'left': str(left), 'right': str(right), 'bytes': before[0].st_size,
              'sha256': hashes[0].hexdigest(), 'rightSha256': hashes[1].hexdigest(),
              'leftMtimeNs': before[0].st_mtime_ns, 'rightMtimeNs': before[1].st_mtime_ns,
              'leftFileId': before[0].st_ino, 'rightFileId': before[1].st_ino,
              'seconds': time.monotonic()-started}
    if result['bytes'] > 1024**3:
        print('VERIFIED '+str(left)+' '+result['sha256'], flush=True)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--geodata-root', type=Path, default=Path('D:/geodata'))
    parser.add_argument('--output-directory', type=Path, required=True)
    parser.add_argument('--threads', type=int, default=3)
    args = parser.parse_args()
    work = args.output_directory.resolve(); shared = args.geodata_root.resolve()
    if work.exists() or not work.is_relative_to((ROOT/'test-output').resolve()) or not 1 <= args.threads <= 4:
        raise ValueError('Use a fresh generated output directory and 1..4 workers')
    left = ROOT/'test-data/tileserver-gl'; right = shared/'tileserver-gl'
    files = sorted(p for p in left.rglob('*') if p.is_file())
    if {p.relative_to(left) for p in files} != {p.relative_to(right) for p in right.rglob('*') if p.is_file()}:
        raise ValueError('TileServer GL file inventories differ; retain both trees')
    pairs = [(ROOT/'test-data/openstreetmap/planet-260921.osm.pbf', shared/'OpenStreetMap/planet-260921.osm.pbf')]
    pairs += [(p, right/p.relative_to(left)) for p in files]
    pairs.sort(key=lambda pair: pair[0].stat().st_size, reverse=True)
    work.mkdir(parents=True)
    (work/'request.json').write_text(json.dumps({'repository': str(ROOT), 'geodataRoot': str(shared),
        'threads': args.threads, 'pairs': [[str(p) for p in pair] for pair in pairs]}, indent=2)+'\n', encoding='utf-8')
    started = time.monotonic()
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.threads) as pool:
        records = list(pool.map(compare, pairs))
    report = {'status': 'complete-byte-identical-shared-source-audit', 'threads': args.threads,
              'seconds': time.monotonic()-started, 'files': records,
              'bytesEachCopy': sum(row['bytes'] for row in records),
              'scope': 'Every source byte compared and SHA-256 computed on both copies; no source mutation or deduplication'}
    (work/'verification.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
    print('COMPLETE '+str(len(records))+' files', flush=True)


if __name__ == '__main__':
    main()
