"""Fresh ABT 2.2 land-cover extraction from a complete verified raw release.

No remote extract substitution, source deletion, extension installation or
reprojection occurs. Raw land-cover includes BOTH urban bands and all classes.
"""
import importlib.util
import json
import os
from pathlib import Path
import sys
import time
from . import overture_updates as updates

PREDICATE="(subtype = 'urban' AND cartography.min_zoom = 8) OR cartography.max_zoom <= 7"
UPSTREAM='9f1f2a3e90176be19f5b8acc398a1123bb140654'


def sql_literal(value):return "'"+str(value).replace("'","''")+"'"


def selected(subtype,min_zoom,max_zoom):
    # SQL NULL-aware acceptance, useful for fixture expectations.
    return (subtype=='urban' and min_zoom==8) or (max_zoom is not None and max_zoom<=7)


def runtime_check(lock):
    manifest=updates.read(lock)
    if manifest.get('schema')!='abt.landcover-extract-runtime/v1':raise ValueError('Pinned runtime closure required')
    roles={}
    for row in manifest['pins']:
        path=Path(row['path']).resolve(strict=True)
        if path.stat().st_size!=row['bytes'] or updates.sha(path)!=row['sha256']:raise ValueError('Runtime pin changed: '+str(path))
        roles.setdefault(row['role'],[]).append(path)
    required={'python','duckdb','spatial-extension','gdal','proj-database'}
    if not required.issubset(roles):raise ValueError('Incomplete extractor runtime roles')
    if Path(sys.executable).resolve() not in roles['python']:raise ValueError('Selected Python is not pinned')
    backend=Path(importlib.util.find_spec('_duckdb').origin).resolve()
    if backend not in roles['duckdb']:raise ValueError('Selected DuckDB backend is not pinned')
    from osgeo import _gdal
    if Path(_gdal.__file__).resolve() not in roles['gdal']:raise ValueError('Selected GDAL backend is not pinned')
    if len(roles['spatial-extension'])!=1:raise ValueError('Exactly one spatial extension required')
    return roles['spatial-extension'][0]


def verify_sources(plan_file,store,sync_receipt):
    plan=updates.load_plan(Path(plan_file));receipt=updates.read(sync_receipt)
    if plan['kind']!=updates.KIND_V2 or 'base/land_cover' not in plan['products']:raise ValueError('Complete raw land-cover plan required')
    if (receipt.get('kind')!='overture-sync-receipt-v2' or receipt.get('status')!='complete' or receipt.get('errors')!=[]
        or receipt.get('planSha256')!=plan['planSha256'] or receipt.get('release')!=plan['release']
        or Path(receipt['store']).resolve()!=Path(store).resolve() or receipt.get('products')!=plan['products']):raise ValueError('Verified raw release receipt required')
    actual={row['path']:row for row in receipt['files']}
    if len(actual)!=len(receipt['files']) or set(actual)!={i['relativePath'] for i in plan['files']}:raise ValueError('Incomplete raw release receipt')
    sources=[]
    for item in plan['files']:
        entry=item['entry']
        if entry['product']!='base/land_cover':continue
        path=updates.local_path(Path(store),item['relativePath']);row=actual[item['relativePath']]
        verified=row.get('parquet',{})
        if (row.get('product')!='base/land_cover' or verified.get('kind') not in ('full-parquet-decode-v1','parquet-footer-sample-v1')
            or verified.get('product')!='base/land_cover' or verified.get('crs')!='OGC:CRS84'
            or verified.get('axisOrder')!='longitude-latitude'
            or not {'id','geometry','subtype','cartography'}<=set(verified.get('schema',{}))):raise ValueError('Land-cover readability proof missing')
        digest=updates.completed(Path(store),item['relativePath'],entry)
        if digest!=row['sha256']:raise ValueError('Raw source differs from complete receipt')
        stat=path.stat();sources.append({'path':str(path),'bytes':stat.st_size,'sha256':digest,'identity':[stat.st_ino,stat.st_size,stat.st_mtime_ns]})
    if not sources:raise ValueError('No raw land-cover partitions')
    return plan,sources


def extract(plan_file,store,sync_receipt,output,runtime_lock,memory_mb=512,scratch_bytes=4*1024**3,reserve_bytes=700*1024**3):
    output=Path(output).absolute();store=Path(store).resolve()
    if output.suffix!='.fgb' or output.exists() or Path(str(output)+'.source.json').exists():raise ValueError('Fresh .fgb output required')
    if not 64<=memory_mb<=1024 or type(scratch_bytes)!=int or scratch_bytes<=0:raise ValueError('Bounded memory/scratch required')
    if type(reserve_bytes)!=int or reserve_bytes<0:raise ValueError('Invalid reserve')
    extension=runtime_check(runtime_lock)
    output.parent.mkdir(parents=True,exist_ok=True)
    if output.parent.resolve()!=output.parent:raise ValueError('Physical output parent required')
    import shutil
    if shutil.disk_usage(output.parent).free<reserve_bytes+scratch_bytes:raise ValueError('Insufficient extraction scratch/reserve admission')
    partial=output.parent/(output.name+'.partial');partial.mkdir(exist_ok=False)
    staging=partial/output.name;scratch=partial/'scratch';scratch.mkdir()
    with updates.store_lock(store):
        plan,sources=verify_sources(plan_file,store,sync_receipt)
        source_pins={'plan':updates.sha(Path(plan_file)),'receipt':updates.sha(Path(sync_receipt)),
                     'runtime':updates.sha(Path(runtime_lock)),'adapter':updates.sha(Path(__file__))}
        started=time.monotonic()
        import duckdb
        try:
            with duckdb.connect(config={'threads':1,'memory_limit':f'{memory_mb}MB','temp_directory':str(scratch),
                  'max_temp_directory_size':f'{scratch_bytes}B','autoload_known_extensions':False,
                  'autoinstall_known_extensions':False}) as con:
                con.execute('LOAD '+sql_literal(extension))
                con.execute('SET geometry_always_xy = true')
                paths='['+','.join(sql_literal(row['path']) for row in sources)+']'
                query=f'SELECT subtype, cartography.min_zoom AS min_zoom, cartography.max_zoom AS max_zoom, geometry FROM read_parquet({paths}) WHERE {PREDICATE}'
                expected=con.execute(f'SELECT count(*) FROM ({query})').fetchone()[0]
                con.execute(f"COPY ({query}) TO {sql_literal(staging)} WITH (FORMAT GDAL, DRIVER 'FlatGeobuf', SRS 'EPSG:4326')")
            from osgeo import ogr,osr
            ds=ogr.Open(str(staging),0)
            if ds is None:raise ValueError('Generated FlatGeobuf unreadable')
            layer=ds.GetLayer(0);reference=osr.SpatialReference();reference.ImportFromEPSG(4326)
            reference.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
            crs=layer.GetSpatialRef()
            if crs is None or not crs.IsSame(reference):raise ValueError('Generated FlatGeobuf CRS differs')
            names=[layer.GetLayerDefn().GetFieldDefn(i).GetName() for i in range(layer.GetLayerDefn().GetFieldCount())]
            if names!=['subtype','min_zoom','max_zoom']:raise ValueError('Generated FlatGeobuf fields differ')
            if layer.GetFeatureCount()!=expected:raise ValueError('Extract row conservation failed')
            # Reading every output geometry detects invalid/truncated GDAL writes.
            seen=0
            for feature in layer:
                geom=feature.GetGeometryRef()
                if geom is None or geom.IsEmpty():raise ValueError('Null/empty extracted geometry')
                seen+=1
            if seen!=expected:raise ValueError('Incomplete extracted geometry stream')
            ds=None
            for row in sources:
                st=Path(row['path']).stat()
                if [st.st_ino,st.st_size,st.st_mtime_ns]!=row['identity']:raise ValueError('Raw source changed during extraction')
            if source_pins!={'plan':updates.sha(Path(plan_file)),'receipt':updates.sha(Path(sync_receipt)),
                            'runtime':updates.sha(Path(runtime_lock)),'adapter':updates.sha(Path(__file__))}:raise ValueError('Extraction bindings changed')
            state={'schema':'abt.overture-landcover-extract/v1','status':'complete','source':'fresh-raw-parquet',
                   'upstreamCommit':UPSTREAM,'overtureRelease':plan['release'],'product':'base/land_cover',
                   'predicate':PREDICATE,'columns':['subtype','min_zoom','max_zoom','geometry'],'crs':'EPSG:4326',
                   'axisOrder':'longitude-latitude','sourcePins':source_pins,'sources':sources,'rows':expected,
                   'path':str(output),'bytes':staging.stat().st_size,'sha256':updates.sha(staging),
                   'seconds':time.monotonic()-started,'completedUtc':updates.now(),'rawInputsRetained':True}
            # Exclusive payload publication; the complete receipt is the ready gate.
            os.link(staging,output);updates.publish_json(Path(str(output)+'.source.json'),state)
            staging.unlink();scratch.rmdir();partial.rmdir()
            return state
        except BaseException as error:
            updates.publish_json(partial/'failure.json',{'status':'failed-no-ready-receipt','error':repr(error),
                'rawInputsRetained':True,'scratchRetention':'Inspect owned partial then retire after process closure'})
            raise
