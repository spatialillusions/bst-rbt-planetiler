"""Verify pinned raw Overture inputs without producing a second global copy."""
import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
from datetime import datetime, timezone
from lib.overture_stac import select_objects

ROOT = Path(__file__).resolve().parents[1]
COMMON = ROOT / 'scripts/prepare-global-places.py'
spec = importlib.util.spec_from_file_location('rbt_overture_common', COMMON)
common = importlib.util.module_from_spec(spec)
spec.loader.exec_module(common)


def load(path):
    return json.loads(path.read_text(encoding='utf-8-sig'))


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def prepare(root, entries, catalog_file, output, bounds, scope):
    output = output.resolve()
    if not output.is_relative_to((root / 'test-data/prepared').resolve()) and not output.is_relative_to((root / 'test-output').resolve()):
        raise ValueError('Manifest must be under generated prepared/evidence directories')
    output.parent.mkdir(parents=True, exist_ok=True)
    with common.lock(Path(str(output) + '.lock')):
        return _prepare(root, entries, catalog_file, output, bounds, scope)


def _prepare(root, entries, catalog_file, output, bounds, scope):
    """Entries must come from the frozen catalog (or a synthetic test catalog)."""
    output = output.resolve()
    if not output.is_relative_to((root / 'test-data/prepared').resolve()) and not output.is_relative_to((root / 'test-output').resolve()):
        raise ValueError('Manifest must be under generated prepared/evidence directories')
    pins = {'catalogSha256': sha(catalog_file), 'preparerSha256': sha(Path(__file__)),
            'commonSha256': sha(COMMON),
            'stacSelectorSha256': sha(ROOT / 'scripts/lib/overture_stac.py')}
    previous = load(output) if output.exists() else None
    if previous and (previous.get('pins') != pins or previous.get('processingBounds') != bounds or previous.get('scope') != scope):
        raise ValueError('Preserve prior manifest and choose a fresh output for changed inputs')
    files = []
    for index, entry in enumerate(entries, 1):
        # The Overture directory may be a project alias to a shared dataset.
        # Allow that one canonical root, while rejecting traversal and nested
        # links escaping it. Preserve historical manifests instead of rewriting
        # their original absolute paths when storage is relocated.
        relative = Path(entry['path'])
        if (relative.is_absolute() or '..' in relative.parts or
                not relative.parts or relative.parts[0] != 'overture'):
            raise ValueError('Catalog path escapes the Overture root')
        path = (root / 'test-data' / relative).resolve()
        if not path.is_relative_to((root / 'test-data/overture').resolve()):
            raise ValueError('Catalog path escapes the Overture root')
        sidecar = Path(str(path) + '.source.json')
        if not path.is_file() or not sidecar.is_file():
            raise ValueError('Finish pinned download first: ' + entry['id'])
        state = load(sidecar)
        before = path.stat()
        if (state.get('status') != 'complete' or state.get('url') != entry['url'] or
                state.get('bytes') != entry['expectedBytes'] or before.st_size != entry['expectedBytes']):
            raise ValueError('Download identity/size differs: ' + entry['id'])
        identity = {'id': entry['id'], 'path': str(path), 'bytes': before.st_size,
                    'mtimeNs': before.st_mtime_ns,
                    'mtimeMillis': before.st_mtime_ns // 1_000_000,
                    'sha256': state['sha256'], 'downloadManifestSha256': sha(sidecar)}
        cache = output.parent / 'verified-files' / (hashlib.sha256(entry['id'].encode()).hexdigest() + '.json')
        cached = load(cache) if cache.exists() else None
        if cached != identity and sha(path) != state['sha256']:
            raise ValueError('Downloaded SHA differs: ' + entry['id'])
        if path.stat().st_size != before.st_size or path.stat().st_mtime_ns != before.st_mtime_ns:
            raise ValueError('Raw file changed during verification: ' + entry['id'])
        files.append(identity)
        cache.parent.mkdir(parents=True, exist_ok=True)
        common.write(cache, identity)
        print(f'VERIFIED {index}/{len(entries)} {entry["id"]}', flush=True)
    if not files or len({f['id'] for f in files}) != len(files):
        raise ValueError('Empty or duplicated Overture selection')
    if previous and previous.get('files') != files:
        raise ValueError('Input selection changed; preserve prior manifest and choose a fresh output')
    for path, expected in [(catalog_file, pins['catalogSha256']), (COMMON, pins['commonSha256']), (Path(__file__), pins['preparerSha256']),
                           (ROOT / 'scripts/lib/overture_stac.py', pins['stacSelectorSha256'])]:
        if sha(path) != expected:
            raise ValueError('Preparation configuration/code changed in flight')
    state = {'status': 'complete', 'formatVersion': 1, 'id': 'overture-raw-inputs',
             'scope': scope, 'processingBounds': bounds, 'pins': pins,
             'overtureRelease': load(catalog_file)['overtureRelease'],
             'files': files, 'bytes': sum(f['bytes'] for f in files),
             'verifiedUtc': datetime.now(timezone.utc).isoformat(),
             'verification': 'Full SHA on first preparation; cached reuse requires unchanged file size/mtime and download manifest identity',
             'areaRule': 'Java GeographicLib WGS84 ground area from source geometry, >=1 m2; raw-vs-DuckDB parity requires control'}
    output.parent.mkdir(parents=True, exist_ok=True)
    if not previous:
        common.write(output, state)
    print('READY ' + str(output), flush=True)
    return state


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--region', default='global')
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    catalog_file = ROOT / 'config/auxiliary-sources.json'
    catalog = load(catalog_file)
    if args.region == 'global':
        bounds = [-180, -90, 180, 90]
        entries = sorted([e for e in catalog['entries'] if e['format'] == 'geoparquet' and e.get('product','buildings/building') == 'buildings/building'], key=lambda e: e['id'])
    else:
        area = next(a for a in load(ROOT / 'config/osm-extracts.json')['extracts'] if a['id'] == args.region)
        bounds = area['processingBounds']
        entries = select_objects(ROOT, catalog, bounds)
    output = args.output or ROOT / 'test-data/prepared/overture-inputs' / args.region / 'manifest.json'
    prepare(ROOT, entries, catalog_file, output, bounds, args.region)


if __name__ == '__main__':
    main()
