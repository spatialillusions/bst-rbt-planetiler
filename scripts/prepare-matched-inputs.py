"""Stage matched regional OSM and Overture inputs for both ABT implementations."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import threading
import time
import uuid

from lib.owned_process import run as run_owned

LANDCOVER_WHERE = "(subtype = 'urban' AND cartography.min_zoom = 8) OR cartography.max_zoom <= 7"


def read(path):
    return json.loads(Path(path).read_text(encoding='utf-8-sig'))


def sha(path):
    result = hashlib.sha256()
    with Path(path).open('rb') as stream:
        while block := stream.read(1024**2):
            result.update(block)
    return result.hexdigest()


def pin(path):
    path = Path(path).resolve(strict=True)
    return dict(path=str(path), bytes=path.stat().st_size, sha256=sha(path))


def identity(path):
    value = Path(path).stat()
    return dict(device=value.st_dev, inode=value.st_ino, bytes=value.st_size, mtime_ns=value.st_mtime_ns)


def output_pin(path):
    before = identity(path)
    result = pin(path)
    if identity(path) != before:
        raise ValueError('Selected output changed while recording its digest')
    result['identity'] = before
    result['source_stamp'] = dict(device=before['device'], inode=before['inode'],
                                  size=before['bytes'], mtime_ns=before['mtime_ns'])
    return result


def checkpoint_pin(row):
    """Reuse the digest from a closed native checkpoint for its unchanged output."""
    current = identity(row['path'])
    if row.get('identity') != current or row['bytes'] != current['bytes']:
        raise ValueError('Closed regional output identity changed')
    return dict(row, source_stamp=dict(device=current['device'], inode=current['inode'],
                                      size=current['bytes'], mtime_ns=current['mtime_ns']))


def selected_geometry(region):
    """Optional exact source AOI, with the historical rectangle as the default."""
    if 'geometry' not in region:
        return None
    from shapely.geometry import shape
    value = region['geometry']
    if not isinstance(value, dict) or value.get('type') not in ('Polygon', 'MultiPolygon'):
        raise ValueError('Regional geometry must be Polygon or MultiPolygon')
    geometry = shape(value)
    if geometry.is_empty or not geometry.is_valid:
        raise ValueError('Regional geometry must be nonempty and valid')
    if list(geometry.bounds) != list(region['bounds']):
        raise ValueError('Region bounds must match its exact geometry')
    source = region.get('geometry_source')
    if not source or pin(source['path']) != source:
        raise ValueError('Pinned regional geometry source changed')
    document = read(source['path'])
    source_geometry = document.get('geometry') if document.get('type') == 'Feature' else document
    if not shape(source_geometry).normalize().equals_exact(geometry.normalize(),0):
        raise ValueError('Inline geometry differs from the pinned source')
    return geometry


def regional_predicate(geometry_sql, bounds, geometry=None, has_bbox=False):
    w, s, e, n = bounds
    envelope = (f'bbox.xmin<={e} AND bbox.xmax>={w} AND '
                f'bbox.ymin<={n} AND bbox.ymax>={s}') if has_bbox else 'true'
    mask = (f'ST_GeomFromGeoJSON({literal(json.dumps(geometry, separators=(",", ":")))})'
            if geometry is not None else f'ST_MakeEnvelope({w},{s},{e},{n})')
    return f'({envelope}) AND ST_Intersects({geometry_sql},{mask})'


def literal(value):
    return "'" + str(value).replace("'", "''") + "'"


def has_objects(path):
    import osmium
    class FoundObject(Exception):
        pass
    class Probe(osmium.SimpleHandler):
        def node(self, _value):
            raise FoundObject()
        way = node
        relation = node
    try:
        Probe().apply_file(str(path))
        return False
    except FoundObject:
        return True


def closure_arguments(osmium, seed, source, output):
    if not has_objects(seed):
        return [osmium, 'cat', seed, '-o', output, '--fsync']
    return [osmium, 'getid', '--add-referenced', '--id-osm-file', seed, source, '-o', output, '--fsync']


def validate(plan):
    if plan.get('schema') != 'bst.abt220.neutral-input-plan/v1':
        raise ValueError('Explicit matched-input stage plan required')
    output = Path(plan['output'])
    if not output.is_absolute():
        raise ValueError('Absolute owned output required')
    for parent in (output, *output.parents):
        if parent.is_symlink() or parent.is_junction():
            raise ValueError('Physical matched-input namespace required')
    ids = set()
    for region in plan['regions']:
        name = region['id']
        if not name or any(c not in 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-' for c in name) or name in ids:
            raise ValueError('Unique safe region IDs required')
        ids.add(name)
        bounds = region['bounds']
        if len(bounds) != 4 or not all(math.isfinite(x) for x in bounds):
            raise ValueError('Finite region bounds required')
        w, s, e, n = bounds
        if not -180 <= w < e <= 180 or not -85.051129 <= s < n <= 85.051129:
            raise ValueError('Non-wrapping regional bounds required')
        selected_geometry(region)
    if not ids or len(ids) > 8:
        raise ValueError('Bounded batch of regions required')
    for name in ['maximum_bytes', 'maximum_seconds', 'duckdb_memory_bytes']:
        if type(plan['limits'][name]) is not int or plan['limits'][name] <= 0:
            raise ValueError('Positive finite ' + name + ' required')
    threads=plan['limits'].get('duckdb_threads',2)
    if type(threads) is not int or not 1<=threads<=64:
        raise ValueError('DuckDB threads must be an integer from 1 to 64')
    if plan['limits'].get('reserve_free_gib', 0) < 700:
        raise ValueError('Preserve the D: reserve')
    return plan


def stage(plan, resume=False):
    import duckdb
    root = Path(plan['output']).absolute()
    if root.exists() and not resume:
        raise ValueError('Fresh matched-input workspace required; use --resume for the same frozen plan')
    parent = root.parent
    while not parent.exists():
        parent = parent.parent
    reserve = plan['limits']['reserve_free_gib'] * 1024**3
    if shutil.disk_usage(parent).free < reserve + plan['limits']['maximum_bytes']:
        raise ValueError('Insufficient stage disk admission')
    receipt_pin = plan['parent_planet_receipt']
    if pin(receipt_pin['path']) != receipt_pin:
        raise ValueError('Planet receipt changed')
    parent_receipt = read(receipt_pin['path'])
    if parent_receipt.get('status') != 'verified-planet-source' or parent_receipt.get('validation', {}).get('full_parse') is not True:
        raise ValueError('Verified complete planet input required')
    planet = Path(parent_receipt['path'])
    before = identity(planet)
    expected = parent_receipt['source_stamp']
    # The acquisition receipt binds the same Windows/Python stat fields.
    for name in ['device', 'inode', 'mtime_ns']:
        if name in expected and before[name] != expected[name]:
            raise ValueError('Planet source identity changed')
    if before['bytes'] != parent_receipt['size']:
        raise ValueError('Planet source size changed')
    if pin(plan['osmium']['path']) != plan['osmium']:
        raise ValueError('Installed Osmium identity changed')
    raw = [*plan['buildings'], *plan['landcover'], *plan.get('auxiliary', [])]
    snapshots = {}
    for item in raw:
        path = Path(item['path'])
        if path.stat().st_size != item['bytes']:
            raise ValueError('Declared raw input size changed')
        snapshots[str(path)] = identity(path)
    root.mkdir(parents=True, exist_ok=resume)
    frozen = root / 'stage-plan.json'
    if frozen.exists():
        previous_plan = read(frozen)
        if previous_plan != plan:
            previous_inputs = {k: v for k, v in previous_plan.items() if k != 'limits'}
            current_inputs = {k: v for k, v in plan.items() if k != 'limits'}
            if previous_inputs != current_inputs:
                raise ValueError('Resume source/selection plan changed; preserve the failed attempt')
            revisions = root / 'plan-revisions'
            revisions.mkdir(exist_ok=True)
            (revisions / (sha(frozen) + '.json')).write_bytes(frozen.read_bytes())
            frozen.write_text(json.dumps(plan, indent=2))
    else:
        frozen.write_text(json.dumps(plan, indent=2))
    snapshot_file = root / 'raw-source-identities.json'
    source_identities = dict(planet=before, parquet_and_aux=snapshots)
    if snapshot_file.exists() and read(snapshot_file) != source_identities:
        raise ValueError('Raw sources changed since the original attempt')
    if not snapshot_file.exists():
        snapshot_file.write_text(json.dumps(source_identities, indent=2))
    deadline = time.monotonic() + plan['limits']['maximum_seconds']
    commands = []

    def guard():
        if time.monotonic() > deadline:
            raise TimeoutError('Matched input stage deadline exceeded')
        if shutil.disk_usage(root).free < reserve:
            raise ValueError('Stage reserve reached')
        total = 0
        for item in root.rglob('*'):
            if item.is_symlink() or item.is_junction():
                raise ValueError('Unexpected linked staging data')
            try:
                if item.is_file():
                    total += item.stat().st_size
            except FileNotFoundError:
                continue
        if total > plan['limits']['maximum_bytes']:
            raise ValueError('Matched input stage output budget exceeded')

    def native(name, arguments, outputs=()):
        work = root / 'logs' / name
        work.mkdir(parents=True, exist_ok=True)
        argv = [str(x) for x in arguments]
        entry = dict(id=name, argv=argv, reused=False)
        commands.append(entry)
        output_paths = {str(Path(p).absolute()) for p in outputs}
        inputs = {str(Path(value).absolute()): identity(value) for value in argv
                  if Path(value).is_file() and str(Path(value).absolute()) not in output_paths}
        checkpoint = work / 'completed.json'
        if checkpoint.exists():
            previous = read(checkpoint)
            if previous['argv'] == argv and previous['inputs'] == inputs and all(identity(row['path']) == row['identity'] for row in previous['outputs']):
                entry['reused'] = True
                return previous
            raise ValueError('Completed Osmium input/output changed; preserve existing work for diagnosis')
        for previous_output in outputs:
            previous_output = Path(previous_output)
            if previous_output.exists():
                previous_output.rename(work / ('failed-output-' + uuid.uuid4().hex + previous_output.suffix))
        run_owned(arguments, work, name, os.environ.copy(), guard, root)
        value = dict(argv=argv, inputs=inputs, outputs=[output_pin(p) for p in outputs])
        checkpoint.write_text(json.dumps(value, indent=2))
        return value

    result = dict(schema='bst.abt220.neutral-input-stage/v1', status='running', run_id=plan['run_id'], regions=[])
    try:
        seeds = root / 'seeds'
        seeds.mkdir(exist_ok=resume)
        extracts = []
        for region in plan['regions']:
            selected_geometry(region)
            area = (dict(polygon=dict(file_name=region['geometry_source']['path'], file_type='geojson'))
                    if 'geometry' in region else dict(bbox=region['bounds']))
            extracts.append(dict(output=region['id'] + '.osm.pbf', **area))
        config = dict(directory=str(seeds), extracts=extracts)
        config_path = root / 'extracts.json'
        serialized = json.dumps(config, indent=2)
        if not config_path.exists():
            config_path.write_text(serialized)
        elif config_path.read_text() != serialized:
            raise ValueError('Batch extraction specification changed')
        osmium = plan['osmium']['path']
        seed_paths = [seeds / (r['id'] + '.osm.pbf') for r in plan['regions']]
        native('batch-extract', [osmium, 'extract', '-c', config_path, '--strategy', 'smart', planet, '--fsync'], seed_paths)
        union_seed = seed_paths[0]
        if len(seed_paths) > 1:
            union_seed = root / 'union-seed.osm.pbf'
            native('merge-seeds', [osmium, 'merge', *seed_paths, '-o', union_seed, '--fsync'], [union_seed])
        union = root / 'reference-complete-union.osm.pbf'
        native('parent-reference-closure', closure_arguments(osmium, union_seed, planet, union), [union])
        configuration = dict(threads=plan['limits'].get('duckdb_threads',2), memory_limit=str(plan['limits']['duckdb_memory_bytes']) + 'B',
                             autoinstall_known_extensions=False, autoload_known_extensions=False, temp_directory=str(root / 'duckdb-spill'))
        with duckdb.connect(config=configuration) as con:
            con.load_extension(plan['spatial_extension'])
            con.execute('SET geometry_always_xy=true')
            stopped = threading.Event()
            failures = []
            def watch():
                while not stopped.wait(0.5):
                    try:
                        guard()
                    except BaseException as error:
                        failures.append(error)
                        con.interrupt()
                        return
            watcher = threading.Thread(target=watch, daemon=True)
            watcher.start()
            try:
                for product in ['buildings', 'landcover']:
                    files = '[' + ','.join(literal(item['path']) for item in plan[product]) + ']'
                    con.execute(f'CREATE VIEW {product}_source AS SELECT * FROM read_parquet({files},union_by_name=true)')
                types = {product: dict((r[0], r[1]) for r in con.execute('DESCRIBE ' + product + '_source').fetchall()) for product in ['buildings', 'landcover']}
                def predicate(product, region):
                    geometry = 'geometry' if types[product]['geometry'].startswith('GEOMETRY') else 'ST_GeomFromWKB(geometry)'
                    return regional_predicate(geometry, region['bounds'], region.get('geometry'),
                                              has_bbox='bbox' in types[product])

                def derive(sql, target):
                    checkpoint = target.with_name(target.name + '.completed.json')
                    if checkpoint.exists():
                        saved = read(checkpoint)
                        if saved['sql'] != sql or identity(target) != saved['identity']:
                            raise ValueError('Completed matched Parquet/FGB changed')
                        return saved['pin']
                    if target.exists():
                        target.rename(target.with_name(target.stem + '.failed-' + uuid.uuid4().hex + target.suffix))
                    con.execute(sql)
                    guard()
                    value = dict(sql=sql, identity=identity(target), pin=output_pin(target))
                    checkpoint.write_text(json.dumps(value, indent=2))
                    return value['pin']

                geometry = 'geometry' if types['landcover']['geometry'].startswith('GEOMETRY') else 'ST_GeomFromWKB(geometry)'
                union_filter = ' OR '.join('(' + predicate('landcover', r) + ')' for r in plan['regions'])
                landcover = root / 'overture_land_cover.fgb'
                lc_sql = f"COPY (SELECT subtype,cartography.min_zoom AS min_zoom,cartography.max_zoom AS max_zoom,{geometry} AS geometry FROM landcover_source WHERE ({LANDCOVER_WHERE}) AND ({union_filter})) TO {literal(landcover)} WITH (FORMAT GDAL,DRIVER 'FlatGeobuf',SRS 'EPSG:4326')"
                landcover_pin = derive(lc_sql, landcover)
                lc_receipt = dict(schema='abt.overture-landcover-extract/v1', status='complete', source='fresh-raw-parquet', product='base/land_cover',
                                  release=plan['overture_release'], upstreamCommit=plan.get('upstream_commit', '9f1f2a3e90176be19f5b8acc398a1123bb140654'),
                                  path=str(landcover), bytes=landcover_pin['bytes'], sha256=landcover_pin['sha256'], input_plan=pin(frozen), raw_inputs=plan['landcover'],
                                  predicate=LANDCOVER_WHERE, region_bounds=[r['bounds'] for r in plan['regions']], geometry_policy='Whole rows selected once by union of exact regional intersection predicates')
                if any('geometry' in region for region in plan['regions']):
                    lc_receipt['region_geometries']=[dict(id=region['id'],geometry=region.get('geometry'),
                        geometry_source=region.get('geometry_source')) for region in plan['regions']]
                Path(str(landcover) + '.source.json').write_text(json.dumps(lc_receipt, indent=2))
                for region, seed in zip(plan['regions'], seed_paths):
                    guard()
                    directory = root / region['id']
                    directory.mkdir(exist_ok=resume)
                    osm = directory / 'extract.osm.pbf'
                    core_checkpoint = native('close-' + region['id'], closure_arguments(osmium, seed, union, osm), [osm])
                    native('references-' + region['id'], [osmium, 'check-refs', '-r', osm])
                    graph = None
                    if 'geometry' in region:
                        graph = directory / 'graph.osm.pbf'
                        graph_checkpoint = native('graph-' + region['id'], [osmium, 'extract', '--polygon', region['geometry_source']['path'],
                               '--strategy', 'complete_ways', '-S', 'relations=false', osm, '-o', graph, '--fsync'], [graph])
                        native('graph-references-' + region['id'], [osmium, 'check-refs', '-r', graph])
                    w, s, e, n = region['bounds']
                    envelope = f'ST_MakeEnvelope({w},{s},{e},{n})'
                    outputs = {'landcover': landcover_pin}
                    target = directory / 'buildings.parquet'
                    building_sql = f"COPY (SELECT * FROM buildings_source WHERE {predicate('buildings', region)}) TO {literal(target)} WITH (FORMAT PARQUET)"
                    outputs['buildings'] = derive(building_sql, target)
                    sql_rows = [building_sql, lc_sql]
                    selection_receipt = directory / 'input-selection.json'
                    selection_value=dict(bounds=region['bounds'],sql=sql_rows,geometry_policy='Whole intersecting input geometries and original building attributes are preserved; no clipping or derived building properties. Shared land cover contains the union of selected AOIs, with each original row retained once.',source_release=plan['overture_release'], stage_plan=pin(frozen), raw_buildings=plan['buildings'], raw_landcover=plan['landcover'])
                    if 'geometry' in region:
                        selection_value.update(geometry=region['geometry'],geometry_source=region['geometry_source'])
                    selection_receipt.write_text(json.dumps(selection_value,indent=2))
                    manifest = dict(schema='bst.abt220.matched-regional-inputs/v1', run_id=plan['run_id'], region_id=region['id'], bounds=region['bounds'],
                                    parent_planet_receipt=receipt_pin, overture_release=plan['overture_release'], osm=checkpoint_pin(core_checkpoint['outputs'][0]),
                                    buildings=outputs['buildings'], landcover=outputs['landcover'], auxiliary=plan.get('auxiliary', []), input_selection_receipt=pin(selection_receipt))
                    if graph is not None:
                        manifest.update(graph_osm=checkpoint_pin(graph_checkpoint['outputs'][0]), geometry=region['geometry'],
                                        geometry_source=region['geometry_source'])
                    else:
                        # Legacy reference adapters compare the three-field pins exactly.
                        for field in ['osm','buildings','landcover']:
                            manifest[field]={key:manifest[field][key] for key in ['path','bytes','sha256']}
                    manifest_path = directory / 'matched-inputs.json'
                    manifest_path.write_text(json.dumps(manifest, indent=2))
                    result['regions'].append(pin(manifest_path))
            finally:
                stopped.set()
                watcher.join(timeout=5)
                if failures:
                    raise failures[0]
        if identity(planet) != before or any(identity(p) != value for p, value in snapshots.items()):
            raise ValueError('Raw matched-input source changed during preparation')
        for region in plan['regions']:
            selected_geometry(region)
        result.update(status='complete', commands=commands, parent_planet=parent_receipt['sha256'], completed_utc=datetime.now(timezone.utc).isoformat())
        (root / 'result.json').write_text(json.dumps(result, indent=2))
        print(json.dumps(result, indent=2))
        return result
    except BaseException as error:
        result.update(status='failed', error=str(error), commands=commands)
        (root / 'result.failed.json').write_text(json.dumps(result, indent=2))
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['plan', 'run'])
    parser.add_argument('spec', type=Path)
    parser.add_argument('--execute', action='store_true')
    parser.add_argument('--resume', action='store_true')
    args = parser.parse_args()
    spec = validate(read(args.spec))
    if args.action == 'plan' or not args.execute:
        print(json.dumps(dict(status='planned', run_id=spec['run_id'], regions=spec['regions'], output=spec['output']), indent=2))
    else:
        stage(spec, resume=args.resume)


if __name__ == '__main__':
    main()
