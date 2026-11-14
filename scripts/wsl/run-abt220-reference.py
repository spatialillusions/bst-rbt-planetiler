"""Execute the pinned ABT release with matched regional inputs in a bounded WSL unit.

The upstream mapping, auxiliary importers, SQL, exporters and building scripts
remain unchanged. A plan supplies local transport paths and installed tools.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import socket
import subprocess
import sys
import time

COMMIT = '9f1f2a3e90176be19f5b8acc398a1123bb140654'
SCHEMA = 'bst.abt220.reference-plan/v1'
VERIFIED = {}


def publish(path, value):
    temporary = path.with_suffix(path.suffix + '.tmp')
    temporary.write_text(json.dumps(value, indent=2) + '\n', encoding='utf-8')
    temporary.replace(path)


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def pin(path):
    return dict(path=str(path), bytes=path.stat().st_size, sha256=digest(path))


def checked(row):
    path = Path(row['path']).resolve(strict=True)
    info = path.stat()
    identity = (info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns)
    expected = (row['bytes'], row['sha256'])
    if VERIFIED.get(path) == (identity, expected):
        return path
    if not path.is_file() or info.st_size != row['bytes'] or digest(path) != row['sha256']:
        raise ValueError('Pinned file differs: ' + str(path))
    after = path.stat()
    if (after.st_dev, after.st_ino, after.st_size, after.st_mtime_ns) != identity:
        raise ValueError('Pinned file changed during verification: ' + str(path))
    VERIFIED[path] = (identity, expected)
    return path


def call(argv, log, timeout=14400):
    with log.open('wb') as stream:
        subprocess.run([str(arg) for arg in argv], stdout=stream, stderr=subprocess.STDOUT,
                       check=True, timeout=timeout)


def load_plan(path):
    plan = json.loads(path.read_text())
    if plan.get('schema') != SCHEMA or plan.get('upstream_commit') != COMMIT:
        raise ValueError('Expected the pinned ABT 2.2 reference plan')
    bounds = plan['bounds']
    if (len(bounds) != 4 or not all(isinstance(v, (int, float)) and math.isfinite(v) for v in bounds)
            or not -180 <= bounds[0] < bounds[2] <= 180
            or not -85 <= bounds[1] < bounds[3] <= 85
            or bounds[2] - bounds[0] > 5 or bounds[3] - bounds[1] > 5):
        raise ValueError('Reference bounds must cover a finite regional AOI up to five degrees')
    root = Path(plan['workspace']).absolute()
    if not str(root).startswith('/mnt/bst-abt220/') or len(root.parts) < 5:
        raise ValueError('Use the private metadata-enabled D Temp workspace mount')
    upstream = Path(plan['upstream']).resolve(strict=True)
    revision = subprocess.check_output(['git', '-C', str(upstream), 'rev-parse', 'HEAD'], text=True).strip()
    if revision != COMMIT:
        raise ValueError('Upstream revision differs')
    subprocess.run(['git', '-C', str(upstream), 'diff', 'HEAD', '--exit-code'], check=True, capture_output=True)
    cache = root / 'unused-bytecode-cache'
    if cache.exists() and any(cache.iterdir()):
        raise ValueError('Private source-only bytecode namespace must be empty')
    sys.dont_write_bytecode = True
    sys.pycache_prefix = str(cache)
    os.environ.update(PYTHONDONTWRITEBYTECODE='1', PYTHONPYCACHEPREFIX=str(cache))
    sys.path.insert(0, str(upstream / 'abtv2-tools'))
    from abt.schema import DataSchema
    schema = DataSchema(base_schema_dir=upstream / 'rbt-schema')
    if len(schema.export_layers) != 62:
        raise ValueError('Expected the 62 SQL exports plus the separate building export')
    return plan, root, upstream, schema


def dependencies(plan):
    required = ['imposm', 'tippecanoe', 'tile-join', 'duckdb', 'ogr2ogr']
    rows = {}
    for name in required:
        selected = plan['tools'][name]
        rows[name] = dict(path=str(checked(selected)), bytes=selected['bytes'], sha256=selected['sha256'])
    directories = list(dict.fromkeys(str(Path(row['path']).parent) for row in rows.values()))
    os.environ['PATH'] = ':'.join(directories + ['/usr/lib/postgresql/18/bin', '/usr/bin', '/bin'])
    return rows


def auxiliary_layers(plan, schema):
    from abt.aux_data_model import AuxDataLayer
    configured = {row['config']: row for row in plan['auxiliary']}
    needed = set()
    created = set()
    import re
    for sql in schema.carto_sql_layers:
        text = sql.read_text()
        needed.update(name.lower() for name in re.findall(r'aux_data\.([a-zA-Z0-9_]+)', text))
        created.update(name.lower() for name in re.findall(
            r'CREATE\s+(?:UNLOGGED\s+)?TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?aux_data\.([a-zA-Z0-9_]+)', text, re.I))
    needed.difference_update(created)
    result = []
    supplied = set()
    for config in sorted(schema.aux_files):
        data = json.loads(config.read_text())
        names = {row.layer_name.lower() for row in AuxDataLayer.from_dict(data).aux_load}
        if not names.intersection(needed):
            continue
        row = configured.get(config.name)
        if row is None:
            raise ValueError('Missing auxiliary transport for ' + config.name)
        source = checked(row)
        transport = row.get('transport', {})
        if set(transport) - {'type', 'zipped'}:
            raise ValueError('Transport overrides may only describe file format and archive wrapping')
        if config.name == 'overture_land_cover.json' and any(
                row[key] != plan['landcover'][key] for key in ('path', 'bytes', 'sha256')):
            raise ValueError('Reference landcover must use the matched neutral file')
        data.pop('url', None)
        data['local_path'] = str(source)
        data.update(transport)
        result.append((config, row, AuxDataLayer.from_dict(data)))
        supplied.update(names)
    if needed - supplied:
        raise ValueError('Unbound SQL auxiliary tables: ' + ','.join(sorted(needed - supplied)))
    return result


def preflight(path):
    plan, root, upstream, schema = load_plan(path)
    tools = dependencies(plan)
    for name in ['osm', 'buildings', 'landcover']:
        checked(plan[name])
    for name in ('matched_inputs', 'input_selection_receipt', 'parent_planet_receipt'):
        if plan.get(name):
            checked(plan[name])
    if plan.get('matched_inputs'):
        matched = json.loads(Path(plan['matched_inputs']['path']).read_text())
        if (matched.get('schema') != 'bst.abt220.matched-regional-inputs/v1'
                or matched['bounds'] != plan['bounds']
                or matched['overture_release'] != plan['overture_release']
                or any(matched[name][key] != plan[name][key]
                       for name in ('osm', 'buildings', 'landcover') for key in ('bytes', 'sha256'))):
            raise ValueError('Reference sources differ from matched regional selection')
    layers = auxiliary_layers(plan, schema)
    paths = subprocess.check_output(['git', '-C', str(upstream), 'ls-files', '-z']).decode().split('\0')
    source_files = [pin(upstream / name) for name in paths if name]
    return dict(status='ready', upstream_commit=COMMIT, tools=tools, upstream_files=source_files,
                sql_exports=len(schema.export_layers), building_export='building_polygon',
                auxiliary=[dict(config=config.name, source=row) for config, row, layer in layers],
                workspace=str(root), runner=pin(Path(__file__).resolve()), plan=pin(path.resolve()),
                auxiliary_context='Full static/NGA/LC context; huge OSM ocean/ice clipped before SQL',
                export_selection='Official OGR export with EPSG:4326 AOI filter and clipping after cartographic SQL')


def resume_cartography(plan, root, schema):
    reference=plan.get('cartography_resume')
    if reference is None:
        return None
    value=json.loads(checked(reference).read_text())
    if value.get('schema')!='bst.abt220.closed-database-cartography/v1':
        raise ValueError('Explicit closed database cartography checkpoint required')
    original=json.loads(checked(value['plan']).read_text())
    selected=dict(plan);selected.pop('cartography_resume')
    if selected!=original:
        raise ValueError('Database recovery must preserve every original input and upstream binding')
    result=json.loads(checked(value['result']).read_text())
    closure=json.loads(checked(value['unit_result']).read_text())
    if result.get('database_stopped') is not True or closure.get('cgroup_closed') is not True:
        raise ValueError('Original private database and unit must be closed')
    database=root/'database'
    if (database/'postmaster.pid').exists():
        raise ValueError('Original database is still running')
    control=checked(value['control'])
    files=[dict(path=str(p.relative_to(database)),bytes=p.stat().st_size,mtime_ns=p.stat().st_mtime_ns)
           for p in sorted(database.rglob('*')) if p.is_file()]
    # Windows and Linux order uppercase PostgreSQL filenames differently.
    if {row['path']:row for row in files}!={row['path']:row for row in value['database_files']}:
        raise ValueError('Closed database file identities changed')
    runs=result['cartographic_sql']
    names=[p.name for p in sorted(schema.carto_sql_layers)]
    complete=len(runs)==len(names) and all(r['status']=='SUCCESS' for r in runs)
    failed_prefix=bool(runs) and runs[-1]['status']=='FAILED' and all(r['status']=='SUCCESS' for r in runs[:-1])
    if (not (complete or failed_prefix) or len(runs)>len(names)
            or [r['script'] for r in runs]!=names[:len(runs)] or (result['layers'] and not complete)):
        raise ValueError('Only a contiguous completed import/cartography prefix may resume')
    exports=sorted(schema.export_layers)
    if len(result['layers'])>len(exports):
        raise ValueError('Building/bundler recovery requires a separate checkpoint')
    for row,config in zip(result['layers'],exports):
        if row['configuration']!=pin(config) or row['layer']!=json.loads(config.read_text())['layer_id']:
            raise ValueError('Completed export prefix differs from pinned upstream configurations')
        if row['status']=='empty' and row['features']==0:
            continue
        if row['status']!='exported' or row['features']<=0:
            raise ValueError('Completed export state is invalid')
        checked(row['archive']);checked(row['flatgeobuf'])
    # The owned database control file is validated before restart and then mutable.
    VERIFIED.pop(control,None)
    return runs if complete else runs[:-1]


def flatgeobuf_json_record(line):
    feature=json.loads(line)
    if feature.get('type')!='Feature' or not isinstance(feature.get('properties'),dict):
        raise ValueError('Expected a GDAL GeoJSON feature with properties')
    properties=feature['properties']
    omitted=sum(value is None for value in properties.values())
    # The original Tippecanoe FGB reader omits unset properties. Explicit JSON
    # null would instead be coerced by -T to numeric zero or the string "null".
    feature['properties']={key:value for key,value in properties.items() if value is not None}
    # FGB has no MVT feature-ID channel. OGR's synthetic row FID must not become
    # a GeoJSON feature ID and change the original Tippecanoe output IDs.
    feature.pop('id',None)
    return (json.dumps(feature,ensure_ascii=False,separators=(',',':'),allow_nan=False)+'\n').encode('utf-8'),omitted


def completed_building_export(plan):
    reference=plan.get('cartography_resume')
    if reference is None:
        return None
    checkpoint=json.loads(checked(reference).read_text())
    output=checkpoint.get('building_export')
    if output is None:
        return None
    prior=json.loads(checked(checkpoint['completed_reference_result']).read_text())
    if (checkpoint.get('reexport_existing_reference')is not True or prior.get('status')!='passed'
            or prior.get('error') or prior.get('database_stopped')is not True
            or len(prior.get('layers',[]))!=63
            or prior['layers'][-1]!=dict(layer='building_polygon',status='exported',output=output)):
        raise ValueError('Building reuse requires the complete accepted original reference')
    closure=json.loads(checked(checkpoint['unit_result']).read_text())
    if closure.get('status')!='passed' or closure.get('cgroup_closed')is not True:
        raise ValueError('Completed building reference unit must be closed and passed')
    return checked(output)


def json_sequence_transport(source, target, log):
    """Preserve mixed FGB geometry through the installed Tippecanoe JSON reader."""
    before=source.stat()
    identity=(before.st_dev,before.st_ino,before.st_size,before.st_mtime_ns)
    target.parent.mkdir(parents=True,exist_ok=True)
    digest=hashlib.sha256();length=0;records=0;omitted_null_fields=0
    command=['ogr2ogr','-f','GeoJSONSeq','-lco','RS=NO','-lco','COORDINATE_PRECISION=17',
             '-lco','SIGNIFICANT_FIGURES=17','-preserve_fid','/vsistdout/',str(source)]
    with log.open('wb') as errors,target.open('xb') as output:
        process=subprocess.Popen(command,stdout=subprocess.PIPE,stderr=errors)
        try:
            for line in process.stdout:
                block,omitted=flatgeobuf_json_record(line)
                output.write(block);digest.update(block);length+=len(block)
                records+=1;omitted_null_fields+=omitted
            if process.wait()!=0:
                raise RuntimeError('Mixed-geometry JSON-sequence transport failed')
            output.flush();os.fsync(output.fileno())
        finally:
            if process.poll() is None:
                process.kill();process.wait()
            process.stdout.close()
    after=source.stat()
    if identity!=(after.st_dev,after.st_ino,after.st_size,after.st_mtime_ns) or not length:
        raise ValueError('Mixed-geometry source changed or conversion is empty')
    return dict(path=str(target),bytes=length,sha256=digest.hexdigest(),
                format='GeoJSONSeq',coordinate_precision=17,significant_figures=17,
                source_feature_order_preserved=True,command=command,records=records,
                tile_feature_ids='unset-as-original-tippecanoe-flatgeobuf-reader',
                null_property_semantics='omitted-as-original-tippecanoe-flatgeobuf-reader',
                omitted_null_fields=omitted_null_fields)


def reference_tile_layer(base,transports):
    class ReferenceTileLayer(base):
        @classmethod
        def from_dict(cls,*args,**kwargs):
            # Upstream's factory explicitly constructs TileLayer, so restore
            # the adapter type while preserving each original validated field.
            original=base.from_dict(*args,**kwargs)
            return cls(**{name:getattr(original,name) for name in base.model_fields})

        def tippecanoe_cmd_for(self,output):
            command=super().tippecanoe_cmd_for(output)
            source=str(self.ogr_export_filename)
            replacement=transports.get(source)
            return [replacement['path'] if arg==source and replacement else arg for arg in command]
    return ReferenceTileLayer


def finalize_reference(plan,root,readiness):
    reference=plan['finalize_reference']
    value=json.loads(checked(reference).read_text())
    if value.get('schema')!='bst.abt220.closed-reference-finalization/v1':
        raise ValueError('Explicit closed reference finalization checkpoint required')
    original=json.loads(checked(value['plan']).read_text())
    selected=dict(plan);selected.pop('finalize_reference')
    if selected!=original:
        raise ValueError('Finalization must preserve every original reference input')
    result=json.loads(checked(value['result']).read_text())
    unit=json.loads(checked(value['unit_result']).read_text())
    if Path(value['mutable_control_path']).parts[-3:]!=('database','global','pg_control'):
        raise ValueError('Only the owned PostgreSQL control file classification may be corrected')
    expected="ValueError('Pinned source changed during reference execution: "+value['mutable_control_path']+"')"
    if (result.get('status')!='passed' or result.get('error')!=expected
            or result.get('database_stopped') is not True or unit.get('cgroup_closed') is not True or unit.get('status')!='failed'
            or (root/'database/postmaster.pid').exists() or len(result['layers'])!=63
            or len(result['cartographic_sql'])!=36
            or any(row['status']!='SUCCESS' for row in result['cartographic_sql'])):
        raise ValueError('Completed reference and exact owned-control classification failure required')
    if result['readiness']['upstream_files']!=readiness['upstream_files']:
        raise ValueError('Original upstream numerical source changed')
    checked(result['output'])
    for source,(identity,expected_digest) in VERIFIED.items():
        info=source.stat()
        if (info.st_dev,info.st_ino,info.st_size,info.st_mtime_ns)!=identity:
            raise ValueError('Pinned source changed during reference finalization: '+str(source))
    result.pop('error')
    result.update(readiness=readiness,finalization_checkpoint=reference,
        finalization_numerical_work_executed=False,numerical_completed_utc=result['completed_utc'],
        completed_utc=datetime.now(timezone.utc).isoformat())
    publish(root/'result.json',result)


def execute(path):
    if sys.platform != 'linux' or os.getuid() == 0:
        raise ValueError('Run under the ordinary WSL user')
    import pwd
    # This independently checks the actual kernel bounds established by the unit wrapper.
    sys.path.insert(0, str(Path(__file__).parent))
    from importlib.util import spec_from_file_location, module_from_spec
    spec = spec_from_file_location('reference_unit', Path(__file__).with_name('run-reference-unit.py'))
    unit = module_from_spec(spec)
    spec.loader.exec_module(unit)
    group, limits = unit.group_state()
    if not os.environ.get('INVOCATION_ID'):
        raise ValueError('A supervised systemd invocation is required')
    readiness = preflight(path)
    plan, root, upstream, schema = load_plan(path)
    unit.workspace(root.parent)
    if root.parent.resolve(strict=True) != root.parent:
        raise ValueError('Workspace ancestors may not redirect through symlinks')
    if plan.get('finalize_reference'):
        finalize_reference(plan,root,readiness)
        return
    resumed=resume_cartography(plan,root,schema)
    if root.exists() and resumed is None:
        raise ValueError('Reference execution requires a fresh workspace')
    if shutil.disk_usage(root.parent).free < plan.get('reserve_free_bytes', 700 * 1024**3):
        raise ValueError('D free-space reserve would be violated')
    root.mkdir(mode=0o700,exist_ok=resumed is not None)
    from abt.schema import ProcessingDirectorySchema
    from abt.osm_data_model import ImposmManagement, ImposmMappingFile, load_imposm_base
    from abt.importer.importer import ImportImposm, Importer
    from abt.utils.pg_config import PGConfig
    from abt.carto_processing_model import CartoProcessingModel
    from abt.export.tile_layer_model import TileLayer
    from abt.export.exporter import export_layer, export_to_fgb
    from abt.export.bundler import export_bundled
    from abt.export.bundler_model import Bundler
    from abt.cli_funcs.bundler import _load_metadata
    from abt.utils.run_reporter import RunReporter
    import yaml
    from osgeo import ogr
    from abt.export.mbtiles_metadata import is_complete_tileset
    transports={}
    ReferenceTileLayer=reference_tile_layer(TileLayer,transports)
    directories = ProcessingDirectorySchema.init_working_directories(root / 'processing')
    os.environ.update(TMPDIR=str(directories.tmp_dir), TEMP=str(directories.tmp_dir),
                      TMP=str(directories.tmp_dir), OGR_SQLITE_CACHE='64', GOMAXPROCS='2',
                      GOMEMLIMIT='512MiB', TIPPECANOE_MAX_THREADS='2', SHARD_THREADS='2',
                      SHARD_MEM='1GB', SHARD_TMP=str(directories.tmp_dir / 'duckdb'),
                      TARGET_SRS='4326', CLEAN_PARTS='false', PYTHON=sys.executable,
                      PGHOST='127.0.0.1', PGOPTIONS='-c abt.dissolve_shards=2 -c abt.parallel_workers_per_gather=1')
    database = root / 'database'
    pg_bin = Path('/usr/lib/postgresql/18/bin')
    with socket.socket() as probe:
        probe.bind(('127.0.0.1', 0))
        port = probe.getsockname()[1]
    os.environ['PGPORT'] = str(port)
    os.environ['PGUSER'] = pwd.getpwuid(os.getuid()).pw_name
    os.environ['PGDATABASE'] = 'postgres'
    result = dict(schema='bst.abt220.reference-result/v1', status='failed', readiness=readiness,
                  started_utc=datetime.now(timezone.utc).isoformat(), cgroup=str(group), limits=limits,
                  layers=[], cartographic_sql=[])
    if resumed is not None:
        result['same_run_database_resume']=plan['cartography_resume']
    started = False
    clock = time.monotonic()
    try:
        if resumed is None:
            call([pg_bin / 'initdb', '-D', database, '--no-locale', '--encoding=UTF8',
                  '--auth-local=reject', '--auth-host=trust'], root / 'initdb.log', 120)
        options = (f"-h 127.0.0.1 -p {port} -c unix_socket_directories='' -c shared_buffers=256MB "
                   '-c work_mem=64MB -c maintenance_work_mem=256MB -c max_connections=128 '
                   '-c max_parallel_workers=2 -c max_parallel_workers_per_gather=1 -c jit=off')
        call([pg_bin / 'pg_ctl', '-D', database, '-l', root / 'postgres.log', '-o', options,
              '-w', '-t', '30', 'start'], root / 'postgres-start.log', 40)
        started = True
        pg = PGConfig(host='127.0.0.1', port=port, user=os.environ['PGUSER'], password='',
                      database='postgres', log_path=directories.carto_log_dir)
        with pg.conn as connection:
            with connection.cursor() as cursor:
                execution=yaml.safe_load((upstream/'rbt-schema/carto_sql/execution_plan.yml').read_text())
                extensions=['postgis','hstore',*execution.get('extensions',[])]
                for extension in dict.fromkeys(extensions):
                    if not extension.replace('_','').isalnum():
                        raise ValueError('Portable upstream extension identifier required')
                    cursor.execute('CREATE EXTENSION IF NOT EXISTS '+extension)
                cursor.execute('SELECT version(), PostGIS_Full_Version()')
                result['database_versions'] = list(cursor.fetchone())
        if resumed is None:
            mapping = ImposmManagement(mapping_files=[ImposmMappingFile.from_yaml(p) for p in schema.imposm_mapping_files],
                                       base=load_imposm_base(schema.imposm_base_file))
            mapping_path = directories.osm_dir / 'mapping.yaml'
            mapping_path.write_text(yaml.safe_dump(mapping.combined_mapping))
            Importer(importer=ImportImposm(mapping=mapping_path, pbf=Path(plan['osm']['path']),
                                          pg_uri=pg.pguri, pg_schema='osm', cache_directory=directories.osm_dir / 'cache'),
                     layer='matched-osm', log_dir=directories.import_log_dir).import_to_pg()
            pg.reset_aux_schema()
            for config, row, layer in auxiliary_layers(plan, schema):
                extractor = layer.init_extraction(directories.aux_download_dir)
                if extractor is not None:
                    extractor.extract()
                clip = tuple(plan['bounds']) if config.name in ('osm_ocean.json', 'osm_icesheet.json') else None
                for importer in layer.init_importer(directories.aux_download_dir, directories.import_log_dir,
                                                    pg.conn_str, bbox=clip):
                    importer.import_to_pg()
        completed_sql=resumed or []
        remaining_sql=sorted(schema.carto_sql_layers)[len(completed_sql):]
        cartography = CartoProcessingModel(sql_files=remaining_sql, pg_config=pg,
                                           log_dir=directories.carto_log_dir, concurrency=1)
        try:
            cartography.process_sql()
        finally:
            result['cartographic_sql'] = completed_sql+[row.model_dump(mode='json') for row in cartography.script_runs]
            publish(root / 'result.json', result)
        reporter = RunReporter(run_id=directories.run_id, command='matched ABT 2.2 reference')
        exported = []
        for config in sorted(schema.export_layers):
            layer = ReferenceTileLayer.from_file(config, 13, pg, directories.flatgeobuf_dir,
                                        directories.mbtiles_dir, directories.tmp_dir, directories.log_dir)
            if not layer.does_table_exist(pg):
                raise ValueError('Upstream export table is missing: ' + layer.layer_id)
            with pg.conn as connection:
                with connection.cursor() as cursor:
                    cursor.execute('SELECT count(*) FROM (' + layer.ogr_sql + ') selected WHERE '
                                   'ST_Intersects(geometry, ST_Transform(ST_MakeEnvelope(%s,%s,%s,%s,4326),ST_SRID(geometry)))',
                                   tuple(plan['bounds']))
                    count = cursor.fetchone()[0]
                    export_bounds=None
                    source_srid=None
                    if count:
                        cursor.execute('SELECT ST_SRID(geometry) FROM ('+layer.ogr_sql+') selected LIMIT 1')
                        source_srid=cursor.fetchone()[0]
                        if not isinstance(source_srid,int) or source_srid<=0:
                            raise ValueError('Export geometry requires an explicit source SRID')
                        cursor.execute('SELECT ST_XMin(box),ST_YMin(box),ST_XMax(box),ST_YMax(box) FROM '
                            '(SELECT ST_Transform(ST_MakeEnvelope(%s,%s,%s,%s,4326),%s) box) bounds',
                            (*plan['bounds'],source_srid))
                        export_bounds=list(cursor.fetchone())
            original_flags = layer.ogr_export_options.additional_flags or ''
            layer.ogr_export_options.additional_flags = (original_flags + (' -spat '+ ' '.join(map(str,export_bounds))+' -clipsrc spat_extent' if count else ''))
            row = dict(layer=layer.layer_id, features=count, configuration=pin(config), status='empty',
                       export_geometry_srid=source_srid,export_bounds=export_bounds)
            if count:
                export_to_fgb(layer)
                data=ogr.Open(str(layer.ogr_export_filename))
                if data is None:
                    raise ValueError('Original exported FlatGeobuf is unavailable')
                mixed=data.GetLayer(0).GetGeomType()==ogr.wkbUnknown
                data=None
                if mixed and not is_complete_tileset(layer.mbtiles_export_filename):
                    import uuid
                    target=directories.tmp_dir/'json-sequence'/layer.layer_id/(str(uuid.uuid4())+'.geojsonseq')
                    transport=json_sequence_transport(layer.ogr_export_filename,target,
                        root/(layer.layer_id+'-geometry-transport.log'))
                    transports[str(layer.ogr_export_filename)]=transport
                    row['geometry_transport']=transport
                export_layer(layer, reporter)
                if reporter.overall_status != 'SUCCESS':
                    raise RuntimeError('Upstream export failed: ' + layer.layer_id)
                exported.append(layer)
                row['status'] = 'exported'
                row['archive']=pin(layer.mbtiles_export_filename)
                row['flatgeobuf']=pin(layer.ogr_export_filename)
            result['layers'].append(row)
            publish(root / 'result.json', result)
        building_tiles=completed_building_export(plan)
        if building_tiles is None:
            buildings = root / 'buildings'
            (buildings / 'parts').mkdir(parents=True)
            scripts = upstream / 'rbt-schema/scripts/overture'
            call(['bash', scripts / 'shard.sh', buildings / 'parts', plan['buildings']['path']], root / 'building-shard.log')
            call(['bash', scripts / 'tile.sh', buildings, '3857'], root / 'building-tile.log')
            building_tiles = buildings / 'building_polygon_3857.mbtiles'
        if not building_tiles.is_file():
            raise ValueError('Official building exporter produced no archive')
        result['layers'].append(dict(layer='building_polygon', status='exported', output=pin(building_tiles)))
        metadata = {**_load_metadata(schema.base_schema_dir), 'version': plan.get('data_version', '2026-11-14.0')}
        export_bundled(Bundler(bundled_dir=directories.bundled_dir, package_name='reference.mbtiles',
                              tile_layers=exported, additional_mbtiles=[building_tiles], metadata=metadata))
        result.update(status='passed', output=pin(directories.bundled_dir / 'reference.mbtiles'))
        source_files = readiness['upstream_files']
        if any(pin(Path(row['path'])) != row for row in source_files):
            raise ValueError('Upstream source changed during reference execution')
        for source, (identity, expected) in VERIFIED.items():
            info = source.stat()
            if (info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns) != identity:
                raise ValueError('Pinned source changed during reference execution: ' + str(source))
    except BaseException as error:
        result.update(status='failed',error=repr(error))
        raise
    finally:
        if started or (database / 'postmaster.pid').exists():
            try:
                stop = subprocess.run([str(pg_bin / 'pg_ctl'), '-D', str(database), '-m', 'fast', '-w', '-t', '30', 'stop'],
                                      capture_output=True, text=True, timeout=40)
                (root / 'postgres-stop.log').write_text(stop.stdout + stop.stderr)
                result['database_stopped'] = stop.returncode == 0 and not (database / 'postmaster.pid').exists()
            except BaseException as error:
                result.update(database_stopped=False, stop_error=repr(error))
            if not result['database_stopped']:
                result['status'] = 'failed'
        result.update(seconds=time.monotonic() - clock, completed_utc=datetime.now(timezone.utc).isoformat())
        publish(root / 'result.json', result)
    if result['status'] != 'passed':
        raise RuntimeError('Reference failed terminal closure')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['preflight', 'run'])
    parser.add_argument('plan', type=Path)
    parser.add_argument('--execute', action='store_true')
    args = parser.parse_args()
    if args.action == 'run' and args.execute:
        execute(args.plan)
    else:
        print(json.dumps(preflight(args.plan), indent=2))


if __name__ == '__main__':
    main()
