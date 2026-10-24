"""Read-only Sweden source availability audit; not country generation acceptance."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import sqlite3
import zlib

ROOT = Path(__file__).resolve().parents[1]


def read(path):
    return json.loads(Path(path).read_text(encoding='utf-8-sig'))


def fingerprint(path, crc=False):
    path = Path(path).resolve()
    before = path.stat()
    digest = hashlib.sha256()
    checksum = 0
    with path.open('rb') as stream:
        while chunk := stream.read(4 * 1024**2):
            digest.update(chunk)
            if crc:
                checksum = zlib.crc32(chunk, checksum)
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
        raise ValueError('Source changed during audit: ' + str(path))
    result = {'path': str(path), 'bytes': after.st_size, 'sha256': digest.hexdigest()}
    if crc:
        result['crc32'] = f'{checksum:08x}'
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    if output.exists() or not output.is_relative_to((ROOT / 'test-output').resolve()):
        raise ValueError('Use a fresh report under test-output')
    result = {'status': 'running', 'startedUtc': datetime.now(timezone.utc).isoformat(),
              'scope': 'Prepared auxiliary bytes and committed building owner availability only; no output, closure or rendering acceptance',
              'sources': []}
    manifests = [f'test-data/prepared/adapters/{name}/selected.source.json'
                 for name in ['natural_earth_10m', 'disdi', 'ne_physical_centerlines']]
    manifests += ['test-data/prepared/adapters/admin/admin.source.json',
                  'test-data/prepared/adapters/hydrographic-label/labels.source.json',
                  'test-data/prepared/indexes/nga-places-global.sqlite.source.json',
                  'test-data/auxiliary/nga-rest/global/populated_places/records.source.json']
    for relative in manifests:
        manifest = ROOT / relative
        state = read(manifest)
        if state.get('status') != 'complete':
            raise ValueError('Incomplete source: ' + relative)
        files = []
        for expected in state.get('outputs', [state]):
            actual = fingerprint(ROOT / expected['path'])
            if any(actual[key] != expected[key] for key in ['bytes', 'sha256']):
                raise ValueError('Prepared bytes differ: ' + actual['path'])
            files.append(actual)
        result['sources'].append({'manifest': fingerprint(manifest), 'files': files})
    for name in ['osm_ocean', 'osm_icesheet', 'ourairports_airports', 'ourairports_runways']:
        manifest = ROOT / f'test-data/prepared/auxiliary/{name}/prepared.json'
        state = read(manifest)
        if state.get('status') != 'complete':
            raise ValueError('Incomplete source: ' + name)
        files = []
        if state['members']:
            for expected in state['members']:
                actual = fingerprint(ROOT / expected['path'], crc=True)
                if any(actual[key] != expected[key] for key in ['bytes', 'crc32']):
                    raise ValueError('Extracted member differs: ' + actual['path'])
                files.append(actual)
        else:
            actual = fingerprint(ROOT / state['rawPath'])
            if actual['sha256'] != state['rawSha256']:
                raise ValueError('Source bytes differ: ' + actual['path'])
            files.append(actual)
        result['sources'].append({'manifest': fingerprint(manifest), 'files': files})
    # One small indexed query, immediately closed: never hold a long reader on
    # the DELETE-journal database while the independent coordinator commits.
    owners = [f'z5_x{x}_y{y}' for x in range(16, 19) for y in range(7, 11)]
    database = ROOT / 'test-output/candidates/global-buildings.mbtiles.partial.mbtiles'
    connection = sqlite3.connect(database.as_uri() + '?mode=ro', uri=True, timeout=1)
    try:
        rows = connection.execute('SELECT id,tiles,tile_digest FROM _rbt_shards WHERE id IN (' +
                                  ','.join('?' for _ in owners) + ')', owners).fetchall()
    finally:
        connection.close()
    if sorted(row[0] for row in rows) != sorted(owners):
        raise ValueError('Sweden building coverage is not yet fully committed')
    result['buildings'] = {'database': str(database), 'owners': [dict(zip(['id', 'tiles', 'tileDigest'], row)) for row in sorted(rows)],
                           'scope': 'Committed owner inventory; tiles span whole ownership cells. No tile copying or digest verification performed.'}
    old = read(ROOT / 'test-output/building-recovery/evening-resume-20261024-v1/audit.json')
    pins = old['signature']['pins']
    if len(pins) != 21 or any(fingerprint(Path(path))['sha256'] != value for path, value in pins.items()):
        raise ValueError('An independent building pin changed')
    result['buildingPinsVerified'] = len(pins)
    result['status'] = 'complete'
    result['completedUtc'] = datetime.now(timezone.utc).isoformat()
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open('x', encoding='utf-8', newline='') as stream:
        json.dump(result, stream, indent=2)
        stream.write('\n')
    print('READY source availability audit: ' + str(output), flush=True)


if __name__ == '__main__':
    main()
