"""Execute unchanged ABT military SQL/exports on the complete shared DISDI input.

Run inside a separately supervised 4-GiB, zero-swap user cgroup. This targeted
oracle does not execute OSM or raw FileGDB ingestion; radar inputs are empty.
"""
import argparse
from contextlib import closing
import hashlib
import json
import os
from pathlib import Path
import pwd
import re
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from lib.owned_process import run, now
from lib.oracle_resources import require_regional_cgroup, cgroup_snapshot


def sha(path):
    with Path(path).open('rb') as stream: return hashlib.file_digest(stream, 'sha256').hexdigest()


def pristine(path, expected):
    if subprocess.check_output(['git','-C',str(path),'rev-parse','HEAD'],text=True).strip() != expected:
        raise ValueError('Original oracle revision differs')
    for flags in [[], ['--cached']]: subprocess.run(['git','-C',str(path),'diff',*flags,'--exit-code'],check=True,capture_output=True)


def validate_input(path, manifest):
    source = manifest['source']
    if manifest.get('kind') != 'original-abt-military-oracle-v1' or source['bytes'] > manifest['resourceLimits']['inputBytes'] or Path(path).stat().st_size != source['bytes'] or sha(path) != source['sha256']:
        raise ValueError('Military oracle shared input identity/admission differs')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--abt',type=Path,required=True); parser.add_argument('--export-runtime',type=Path,required=True)
    parser.add_argument('--input',type=Path,required=True); parser.add_argument('--work-directory',type=Path,required=True)
    args = parser.parse_args(); manifest_path = ROOT/'config/abt-military-oracle.json'; manifest = json.loads(manifest_path.read_text()); limits = manifest['resourceLimits']
    if sys.platform != 'linux' or os.getuid() == 0: raise ValueError('Use the ordinary Linux oracle user')
    aggregate = require_regional_cgroup(limits=limits)
    cpu = list(map(int,aggregate['limits'].get('cpu.max','').split()))
    if len(cpu) != 2 or cpu[0] <= 0 or cpu[1] <= 0 or cpu[0] > 4*cpu[1]: raise ValueError('Military oracle requires at most four aggregate CPUs')
    source = args.input.resolve(); validate_input(source,manifest)
    work = args.work_directory.resolve(); allowed = (Path.home()/'rbt-oracle/runs').resolve()
    if work.exists() or work == allowed or not work.is_relative_to(allowed) or not re.fullmatch('/[A-Za-z0-9_./-]+',str(work)):
        raise ValueError('Use a fresh private Linux oracle run')
    if subprocess.check_output(['stat','-f','-c','%T',str(work.parent)],text=True).strip() != 'ext2/ext3': raise ValueError('Private database must use Linux ext4')
    abt = args.abt.resolve(); runtime = args.export_runtime.resolve(); pristine(abt,manifest['targetAbtCommit'])
    tool_build = json.loads((runtime/'build.json').read_text()); lock = ROOT/'config/abt-export-tools.json'
    if tool_build.get('status') != 'pinned-export-tools-built' or tool_build.get('lockSha256') != sha(lock): raise ValueError('Original export toolchain lock differs')
    pristine(runtime/'source',tool_build['sourceRevision'])
    if tool_build['sourceRevision'] != json.loads(lock.read_text())['tippecanoeCommit']: raise ValueError('Wrong original export source revision')
    paths = [Path(__file__),manifest_path,source,lock,ROOT/'scripts/wsl/export-military-oracle.py',ROOT/'scripts/lib/oracle_resources.py',ROOT/'scripts/lib/owned_process.py',abt/manifest['sql'],abt/'rbt-schema/tile-metadata/metadata.py']
    paths += [abt/'rbt-schema/export'/(name+'.json') for name in manifest['layers']]
    for item in tool_build['tools']+tool_build['linkedLibraries']:
        if sha(item['path']) != item['sha256']: raise ValueError('Export executable/library drift')
        paths.append(Path(item['path']))
    pins = {str(p):sha(p) for p in paths}; work.mkdir(mode=0o700); socket = work/'socket'; socket.mkdir(mode=0o700); data = work/'database'
    if len(str(socket).encode()) > 90: raise ValueError('Private socket path too long')
    pg = Path('/usr/lib/postgresql/18/bin'); started = time.monotonic(); receipt = work/'execution.json'
    report = {'status':'running','startedUtc':now(),'scope':manifest['scope'],'parityAccepted':False,'manifestSha256':sha(manifest_path),'pins':pins,'aggregateResourceProof':aggregate,'exportRuntimeBuild':tool_build,'stages':[],'privateDatabaseStopped':False}
    def write(): receipt.write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
    def guard():
        if time.monotonic()-started > limits['seconds'] or shutil.disk_usage(work).free < limits['reserveFreeBytes']:
            raise RuntimeError('Military oracle deadline/free-space reserve reached')
        if sum(p.stat().st_size for p in work.rglob('*') if p.is_file()) > limits['workBytes']: raise RuntimeError('Military oracle work budget reached')
    environment = os.environ.copy(); environment.update(PGHOST=str(socket),TIPPECANOE_MAX_THREADS='2',GDAL_NUM_THREADS='1')
    environment['PATH'] = str(runtime/'bin')+os.pathsep+environment['PATH']
    def stage(name,command):
        directory = work/'stages'/name; directory.mkdir(parents=True)
        run(command,directory,name,environment,guard,work); report['stages'].append(json.loads((directory/'native-run.json').read_text())); write()
    write()
    try:
        stage('initdb',[pg/'initdb','-D',data,'--no-locale','--encoding=UTF8','--auth-local=trust','--auth-host=reject'])
        with (data/'postgresql.conf').open('a') as config:
            config.write(f"\nlisten_addresses = ''\nport = 55432\nunix_socket_directories = '{socket}'\nshared_buffers = '64MB'\nwork_mem = '4MB'\nmax_connections = 16\nmax_parallel_workers = 0\nmax_worker_processes = 0\nstatement_timeout = '300s'\nlock_timeout = '10s'\n")
        stage('start-private-postgres',[pg/'pg_ctl','-D',data,'-l',work/'postgres.log','-w','start'])
        pid = (data/'postmaster.pid').read_text().splitlines()[0]
        if Path('/proc',pid,'cgroup').read_text() != Path('/proc/self/cgroup').read_text(): raise RuntimeError('Private PostgreSQL escaped the aggregate group')
        report['privatePostgresInAggregateGroup'] = True
        import psycopg2
        connection_args = {'host':str(socket),'port':55432,'user':pwd.getpwuid(os.getuid()).pw_name,'connect_timeout':10}
        with closing(psycopg2.connect(dbname='postgres',**connection_args)) as db:
            db.autocommit = True
            with db.cursor() as cursor: cursor.execute('CREATE DATABASE oracle')
        with closing(psycopg2.connect(dbname='oracle',**connection_args)) as db:
            db.autocommit = True
            with db.cursor() as cursor:
                cursor.execute('CREATE EXTENSION postgis;CREATE EXTENSION hstore;CREATE SCHEMA osm;CREATE SCHEMA aux_data;CREATE SCHEMA export;')
                cursor.execute('SELECT version(),PostGIS_Full_Version()'); report['databaseVersions'] = list(cursor.fetchone())
                # The unchanged SQL file also creates radar output. Its unrelated
                # OSM source tables are explicitly empty, with compatible types.
                cursor.execute('CREATE TABLE osm.osm_utility_point(osm_id bigint,class text,subclass text,name_en text,name text,operator text,seamark_name text,tower_type text,tower_construction text,mast_type text,service text,height text,access text,tags hstore,geometry geometry(Geometry,4326));CREATE TABLE osm.osm_building_polygon(LIKE osm.osm_utility_point INCLUDING ALL);')
        stage('import-shared-disdi',['ogr2ogr','-f','PostgreSQL',f"PG:host={socket} port=55432 dbname=oracle user={connection_args['user']}",source,manifest['source']['sourceLayer'],'-nln','aux_data.mirtalocations_a','-lco','GEOMETRY_NAME=geometry','-nlt','MULTIPOLYGON','-t_srs','EPSG:4326','-overwrite'])
        with closing(psycopg2.connect(dbname='oracle',**connection_args)) as db:
            db.autocommit = True
            with db.cursor() as cursor:
                cursor.execute('SELECT count(*),count(*) FILTER(WHERE ST_SRID(geometry)<>4326 OR geometry IS NULL) FROM aux_data.mirtalocations_a'); counts = cursor.fetchone()
                if counts != (manifest['source']['expectedPolygonRows'],0): raise ValueError('Shared DISDI import lost rows/CRS')
                report['importedPolygonRows'] = counts[0]
                cursor.execute((abt/manifest['sql']).read_text()); report['originalWholeMilitarySqlExecuted'] = True
                cursor.execute('SELECT (SELECT count(*) FROM export.us_military_installations_polygon),(SELECT count(*) FROM export.us_military_installations_label),(SELECT count(*) FROM export.radar_label)'); counts = cursor.fetchone()
                if counts != (825,826,0): raise ValueError('Original military view/exception counts differ')
                report['viewCounts'] = {'polygon':counts[0],'label':counts[1],'radar':counts[2]}
                for name in manifest['layers']:
                    cursor.execute('SELECT area,component,country,jointbase,operstatus,sitename,state,encode(ST_AsEWKB(geometry),\'hex\') FROM export.'+name+' ORDER BY sitename NULLS FIRST,area,ST_AsEWKB(geometry)')
                    rows = cursor.fetchall()
                    if len(rows) > limits['captureRows']: raise ValueError('Military row capture exceeded admitted count')
                    encoded = json.dumps({'layer':name,'columns':['area','component','country','jointbase','operstatus','sitename','state','geometryEwkb'],'rows':rows},ensure_ascii=False)+'\n'
                    if len(encoded.encode()) > limits['captureBytes']: raise ValueError('Military row capture exceeded admitted bytes')
                    (work/(name+'.rows.json')).write_text(encoded,encoding='utf-8')
        stage('original-export-bundle',[sys.executable,ROOT/'scripts/wsl/export-military-oracle.py','--abt',abt,'--work',work,'--socket',socket,'--layers',','.join(manifest['layers']),'--bundle'])
        export = json.loads((work/'export/execution.json').read_text())
        if export.get('status') != 'original-abt-selected-layer-export-executed' or export.get('bundleExecuted') is not True: raise ValueError('Original export/bundle failed')
        for path,digest in pins.items():
            if sha(path) != digest: raise ValueError('Military oracle source/tool/helper changed')
        pristine(abt,manifest['targetAbtCommit']); report.update(status='original-military-sql-export-bundle-executed',export=export,completedUtc=now())
    except BaseException as error:
        report.update(status='failed',error=repr(error),completedUtc=now()); raise
    finally:
        if (data/'postmaster.pid').exists():
            values = (data/'postmaster.pid').read_text().splitlines(); command = Path('/proc',values[0],'cmdline').read_bytes().split(b'\0') if values and Path('/proc',values[0],'cmdline').exists() else []
            index = command.index(b'-D') if b'-D' in command else -1
            if len(values)>1 and Path(values[1]).resolve()==data.resolve() and index>=0 and Path(os.fsdecode(command[index+1])).resolve()==data.resolve():
                stopped = subprocess.run([pg/'pg_ctl','-D',data,'-m','fast','-w','stop'],capture_output=True,text=True,timeout=30)
                report['privateDatabaseStopped'] = stopped.returncode==0 and not (data/'postmaster.pid').exists(); report['privateDatabaseStopLog'] = stopped.stdout+stopped.stderr
        else: report['privateDatabaseStopped'] = True
        if not report['privateDatabaseStopped']: report['status']='failed-private-cleanup'
        report.update(elapsedSeconds=time.monotonic()-started,aggregateResourceFinal=cgroup_snapshot(Path(aggregate['path']))); write()
    if not report['privateDatabaseStopped']: raise RuntimeError('Private database cleanup failed')
    print(json.dumps({'status':report['status'],'receipt':str(receipt)}))


if __name__ == '__main__': main()
