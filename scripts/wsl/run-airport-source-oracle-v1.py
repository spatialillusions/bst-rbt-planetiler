"""Run a tiny frozen ABT-generated Imposm import in a private Linux database.

Optional land-cover/park modes execute unchanged original SQL, selected-layer OGR /
Tippecanoe export and bundling. No complete ABT orchestrator or auxiliary
ingestion is claimed. Every invocation needs a fresh work path.
"""
import argparse
from contextlib import closing
import hashlib
import importlib.util
import json
import os
import pwd
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
from urllib.parse import urlencode

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'scripts'))
from lib.owned_process import run, now
from lib.oracle_resources import REGIONAL, require_regional_cgroup, cgroup_snapshot

spec = importlib.util.spec_from_file_location('oracle_staging', ROOT / 'scripts/stage-abt-oracle.py')
staging = importlib.util.module_from_spec(spec)
spec.loader.exec_module(staging)


def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def write(path, value):
    path.write_text(json.dumps(value, indent=2) + '\n', encoding='utf-8')


def git_identity(path, expected):
    revision = subprocess.check_output(['git', '-C', str(path), 'rev-parse', 'HEAD'], text=True).strip()
    if revision != expected:
        raise ValueError('Upstream checkout differs from frozen manifest: ' + str(path))
    for flags in [[], ['--cached']]:
        subprocess.run(['git', '-C', str(path), 'diff', *flags, '--exit-code'], check=True, capture_output=True)
    return revision


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--runtime', type=Path, required=True)
    parser.add_argument('--staged', type=Path, required=True)
    parser.add_argument('--work-directory', type=Path, required=True)
    parser.add_argument('--manifest', type=Path, default=ROOT / 'config/abt-oracle-fixtures.json')
    parser.add_argument('--case', default='landcover-duplicate-edges')
    parser.add_argument('--workers', type=int, default=2)
    parser.add_argument('--target-table',choices=['landcover_polygon','water_polygon','park_polygon','aeroway_polygon'],default='landcover_polygon',
                        help='Mapped polygon table for independently captured target relation geometry')
    parser.add_argument('--cartographic-sql', choices=['none', 'landcover', 'parks'], default='none')
    parser.add_argument('--export-runtime', type=Path, help='Optional verified original export-tools runtime; requires selected cartographic SQL')
    parser.add_argument('--export-layers', default='landcover_polygon,landcover_label')
    parser.add_argument('--bundle', action='store_true', help='Run original bundling after selected-layer export')
    parser.add_argument('--capture-landcover-cascade', action='store_true', help='Also capture read-only original source-cascade component expectations')
    parser.add_argument('--resource-tier',choices=['tiny','regional'],default='tiny')
    args = parser.parse_args()
    if sys.platform != 'linux' or os.getuid() == 0:
        raise ValueError('Run as the ordinary WSL Linux user, not root')
    if not 1 <= args.workers <= 4:
        raise ValueError('Tiny oracle supports one to four Imposm workers')
    aggregate=None
    if args.resource_tier=='regional':
        if args.cartographic_sql!='landcover' or not args.export_runtime or not args.bundle or args.capture_landcover_cascade or set(args.export_layers.split(','))!={'landcover_polygon','landcover_label'}:
            raise ValueError('Regional tier requires complete land-cover SQL/export/bundle and bounded summaries, without detailed cascade capture')
        aggregate=require_regional_cgroup()
    limits=REGIONAL if aggregate else {'inputBytes':16*1024**2,'seconds':600,'workBytes':2*1024**3,'reserveFreeBytes':10*1024**3}
    manifest_path = args.manifest.resolve()
    verification = staging.verify(manifest_path, args.case, args.staged.resolve())
    _, manifest, case = staging.load_case(manifest_path, args.case)
    targets = case['comparison']['relationIds']
    raw = args.staged.resolve() / case['inputs'][0]['staged']
    if raw.stat().st_size > limits['inputBytes']:
        raise ValueError('Tiny import input exceeds 16 MiB')
    if not aggregate and args.cartographic_sql != 'none' and raw.stat().st_size > 256 * 1024:
        raise ValueError('Initial cartographic SQL control supports at most 256 KiB of frozen PBF')
    if args.bundle and not args.export_runtime:
        raise ValueError('Original bundling requires a verified export runtime')
    if args.capture_landcover_cascade and args.cartographic_sql != 'landcover':
        raise ValueError('Cascade component requires actual land-cover SQL first')
    runtime = args.runtime.resolve()
    abt = runtime / ('abt-' + manifest['upstream']['abtCommit'])
    imposm_source = runtime / ('imposm3-' + manifest['upstream']['imposmCommit'])
    git_identity(abt, manifest['upstream']['abtCommit'])
    git_identity(imposm_source, manifest['upstream']['imposmCommit'])
    export_pins = {}
    export_receipt = None
    export_sources = []
    cascade_helper = ROOT / 'scripts/wsl/landcover-cascade-oracle.py'
    cascade_helper_sha = sha(cascade_helper) if args.capture_landcover_cascade else None
    summary_helper=ROOT/'scripts/wsl/landcover-row-summary.py'
    summary_helper_sha=sha(summary_helper) if aggregate else None
    if args.export_runtime:
        if args.cartographic_sql not in ['landcover','parks']:
            raise ValueError('Original export requires actual selected cartographic SQL first')
        selected_layers = args.export_layers.split(',')
        allowed_layers={'park_polygon'} if args.cartographic_sql=='parks' else {'landcover_polygon','landcover_label'}
        if not selected_layers or len(set(selected_layers)) != len(selected_layers) or set(selected_layers) - allowed_layers:
            raise ValueError('Select distinct existing export layers for the requested SQL scope')
        export_runtime = args.export_runtime.resolve()
        export_receipt = json.loads((export_runtime / 'build.json').read_text())
        lock = ROOT / 'config/abt-export-tools.json'
        if export_receipt['status'] != 'pinned-export-tools-built' or export_receipt['lockSha256'] != sha(lock):
            raise ValueError('Export runtime does not match its pinned build lock')
        git_identity(export_runtime / 'source', export_receipt['sourceRevision'])
        expected_revision = json.loads(lock.read_text())['tippecanoeCommit']
        if export_receipt['sourceRevision'] != expected_revision:
            raise ValueError('Export runtime has a different source revision')
        export_pins = {str(lock): sha(lock), str(ROOT / 'scripts/wsl/export-landcover-oracle.py'): sha(ROOT / 'scripts/wsl/export-landcover-oracle.py')}
        for item in export_receipt['tools'] + export_receipt['linkedLibraries']:
            path = Path(item['path'])
            if sha(path) != item['sha256']:
                raise ValueError('Export executable or linked library changed: ' + str(path))
            export_pins[str(path)] = item['sha256']
        export_sources = [{'path': str(p.relative_to(abt)), 'sha256': sha(p)} for p in
                          [abt / 'rbt-schema/export' / (name + '.json') for name in selected_layers]]
        if args.bundle:
            export_sources.append({'path': 'rbt-schema/tile-metadata/metadata.py', 'sha256': sha(abt / 'rbt-schema/tile-metadata/metadata.py')})
    binary = runtime.parent / 'bin/imposm'
    binary_details = subprocess.check_output(['go', 'version', '-m', str(binary)], text=True)
    if 'vcs.revision=' + manifest['upstream']['imposmCommit'] not in binary_details:
        raise ValueError('Binary build metadata does not identify the selected Imposm revision')
    work = args.work_directory.resolve()
    allowed = (Path.home() / 'rbt-oracle/runs').resolve()
    if not work.is_relative_to(allowed) or work == allowed or work.exists() or str(work).startswith('/mnt/') or not re.fullmatch(r'/[A-Za-z0-9_./-]+', str(work)):
        raise ValueError('Use a fresh directory under ~/rbt-oracle/runs on the Linux filesystem')
    work.parent.mkdir(parents=True, exist_ok=True)
    if subprocess.check_output(['stat', '-f', '-c', '%T', str(work.parent)], text=True).strip() != 'ext2/ext3':
        raise ValueError('Private database requires the Linux ext4 filesystem')
    work.mkdir(mode=0o700)
    os.chmod(work, 0o700)
    socket = work / 'socket'
    if len(str(socket).encode()) > 90:
        raise ValueError('Private PostgreSQL socket path is too long')
    socket.mkdir(mode=0o700)
    data = work / 'database'
    pg = Path('/usr/lib/postgresql/18/bin')
    receipt = work / 'execution.json'
    report = {'formatVersion': 1, 'status': 'running', 'startedUtc': now(), 'parityAccepted': False,
              'scope': 'original-abt-imposm-import', 'fullAbtExecuted': False, 'tileExportExecuted': False,
              'bundleExecuted': False,
              'cascadeComponentHelperSha256': cascade_helper_sha,
              'cartographicSql': args.cartographic_sql, 'cartographicSqlExecuted': False,
              'runnerSha256': sha(Path(__file__)),
              'resourceTier':args.resource_tier,'resourceLimits':limits,'aggregateResourceProof':aggregate,
              'resourceHelperSha256':sha(ROOT/'scripts/lib/oracle_resources.py'),
              'rowSummaryHelperSha256':summary_helper_sha,
              'exportRuntime': str(args.export_runtime) if args.export_runtime else None,
              'exportRuntimeBuild': export_receipt, 'exportPins': export_pins,
              'exportLayerSources': export_sources,
              'inputVerification': verification, 'inputSha256': sha(raw), 'inputBytes': raw.stat().st_size,
              'targetRelationIds': targets,
              'targetTable':args.target_table,
              'upstream': manifest['upstream'], 'imposmBinarySha256': sha(binary),
              'imposmBuildMetadata': binary_details, 'stages': [], 'privateDatabaseStopped': False}
    write(receipt, report)
    started = time.monotonic()
    environment = os.environ.copy()
    environment.update(GOMAXPROCS=str(args.workers), GOMEMLIMIT='512MiB', AWS_EC2_METADATA_DISABLED='true')
    # Original land-cover dblink supplies dbname/port but no host. The private
    # server must inherit this socket so its dblink workers cannot reach another cluster.
    environment['PGHOST'] = str(socket)
    # Imposm's writer concurrency follows GOMAXPROCS; never inherit the host CPU count.
    environment['PATH'] = str(binary.parent) + os.pathsep + environment['PATH']
    if args.export_runtime:
        environment['PATH'] = str(args.export_runtime.resolve() / 'bin') + os.pathsep + environment['PATH']
        environment['TIPPECANOE_MAX_THREADS'] = str(args.workers)

    last_capacity_check=[0.0]
    def guard():
        elapsed=time.monotonic()
        if elapsed - started > limits['seconds']:
            raise RuntimeError('Oracle exceeded its tier wall-clock budget')
        if elapsed-last_capacity_check[0]<1:return
        last_capacity_check[0]=elapsed
        if shutil.disk_usage(work).free < limits['reserveFreeBytes']:
            raise RuntimeError('Oracle reached its tier free-space reserve')
        size=0
        for path in work.rglob('*'):
            try:
                if path.is_file():size+=path.stat().st_size
            except FileNotFoundError:pass
        if size>limits['workBytes']:raise RuntimeError('Oracle exceeded its tier work budget')

    def stage(name, command):
        directory = work / 'stages' / name
        directory.mkdir(parents=True)
        run(command, directory, name, environment, guard, work)
        state = json.loads((directory / 'native-run.json').read_text())
        report['stages'].append(state)
        write(receipt, report)

    try:
        guard()
        os.environ['AWS_EC2_METADATA_DISABLED'] = 'true'
        sys.path.insert(0, str(abt / 'abtv2-tools'))
        import yaml
        from abt.osm_data_model import ImposmMappingFile, ImposmManagement, load_imposm_base
        from abt.importer.importer import ImportImposm
        mapping_root = abt / 'rbt-schema/import'
        mappings = sorted((mapping_root / 'osm').glob('*.yml'))
        manager = ImposmManagement(mapping_files=[ImposmMappingFile.from_yaml(p) for p in mappings],
                                   base=load_imposm_base(mapping_root / 'imposm_base.yml'))
        mapping_file = work / 'imposm-mapping.yml'
        mapping_file.write_text(yaml.safe_dump(manager.combined_mapping), encoding='utf-8')
        # Imposm holds one COPY connection per mapped table, even with two
        # geometry workers. This is a connection count, not a worker count.
        maximum_connections = 2 * len(mappings) + 16
        if maximum_connections > 128:
            raise ValueError('Mapping exceeds the bounded private-connection budget')
        report['privateDatabaseBudgets'] = {'sharedBuffersMiB': 64, 'workMemMiB': 4,
                                            'maxConnections': maximum_connections, 'imposmWorkers': args.workers}
        report['mappingSources'] = [{'path': str(p.relative_to(abt)), 'sha256': sha(p)}
                                    for p in [mapping_root / 'imposm_base.yml', *mappings]]
        report['combinedMappingSha256'] = sha(mapping_file)
        stage('initdb', [pg / 'initdb', '-D', data, '--no-locale', '--encoding=UTF8',
                         '--auth-local=trust', '--auth-host=reject'])
        with (data / 'postgresql.conf').open('a') as config:
            config.write(f"\nlisten_addresses = ''\nport = 55432\nunix_socket_directories = '{socket}'\n"
                         f"shared_buffers = '64MB'\nwork_mem = '4MB'\nmax_connections = {maximum_connections}\n"
                         "max_parallel_workers = 0\nmax_worker_processes = 2\n"
                         f"statement_timeout = '{600 if aggregate else 60}s'\nlock_timeout = '10s'\n")
        stage('start-private-postgres', [pg / 'pg_ctl', '-D', data, '-l', work / 'postgres.log', '-w', 'start'])
        if aggregate:
            postgres_pid=(data/'postmaster.pid').read_text().splitlines()[0]
            if Path('/proc',postgres_pid,'cgroup').read_text()!=Path('/proc/self/cgroup').read_text():raise RuntimeError('Private PostgreSQL escaped the aggregate oracle cgroup')
            report['privatePostgresInAggregateGroup']=True
        import psycopg2
        connection_args = {'host': str(socket), 'port': 55432, 'user': pwd.getpwuid(os.getuid()).pw_name, 'connect_timeout': 10}
        connection = psycopg2.connect(dbname='postgres', **connection_args)
        try:
            connection.autocommit = True
            with connection.cursor() as cursor:
                cursor.execute('CREATE DATABASE oracle')
        finally:
            connection.close()
        with closing(psycopg2.connect(dbname='oracle', **connection_args)) as connection:
            connection.autocommit = True
            with connection.cursor() as cursor:
                cursor.execute('CREATE EXTENSION postgis; CREATE EXTENSION hstore;')
                cursor.execute('SELECT version(), PostGIS_Full_Version()')
                report['databaseVersions'] = list(cursor.fetchone())
        uri = 'postgis:///' + 'oracle?' + urlencode({'host': str(socket), 'port': 55432, 'sslmode': 'disable'})
        import_schema = 'osm' if args.cartographic_sql != 'none' else 'oracle'
        importer = ImportImposm(mapping=mapping_file, pbf=raw, pg_uri=uri, pg_schema=import_schema,
                                cache_directory=work / 'imposm-cache')
        command = importer.cmd
        if command[command.index('-srid') + 1] != '4326':
            raise ValueError('Review upstream SRID change before adopting it')
        stage('original-abt-imposm-import', command)
        with closing(psycopg2.connect(dbname='oracle', **connection_args)) as connection:
            with connection.cursor() as cursor:
                cursor.execute("SELECT osm_id, class, subclass, ST_SRID(geometry), ST_IsValid(geometry), "
                               "ST_IsEmpty(geometry), ST_GeometryType(geometry), ST_NPoints(geometry), "
                               "ST_Area(geometry::geography), encode(ST_AsEWKB(geometry),'hex') "
                               f"FROM {import_schema}.osm_{args.target_table} WHERE osm_id = ANY(%s) ORDER BY osm_id", ([-i for i in targets],))
                columns = ['osmId', 'class', 'subclass', 'srid', 'valid', 'empty', 'geometryType', 'points',
                           'geographyAreaSquareMetres', 'ewkbHex']
                report['targetRows'] = [dict(zip(columns, row)) for row in cursor.fetchall()]
                if args.target_table == 'aeroway_polygon':
                    cursor.execute(f"SELECT osm_id,ST_IsValidReason(geometry),ST_Intersects(geometry,ST_SetSRID(ST_MakePoint(%s,%s),4326)),NULLIF(icao,'') FROM {import_schema}.osm_aeroway_polygon WHERE osm_id=ANY(%s) ORDER BY osm_id", (-47.53089904785156,-14.121000289916992,[-i for i in targets]))
                    report['originalAirportPointPredicate']=[dict(zip(['osmId','validityReason','intersectsPoint','icao'],row)) for row in cursor.fetchall()]

                mapped={}
                for table,definition in sorted(manager.combined_mapping['tables'].items()):
                    if definition.get('type')!='polygon':continue
                    if not re.fullmatch('[a-z][a-z0-9_]*',table):raise ValueError('Unsafe original mapping table')
                    cursor.execute(f"SELECT osm_id,ST_SRID(geometry),ST_IsValid(geometry),ST_IsEmpty(geometry),ST_GeometryType(geometry),ST_NPoints(geometry),encode(ST_AsEWKB(geometry),'hex') FROM {import_schema}.osm_{table} WHERE osm_id=ANY(%s) ORDER BY osm_id",([-i for i in targets],))
                    rows=[dict(zip(['osmId','srid','valid','empty','geometryType','points','ewkbHex'],row)) for row in cursor.fetchall()]
                    mapped[table]=rows
                if len(json.dumps(mapped).encode())>64*1024**2:raise ValueError('Polygon capture exceeds64MiB')
                report['allTargetPolygonTables']=mapped

                cursor.execute(f'SELECT count(*) FROM {import_schema}.osm_landcover_polygon')
                report['landcoverRowsIncludingMemberWays'] = cursor.fetchone()[0]
        if args.cartographic_sql == 'landcover':
            scripts = [abt / 'rbt-schema/carto_sql' / name for name in ['001_set_schema.sql', '009_land_cover.sql']]
            report['cartographicSqlSources'] = [{'path': str(p.relative_to(abt)), 'sha256': sha(p)} for p in scripts]
            report['cartographicSqlSettings'] = {'dissolveShards': 1, 'parallelWorkersPerGather': 0,
                                                'originalSqlWorkMem': '2GB', 'originalSqlMaintenanceWorkMem': '16GB',
                                                'hardTotalMemoryLimitMeasured': bool(aggregate)}
            command = [pg / 'psql', '-X', '--set=ON_ERROR_STOP=1', '--dbname', uri.replace('postgis:', 'postgresql:'),
                       '--command', "SET abt.dissolve_shards=1; SET abt.parallel_workers_per_gather=0;"]
            for script in scripts:
                command += ['--file', script]
            stage('original-landcover-cartographic-sql', command)
            with closing(psycopg2.connect(dbname='oracle', **connection_args)) as connection:
                with connection.cursor() as cursor:
                    cursor.execute("SELECT count(*) FROM landcover.preprocessed")
                    report['landcoverPreprocessedRows'] = cursor.fetchone()[0]
                    results = {}
                    total_bytes = 0
                    for table, prefix in ([] if aggregate else [('landcover_polygon', ''), ('landcover_label', 'osm_id, name, ')]):
                        cursor.execute(f"SELECT {prefix}subclass,leaf_type,leaf_cycle,intermittent,z_level,area,encode(float4send(area),'hex'),"
                                       "ST_SRID(geometry),ST_IsValid(geometry),ST_IsEmpty(geometry),"
                                       "ST_GeometryType(geometry),ST_NPoints(geometry),encode(ST_AsEWKB(geometry),'hex') "
                                       f"FROM export.{table} ORDER BY z_level,subclass,encode(ST_AsEWKB(geometry),'hex') LIMIT 10001")
                        columns = (['osmId', 'name'] if prefix else []) + ['subclass', 'leafType', 'leafCycle', 'intermittent',
                                   'zoom', 'area', 'areaFloat32Hex', 'srid', 'valid', 'empty', 'geometryType', 'points', 'ewkbHex']
                        rows = []
                        for row in cursor:
                            result = dict(zip(columns, row));total_bytes += len(json.dumps(result).encode())
                            if len(rows) >= 10000 or total_bytes > 64 * 1024**2:
                                raise ValueError('Cartographic result exceeds its 10,000-row / 64-MiB capture budget')
                            rows.append(result)
                        results[table] = rows
                    if not aggregate:report['cartographicRows'] = results
            if aggregate:
                summary_spec=importlib.util.spec_from_file_location('landcover_row_summary',summary_helper)
                summary=importlib.util.module_from_spec(summary_spec);summary_spec.loader.exec_module(summary)
                with closing(psycopg2.connect(dbname='oracle',**connection_args)) as connection:
                    report['cartographicSummary']=summary.capture(connection,guard,limits)
            report.update(scope='original-abt-imposm-and-landcover-sql', cartographicSqlExecuted=True)
            if args.capture_landcover_cascade:
                component_spec = importlib.util.spec_from_file_location('cascade_component', cascade_helper)
                component = importlib.util.module_from_spec(component_spec)
                component_spec.loader.exec_module(component)
                with closing(psycopg2.connect(dbname='oracle', **connection_args)) as connection:
                    with connection.cursor() as cursor:
                        report['sourceCascadeComponent'] = component.capture(cursor)
        if args.cartographic_sql == 'parks':
            scripts=[abt/'rbt-schema/carto_sql'/name for name in ['001_set_schema.sql','010_park.sql']]
            report['cartographicSqlSources']=[{'path':str(p.relative_to(abt)),'sha256':sha(p)} for p in scripts]
            command=[pg/'psql','-X','--set=ON_ERROR_STOP=1','--dbname',uri.replace('postgis:','postgresql:')]
            for script in scripts:command+=['--file',script]
            stage('original-park-cartographic-sql',command)
            with closing(psycopg2.connect(dbname='oracle',**connection_args)) as connection:
                with connection.cursor() as cursor:
                    cursor.execute("SELECT osm_id,name,subclass,protect_class,area,encode(float4send(area),'hex'),"
                                   "ST_SRID(geometry),ST_IsValid(geometry),ST_IsEmpty(geometry),ST_NPoints(geometry),"
                                   "encode(ST_AsEWKB(geometry),'hex') FROM export.park_polygon ORDER BY osm_id LIMIT 10001")
                    columns=['osmId','name','subclass','protectClass','area','areaFloat32Hex','srid','valid','empty','points','ewkbHex']
                    rows=[dict(zip(columns,row)) for row in cursor.fetchall()]
                    if len(rows)>10000 or len(json.dumps(rows).encode())>64*1024**2:
                        raise ValueError('Park SQL capture exceeds its 10,000-row / 64-MiB budget')
                    report['parkRows']=rows
            report.update(scope='original-abt-imposm-and-park-sql',cartographicSqlExecuted=True)
        if args.export_runtime:
            export_command = [sys.executable, ROOT / 'scripts/wsl/export-landcover-oracle.py',
                              '--abt', abt, '--work', work, '--socket', socket, '--layers', args.export_layers]
            if args.cartographic_sql=='parks':export_command+=['--kind','parks']
            if args.bundle:
                export_command.append('--bundle')
            stage('original-abt-'+args.cartographic_sql+'-export', export_command)
            report['tileExport'] = json.loads((work / 'export/execution.json').read_text())
            report.update(scope='original-abt-imposm-'+args.cartographic_sql+'-sql-and-selected-layer-export', tileExportExecuted=True)
            if args.bundle:
                if not report['tileExport'].get('bundleExecuted'):
                    raise RuntimeError('Original selected-layer bundling did not finish')
                report.update(scope='original-abt-selected-'+args.cartographic_sql+'-import-sql-export-and-bundle', bundleExecuted=True)
        if sha(raw) != report['inputSha256']:
            raise RuntimeError('Frozen source changed during import')
        if sha(binary) != report['imposmBinarySha256'] or any(sha(abt / item['path']) != item['sha256'] for item in report['mappingSources']):
            raise RuntimeError('Original binary or mapping sources changed during import')
        if any(sha(abt / item['path']) != item['sha256'] for item in report.get('cartographicSqlSources', [])) or sha(Path(__file__)) != report['runnerSha256']:
            raise RuntimeError('Cartographic SQL or runner changed during execution')
        if any(sha(Path(path)) != digest for path, digest in export_pins.items()) or any(sha(abt / item['path']) != item['sha256'] for item in export_sources):
            raise RuntimeError('Original export tool/library/adapter/definition changed during execution')
        if cascade_helper_sha and sha(cascade_helper) != cascade_helper_sha:
            raise RuntimeError('Cascade component helper changed during execution')
        if summary_helper_sha and sha(summary_helper)!=summary_helper_sha:raise RuntimeError('SQL row summary helper changed during execution')
        if sha(ROOT/'scripts/lib/oracle_resources.py')!=report['resourceHelperSha256']:raise RuntimeError('Oracle resource helper changed during execution')
        git_identity(abt, manifest['upstream']['abtCommit'])
        status = 'upstream-selected-layer-bundle-executed' if report['bundleExecuted'] else 'upstream-selected-layer-export-executed' if report['tileExportExecuted'] else 'upstream-'+args.cartographic_sql+'-sql-executed' if report['cartographicSqlExecuted'] else 'upstream-import-executed'
        report.update(status=status, executionPerformed=True, completedUtc=now())
    except BaseException as error:
        report.update(status='failed', error=str(error), completedUtc=now())
        raise
    finally:
        pidfile = data / 'postmaster.pid'
        if pidfile.exists():
            state = pidfile.read_text().splitlines()
            command_line = Path('/proc', state[0], 'cmdline') if state and state[0].isdecimal() else None
            command = command_line.read_bytes().split(b'\0') if command_line and command_line.exists() else []
            data_flag = command.index(b'-D') if b'-D' in command else -1
            owns_process = (data_flag >= 0 and data_flag + 1 < len(command) and
                            Path(os.fsdecode(command[data_flag + 1])).resolve() == data.resolve())
            if len(state) < 2 or Path(state[1]).resolve() != data.resolve() or not owns_process:
                report['privateDatabaseStopError'] = 'Private database identity mismatch; no stop attempted'
            else:
                try:
                    stopped = subprocess.run([pg / 'pg_ctl', '-D', data, '-m', 'fast', '-w', 'stop'],
                                             capture_output=True, text=True, timeout=30)
                    report['privateDatabaseStopped'] = stopped.returncode == 0 and not pidfile.exists()
                    report['privateDatabaseStopLog'] = stopped.stdout + stopped.stderr
                except subprocess.TimeoutExpired as error:
                    report['privateDatabaseStopError'] = str(error)
        else:
            report['privateDatabaseStopped'] = True
        report['elapsedSeconds'] = time.monotonic() - started
        if aggregate:report['aggregateResourceFinal']=cgroup_snapshot(Path(aggregate['path']))
        if not report['privateDatabaseStopped']:
            report['status'] = 'failed-private-database-cleanup'
        write(receipt, report)
    if not report['privateDatabaseStopped']:
        raise RuntimeError('Private database cleanup failed; inspect the receipt before another run')
    print(json.dumps({'status': report['status'], 'targetRows': len(report.get('targetRows', [])),
                      'privateDatabaseStopped': report['privateDatabaseStopped'], 'receipt': str(receipt)}))


if __name__ == '__main__':
    main()
