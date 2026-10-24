"""Run original auxiliary import/SQL/export APIs on a frozen small hydrographic case.

The complete prepared NE context is shared; no full global or raw NE import claim.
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


def validate_case(directory, manifest, expected):
    directory=Path(directory);case_file=directory/'case.json'
    if sha(case_file)!=expected:raise ValueError('Hydrographic case manifest differs')
    case=json.loads(case_file.read_text())
    if case.get('status')!='complete' or case.get('kind')!='original-abt-hydrographic-case-v1' or case.get('targetAbtCommit')!=manifest['targetAbtCommit']:raise ValueError('Unverified hydrographic case')
    files=case.get('files',[])
    if {f.get('id') for f in files}!={'usgs','nga','natural_earth'} or len(files)!=3 or sum(f['bytes'] for f in files)>manifest['resourceLimits']['inputBytes']:raise ValueError('Hydrographic case input admission differs')
    for item in files:
        name=item['filename']
        if Path(name).name!=name or Path(name).is_absolute():raise ValueError('Case member path escapes input')
        path=directory/name
        if path.stat().st_size!=item['bytes'] or sha(path)!=item['sha256']:raise ValueError('Shared hydrographic bytes differ')
    return case


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--abt',type=Path,required=True); parser.add_argument('--export-runtime',type=Path,required=True)
    parser.add_argument('--case',type=Path,required=True); parser.add_argument('--case-sha256',required=True); parser.add_argument('--work-directory',type=Path,required=True)
    args = parser.parse_args(); manifest_path = ROOT/'config/abt-hydrographic-oracle.json'; manifest = json.loads(manifest_path.read_text()); limits = manifest['resourceLimits']
    if sys.platform != 'linux' or os.getuid() == 0: raise ValueError('Use the ordinary Linux oracle user')
    aggregate = require_regional_cgroup(limits=limits)
    cpu = list(map(int,aggregate['limits'].get('cpu.max','').split()))
    if len(cpu) != 2 or cpu[0] <= 0 or cpu[1] <= 0 or cpu[0] > 4*cpu[1]: raise ValueError('Hydrographic oracle requires at most four aggregate CPUs')
    source = args.case.resolve(); case = validate_case(source,manifest,args.case_sha256)
    work = args.work_directory.resolve(); allowed = (Path.home()/'rbt-oracle/runs').resolve()
    if work.exists() or work == allowed or not work.is_relative_to(allowed) or not re.fullmatch('/[A-Za-z0-9_./-]+',str(work)):
        raise ValueError('Use a fresh private Linux oracle run')
    if subprocess.check_output(['stat','-f','-c','%T',str(work.parent)],text=True).strip() != 'ext2/ext3': raise ValueError('Private database must use Linux ext4')
    abt = args.abt.resolve(); runtime = args.export_runtime.resolve(); pristine(abt,manifest['targetAbtCommit'])
    tool_build = json.loads((runtime/'build.json').read_text()); lock = ROOT/'config/abt-export-tools.json'
    if tool_build.get('status') != 'pinned-export-tools-built' or tool_build.get('lockSha256') != sha(lock): raise ValueError('Original export toolchain lock differs')
    pristine(runtime/'source',tool_build['sourceRevision'])
    if tool_build['sourceRevision'] != json.loads(lock.read_text())['tippecanoeCommit']: raise ValueError('Wrong original export source revision')
    paths = [Path(__file__),manifest_path,source/'case.json',lock,ROOT/'scripts/wsl/export-hydrographic-oracle.py',ROOT/'scripts/wsl/import-hydrographic-oracle.py',ROOT/'scripts/lib/oracle_resources.py',ROOT/'scripts/lib/owned_process.py',abt/manifest['sql'],abt/'rbt-schema/tile-metadata/metadata.py',abt/'abtv2-tools/abt/aux_data_model.py',abt/'abtv2-tools/abt/importer/importer.py']
    paths += [source/item['filename'] for item in case['files']]
    paths += [abt/'rbt-schema/import/aux_data'/name for name in ['usgs_domestic_names_places.json','nga_geonames_hydrographic.json','ne_vector.json']]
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
            raise RuntimeError('Hydrographic oracle deadline/free-space reserve reached')
        if sum(p.stat().st_size for p in work.rglob('*') if p.is_file()) > limits['workBytes']: raise RuntimeError('Hydrographic oracle work budget reached')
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
        pg_string=f"host={socket} port=55432 dbname=oracle user={connection_args['user']}"
        stage('import-original-auxiliary',[sys.executable,ROOT/'scripts/wsl/import-hydrographic-oracle.py','--abt',abt,'--case',source,'--work',work,'--connection',pg_string])
        with closing(psycopg2.connect(dbname='oracle',**connection_args)) as db:
            db.autocommit=True
            with db.cursor() as cursor:
                from psycopg2 import sql
                report['dependencyGeometryColumnNormalizations']=[];report['importedRows']={}
                counts={item['id']:item for item in case['files']}
                tables={'usgs_domestic_names':counts['usgs']['rows'],'nga_geonames_hydrographic':counts['nga']['rows'],**counts['natural_earth']['layers']}
                for table,expected in tables.items():
                    cursor.execute("SELECT f_geometry_column FROM geometry_columns WHERE f_table_schema='aux_data' AND f_table_name=%s",(table,));columns=cursor.fetchall()
                    if len(columns)!=1:raise ValueError('Imported dependency geometry differs: '+table)
                    column=columns[0][0]
                    if column!='geometry':
                        # An explicit fixture schema adapter only: original import
                        # commands, source values and geometry bytes are unchanged.
                        cursor.execute(sql.SQL('ALTER TABLE aux_data.{} RENAME COLUMN {} TO geometry').format(sql.Identifier(table),sql.Identifier(column)))
                        report['dependencyGeometryColumnNormalizations'].append({'table':table,'from':column,'to':'geometry'})
                    cursor.execute(sql.SQL('SELECT count(*),count(*) FILTER(WHERE geometry IS NULL OR ST_SRID(geometry)<>4326) FROM aux_data.{}').format(sql.Identifier(table)))
                    result=cursor.fetchone()
                    if result!=(expected,0):raise ValueError('Original auxiliary import lost rows/CRS: '+table+' '+str(result))
                    report['importedRows'][table]=result[0]
                cursor.execute("SELECT feature_id,feature_name,feature_class,bgn_type,ST_X(geometry),ST_Y(geometry),encode(ST_AsEWKB(geometry),'hex') FROM aux_data.usgs_domestic_names ORDER BY feature_id")
                imported=cursor.fetchall()
                (work/'usgs-imported.rows.json').write_text(json.dumps({'columns':['feature_id','feature_name','feature_class','bgn_type','longitude','latitude','geometryEwkb'],'rows':imported},ensure_ascii=False)+'\n',encoding='utf-8')
                cursor.execute((abt/manifest['sql']).read_text());report['originalWholeHydrographicSqlExecuted']=True
                cursor.execute("SELECT name,desig_cd,class,name_rank,display,scalerank,min_label,encode(ST_AsEWKB(geometry),'hex') FROM export.hydrographic_label ORDER BY name NULLS FIRST,ST_AsEWKB(geometry),desig_cd NULLS FIRST")
                rows=cursor.fetchall()
                if not rows or len(rows)>limits['captureRows']:raise ValueError('Hydrographic native output row admission differs')
                encoded=json.dumps({'layer':'hydrographic_label','columns':['name','desig_cd','class','name_rank','display','scalerank','min_label','geometryEwkb'],'rows':rows},ensure_ascii=False)+'\n'
                if len(encoded.encode())>limits['captureBytes']:raise ValueError('Hydrographic capture exceeds byte budget')
                (work/'hydrographic_label.rows.json').write_text(encoded,encoding='utf-8');report['viewRows']=len(rows)
                cursor.execute('SELECT desig_cd,count(*) FROM export.hydrographic_label GROUP BY desig_cd ORDER BY desig_cd');report['designationCounts']=cursor.fetchall()
        stage('original-export-bundle',[sys.executable,ROOT/'scripts/wsl/export-hydrographic-oracle.py','--abt',abt,'--work',work,'--socket',socket,'--layers',','.join(manifest['layers']),'--bundle'])
        export = json.loads((work/'export/execution.json').read_text())
        if export.get('status') != 'original-abt-selected-layer-export-executed' or export.get('bundleExecuted') is not True: raise ValueError('Original export/bundle failed')
        for path,digest in pins.items():
            if sha(path) != digest: raise ValueError('Hydrographic oracle source/tool/helper changed')
        pristine(abt,manifest['targetAbtCommit']); report.update(status='original-hydrographic-sql-export-bundle-executed',export=export,completedUtc=now())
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
