"""Explicit prepared-reader/sidecar inventory; no tree-wide payload discovery.

Description reads bounded manifests and file metadata only. Verification is a
separate streaming action for the admitted integration controller.
"""
import hashlib
import json
from pathlib import Path

DEFAULTS = {
    'abt220_auxiliary': 'test-data/prepared/adapters/abt220/prepared.json',
    'natural_earth_10m': 'test-data/prepared/adapters/natural_earth_10m/selected.source.json',
    'disdi': 'test-data/prepared/adapters/disdi/selected.source.json',
    'ne_physical_centerlines': 'test-data/prepared/adapters/ne_physical_centerlines/selected.source.json',
    'admin': 'test-data/prepared/adapters/admin/admin.source.json',
    'hydrographic_labels': 'test-data/prepared/adapters/hydrographic-label/labels.source.json',
    'nga_geonames_populated_places': 'test-data/auxiliary/nga-rest/global/populated_places/records.source.json',
    'nga_places_index': 'test-data/prepared/indexes/nga-places-global.sqlite.source.json',
    **{name: 'test-data/prepared/auxiliary/'+name+'/prepared.json'
       for name in ('osm_ocean', 'osm_icesheet', 'ourairports_airports', 'ourairports_runways')},
}


def read(path):
    path = Path(path)
    if path.stat().st_size > 16*1024**2:
        raise ValueError('Bounded prepared-input manifest required')
    return json.loads(path.read_text(encoding='utf-8-sig'))


def identity(path):
    path = Path(path).resolve(strict=True); info = path.stat()
    if not path.is_file():
        raise ValueError('Prepared input is not a regular file')
    return dict(path=str(path), size=info.st_size, device=info.st_dev,
                file_id=info.st_ino, mtime_ns=info.st_mtime_ns)


def describe(context, configuration):
    context = Path(context)
    baseline = read(configuration['prepared_auxiliary_baseline']['path'])
    if baseline.get('schema') != 'bst.rbt.prepared-auxiliary-baseline/v2':
        raise ValueError('Authoritative prepared baseline schema required')
    groups = baseline['groups']
    by_id = {row['id']: row for row in groups}
    required = set(DEFAULTS) | {'nga_geonames_hydrographic_context', 'nga_geonames_administrative_regions_context'}
    if len(by_id) != len(groups) or set(by_id) != required:
        raise ValueError('Complete unique selected prepared/provenance groups required')
    rows = {}; result = []
    def add(path, expected=None, role='reader-or-source-member'):
        actual = identity(path)
        if expected and actual['size'] != expected['bytes']:
            raise ValueError('Prepared member size differs from authoritative baseline')
        item = dict(actual, expected_sha256=expected['sha256'] if expected else None, role=role)
        prior = rows.get(actual['path'])
        if (prior and prior['expected_sha256'] is not None
                and item['expected_sha256'] is not None
                and prior['expected_sha256'] != item['expected_sha256']):
            raise ValueError('Conflicting prepared file identity')
        if not prior or prior['expected_sha256'] is None:
            rows[actual['path']] = item
        return actual['path']
    for name, group in by_id.items():
        expected = group['manifest']
        if name == 'disdi':
            selected = Path(configuration['auxiliary']['disdi-manifest'])
        elif name in DEFAULTS:
            selected = context/DEFAULTS[name]
        else:
            selected = Path(expected['path'])
        if selected.resolve(strict=True) != Path(expected['path']).resolve(strict=True):
            raise ValueError('Prepared default/override differs from selected baseline: '+name)
        raw = selected.read_bytes()
        if len(raw) != expected['bytes'] or hashlib.sha256(raw).hexdigest() != expected['sha256']:
            raise ValueError('Prepared metadata drift: '+name)
        state = read(selected)
        if state.get('status') != 'complete':
            raise ValueError('Prepared source is incomplete: '+name)
        paths = [add(selected, expected, 'provenance-manifest')]
        for item in group['files']:
            path = Path(item['path']); paths.append(add(path, item,
                'upstream-lineage' if name.endswith('_context') else 'reader-or-source-member'))
            if path.suffix.lower() == '.shp':
                for suffix in ('.shp', '.shx', '.dbf', '.prj', '.cpg', '.qix', '.sbn', '.sbx', '.qpj'):
                    sidecar = path.with_suffix(suffix)
                    if suffix in ('.shp', '.shx', '.dbf', '.prj') and not sidecar.is_file():
                        raise ValueError('Missing required actual shapefile member')
                    if sidecar.is_file() and str(sidecar.resolve()) not in rows:
                        # Existing generated spatial indices are pinned at this
                        # admission; do not invent a historical digest for them.
                        paths.append(add(sidecar, role='current-derived-reader-support'))
            if path.suffix.lower() in ('.gpkg', '.sqlite'):
                if any(Path(str(path)+tail).exists() for tail in ('-wal', '-shm', '-journal')):
                    raise ValueError('Prepared database has active/recovery state')
        result.append(dict(id=name, members=paths))
    return dict(schema='bst.rbt.prepared-input-inventory/v1', groups=result,
        files=list(rows.values()), payload_bytes=sum(row['size'] for row in rows.values()),
        scope='Explicit selected prepared inputs and current sidecars; no source crop or guessed whole-repository scan')


def verify(inventory):
    """Full before/after digests, once per physical file within this action."""
    if inventory.get('schema') != 'bst.rbt.prepared-input-inventory/v1':
        raise ValueError('Prepared input inventory schema differs')
    result = []; cache = {}
    for item in inventory['files']:
        before = identity(item['path'])
        if any(before[key] != item[key] for key in before):
            raise ValueError('Prepared file identity changed since description')
        key = (before['device'], before['file_id'], before['size'], before['mtime_ns'])
        if key not in cache:
            with Path(before['path']).open('rb') as stream:
                cache[key] = hashlib.file_digest(stream, 'sha256').hexdigest()
        digest = cache[key]
        if identity(item['path']) != before or item['expected_sha256'] not in (None, digest):
            raise ValueError('Prepared file content differs from selected baseline')
        result.append(dict(before, sha256=digest, role=item['role'],
                           historical_digest_verified=item['expected_sha256'] is not None))
    return result
