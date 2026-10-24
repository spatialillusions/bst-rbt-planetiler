"""Verify frozen US test source coverage, without claiming generated-tile parity."""
import argparse
from collections import Counter
import csv
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import sqlite3
import sys

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
from lib.country_osm import bounds, contains


def read(path):
    return json.loads(Path(path).read_text(encoding='utf-8-sig'))


def identity(path):
    path = Path(path).resolve()
    before = path.stat()
    with path.open('rb') as stream:
        digest = hashlib.file_digest(stream, 'sha256').hexdigest()
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
        raise ValueError('Source changed during audit: ' + str(path))
    return {'path': str(path), 'bytes': after.st_size, 'sha256': digest}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    output = args.output.resolve()
    if output.exists() or not output.is_relative_to((ROOT / 'test-output').resolve()):
        raise ValueError('Use a fresh report under test-output')
    recipe_path = ROOT / 'config/us-validation-areas.json'
    recipe = read(recipe_path)
    sources = {}
    for name, source in recipe['sources'].items():
        actual = identity(ROOT / source['path'])
        if actual['sha256'] != source['sha256'] or read(ROOT / source['manifest']).get('status') != 'complete':
            raise ValueError('US test source is incomplete or differs: ' + name)
        sources[name] = dict(actual, manifest=identity(ROOT / source['manifest']))
    reports = {}
    for area in recipe['areas']:
        bounds(area['processingBounds']); bounds(area['comparisonBounds'])
        if not contains(area['processingBounds'], area['comparisonBounds']):
            raise ValueError('Comparison bounds escape processing context')
        reports[area['id']] = {'disdiSites': [], 'officialHydrographicClasses': Counter(),
                               'sampleOfficialRows': {}, 'ineligibleHydrographicRows': 0}
        if area.get('existingOsm'):
            actual = identity(ROOT / area['existingOsm'])
            state = read(ROOT / (area['existingOsm'] + '.source.json'))
            if actual['sha256'] != area['existingOsmSha256'] or state['sha256'] != actual['sha256'] or state['status'] != 'complete' or state['processingBounds'] != area['processingBounds']:
                raise ValueError('Existing regional OSM bytes/context differ')
            reports[area['id']]['existingOsm'] = actual
    connection = sqlite3.connect(Path(sources['disdi']['path']).as_uri() + '?mode=ro', uri=True)
    try:
        for area in recipe['areas']:
            for wanted in area['requiredDisdiSites']:
                row = connection.execute('SELECT a.OBJECTID,a.siteName,r.minx,r.miny,r.maxx,r.maxy FROM MirtaLocations_A a JOIN rtree_MirtaLocations_A_SHAPE r ON r.id=a.OBJECTID WHERE a.OBJECTID=?', (wanted['objectId'],)).fetchone()
                if row is None or row[1] != wanted['siteName'] or not contains(area['comparisonBounds'], list(row[2:])):
                    raise ValueError('Expected complete installation escapes comparison bounds: ' + str(wanted))
                reports[area['id']]['disdiSites'].append({'objectId': row[0], 'siteName': row[1], 'outwardRtreeEnvelope': list(row[2:])})
    finally:
        connection.close()
    # Eligibility is an inventory of original SQL inputs, not independent SQL or
    # MVT expected output. The original SQL execution is still required.
    eligible = {'Stream', 'Reservoir', 'Lake', 'Spring', 'Canal', 'Bay', 'Swamp', 'Basin', 'Channel', 'Gut', 'Bend', 'Falls', 'Rapids', 'Glacier', 'Arroyo', 'Sea'}
    unwrapped = []
    with Path(sources['usgs']['path']).open(encoding='utf-8-sig', newline='') as stream:
        for row in csv.DictReader(stream, delimiter='|'):
            lon, lat = float(row['prim_long_dec']), float(row['prim_lat_dec'])
            if not -180 <= lon <= 180:
                unwrapped.append({key: row[key] for key in ['feature_id', 'feature_name', 'feature_class', 'bgn_type', 'prim_long_dec', 'prim_lat_dec']})
                if len(unwrapped) > 100:
                    raise ValueError('Unexpected unbounded longitude exception inventory')
            lon = lon if -180 <= lon <= 180 else (lon + 180) % 360 - 180
            for area in recipe['areas']:
                w, s, e, n = area['comparisonBounds']
                if not (w <= lon <= e and s <= lat <= n):
                    continue
                report = reports[area['id']]
                if row['feature_class'] in eligible and row['bgn_type'] == 'Official' and row['feature_name']:
                    cls = row['feature_class']
                    report['officialHydrographicClasses'][cls] += 1
                    if cls not in report['sampleOfficialRows']:
                        report['sampleOfficialRows'][cls] = {key: row[key] for key in ['feature_id', 'feature_name', 'feature_class', 'bgn_type', 'prim_long_dec', 'prim_lat_dec']}
                else:
                    report['ineligibleHydrographicRows'] += 1
    for area in recipe['areas']:
        if area['requireOfficialHydrographicRows'] and not reports[area['id']]['officialHydrographicClasses']:
            raise ValueError('Planned hydrographic test has no positive source rows: ' + area['id'])
    for source in sources.values():
        if identity(Path(source['path']))['sha256'] != source['sha256']:
            raise ValueError('Source changed before audit publication')
    result = {'status': 'complete', 'scope': 'Source identity and positive geographic coverage only; native/candidate tile comparisons have not run',
              'observedUtc': datetime.now(timezone.utc).isoformat(), 'recipe': identity(recipe_path),
              'sources': sources, 'areas': reports, 'unwrappedUsGsRows': unwrapped}
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open('x', encoding='utf-8', newline='') as stream:
        json.dump(result, stream, indent=2); stream.write('\n')
    print('READY US source coverage inventory: ' + str(output), flush=True)


if __name__ == '__main__':
    main()
