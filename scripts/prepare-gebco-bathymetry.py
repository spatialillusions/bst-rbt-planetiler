"""Prepare immutable candidate GEBCO bathymetry. Run under external heavy admission.

No OSM PBF is read. No accepted source or default is replaced. Each completed
stage has a content hash and is reusable only with exactly the same recipe.
"""
import argparse
import concurrent.futures
import hashlib
import inspect
import json
import math
import multiprocessing
import os
from pathlib import Path
import shutil
import sys
import time
import zipfile
import zlib
import numpy as np
import shapely
from osgeo import gdal, ogr
from lib import gebco_bathymetry as gb

gdal.UseExceptions(); ogr.UseExceptions()
gdal.SetCacheMax(128*1024*1024)
gdal.SetConfigOption('GDAL_NUM_THREADS','1')
SOURCE_SHA='39bb6eb45a785101da606749a00cf0ec3217f32160d25859b48fd5db9c6d9368'
SOURCE_BYTES=4241629269

def sha(path):
    with Path(path).open('rb') as stream: return hashlib.file_digest(stream,'sha256').hexdigest()

def save(path,value):
    temporary=path.with_name(path.name+'.partial')
    temporary.write_text(json.dumps(value,indent=2)+'\n',encoding='utf-8')
    os.replace(temporary,path)

def pin(path):
    path=Path(path).resolve(strict=True)
    return dict(path=str(path),bytes=path.stat().st_size,sha256=sha(path))

def verified_mask(path,layer,receipt):
    state=json.loads(receipt.read_text(encoding='utf-8'))
    expected_id='osm_ocean' if path.suffix=='.shp' else 'natural_earth_10m'
    if state.get('status')!='complete' or state.get('id')!=expected_id:
        raise ValueError('Completed correct ocean source receipt required')
    files=[path] if path.suffix!='.shp' else [path.with_suffix(s) for s in ('.shp','.shx','.dbf','.prj','.cpg')]
    result=[]
    for member in files:
        declared=[r for r in state['members'] if Path(r['path'].replace('\\','/')).name==member.name]
        if len(declared)!=1: raise ValueError('Ocean member not bound by receipt: '+str(member))
        crc=0; digest=hashlib.sha256(); size=0
        with member.open('rb') as stream:
            while block:=stream.read(8*1024*1024):
                crc=zlib.crc32(block,crc); digest.update(block); size+=len(block)
        row=declared[0]
        if size!=row['bytes'] or f'{crc:08x}'!=row['crc32']:
            raise ValueError('Ocean member receipt CRC/size differs: '+str(member))
        result.append(dict(path=str(member.resolve()),bytes=size,sha256=digest.hexdigest(),crc32=f'{crc:08x}'))
    ds=ogr.Open(str(path)); selected=ds.GetLayerByName(layer) if layer else ds.GetLayer(0)
    if selected is None or selected.GetSpatialRef().GetAuthorityCode(None)!='4326': raise ValueError('Ocean CRS/layer differs')
    if not any(r['sourceLayer']==selected.GetName() and r['featureCount']==selected.GetFeatureCount() for r in state['validations']):
        raise ValueError('Selected ocean layer not bound by receipt')
    # Optional spatial indexes are read by GDAL although absent in old source
    # receipts. Bind every observed index explicitly so it cannot change unseen.
    indexes=[pin(p) for suffix in ('.qix','.sbn','.sbx') if (p:=path.with_suffix(suffix)).exists()]
    return dict(path=str(path.resolve()),layer=selected.GetName(),receipt=pin(receipt),members=result,indexes=indexes)

def check_space(path,reserve):
    if shutil.disk_usage(path).free<reserve:
        raise RuntimeError('Actual free-space reserve violated: '+str(path))

def owned_lock(directory,identity):
    marker=directory/'owner.json'
    if marker.exists():
        if json.loads(marker.read_text())!=identity: raise ValueError('Directory ownership differs: '+str(directory))
    else:
        if any(directory.iterdir()): raise ValueError('Unowned nonempty directory: '+str(directory))
        with marker.open('x',encoding='utf-8') as stream: json.dump(identity,stream)
    handle=(directory/'producer.lock').open('a+b')
    if handle.tell()==0: handle.write(b'0'); handle.flush()
    handle.seek(0)
    if os.name=='nt':
        import msvcrt
        msvcrt.locking(handle.fileno(),msvcrt.LK_NBLCK,1)
    else:
        import fcntl
        fcntl.flock(handle.fileno(),fcntl.LOCK_EX|fcntl.LOCK_NB)
    return handle

def checkpoint(path,identity,build):
    receipt=path.with_name(path.name+'.json')
    if path.exists() and receipt.exists():
        old=json.loads(receipt.read_text(encoding='utf-8'))
        if old.get('identity')==identity and old['bytes']==path.stat().st_size and old['sha256']==sha(path):
            print(json.dumps(dict(stage='reuse',path=str(path))),flush=True); return old
        raise ValueError('Existing completed stage identity differs: '+str(path))
    partial=path.with_name(path.stem+'.partial'+path.suffix)
    if partial.exists(): partial.unlink()  # only this exact owned incomplete file
    more=build(partial) or {}
    if path.exists(): raise ValueError('Refusing to overwrite receiptless artifact: '+str(path))
    os.rename(partial,path)
    result=dict(identity=identity,**pin(path),**more); save(receipt,result)
    print(json.dumps(dict(stage='complete',path=str(path),**more)),flush=True)
    return result

def verify_tiff(path):
    ds=gdal.Open(str(path))
    if ds.RasterXSize!=21600 or ds.RasterYSize!=21600 or ds.RasterCount!=1:
        raise ValueError('Unexpected GEBCO dimensions')
    band=ds.GetRasterBand(1); gt=ds.GetGeoTransform()
    if band.DataType!=gdal.GDT_Int16 or band.GetNoDataValue()!=gb.NODATA or ds.GetMetadataItem('AREA_OR_POINT')!='Area':
        raise ValueError('Unexpected GEBCO signed/nodata semantics')
    if not math.isclose(gt[1],1/240,rel_tol=0,abs_tol=1e-12) or not math.isclose(gt[5],-1/240,rel_tol=0,abs_tol=1e-12) or gt[2]!=0 or gt[4]!=0:
        raise ValueError('Unexpected GEBCO pixel lattice')
    if ds.GetSpatialRef().GetAuthorityCode(None)!='4326': raise ValueError('GEBCO CRS changed')
    west=min((-180,-90,0,90),key=lambda x:abs(x-gt[0])); north=min((0,90),key=lambda x:abs(x-gt[3]))
    if abs(west-gt[0])>1e-10 or abs(north-gt[3])>1e-10: raise ValueError('Unexpected GEBCO extent')
    # GEBCO's southern TIFF header contains 1.89e-15 rather than exactly zero.
    # Canonicalize only that verified roundoff to the common global lattice.
    return (west,1/240,0,north,0,-1/240)

def masked_weighted(raw,mask_path,mask_layer,destination,work,reserve):
    gt=verify_tiff(raw); n=21600
    extent=(gt[0],gt[3]-90,gt[0]+90,gt[3])
    mask=work/(destination.stem+'-ocean.tif')
    try:
        gdal.Rasterize(str(mask),str(mask_path),format='GTiff',
            outputBounds=extent,width=n,height=n,outputSRS='EPSG:4326',
            outputType=gdal.GDT_Byte,burnValues=[1],layers=[mask_layer] if mask_layer else None,
            creationOptions=['TILED=YES','COMPRESS=DEFLATE','BIGTIFF=YES'])
        wet=gdal.Open(str(mask)); source=gdal.Open(str(raw))
        output=gdal.GetDriverByName('GTiff').Create(str(destination),n,n,2,gdal.GDT_Float32,
            options=['TILED=YES','COMPRESS=DEFLATE','PREDICTOR=3','BIGTIFF=YES','NUM_THREADS=1'])
        output.SetGeoTransform(gt); output.SetSpatialRef(gb.srs(4326))
        for y in range(0,n,128):
            check_space(work,reserve); height=min(128,n-y)
            data=source.ReadAsArray(0,y,n,height)
            supported=(wet.ReadAsArray(0,y,n,height)>0)&(data<0)&(data!=gb.NODATA)
            latitude=gt[3]+(np.arange(y,y+height)+.5)*gt[5]
            # Exact latitude-strip area, constant longitude factor cancels.
            area=(np.sin(np.radians(latitude+gt[1]/2))-np.sin(np.radians(latitude-gt[1]/2)))[:,None]
            weight=np.where(supported,area,0).astype('float32')
            output.GetRasterBand(1).WriteArray(-data.astype('float32')*weight,0,y)
            output.GetRasterBand(2).WriteArray(weight,0,y)
            if y%2048==0: print(json.dumps(dict(stage='weighted',file=raw.name,row=y,rows=n)),flush=True)
        output=None; source=None; wet=None
        return dict(geotransform=gt,maskSemantics='boolean ocean and valid negative elevation',
                    weight='exact geographic latitude-strip area')
    finally:
        if mask.exists(): mask.unlink()

def shard_job(job):
    """Top-level spawn-safe worker; all GDAL/OGR handles are process-local."""
    n=job['n']; x=job['x']; y=job['y']; width=job['width']; height=job['height']
    halo=job['halo']; sigma=job['sigma']; z=job['zoom']; sx=job['sx']; sy=job['sy']
    target=Path(job['target']); mask=job['mask']; reserve=job['reserve']
    phase=dict(value='checkpoint')
    def build(path):
        check_space(Path(job['work']),reserve); check_space(target.parent,reserve)
        started=time.monotonic()
        print(json.dumps(dict(stage='shard-start',zoom=z,shard=[sx,sy],latticeCells=n,pid=os.getpid())),flush=True)
        phase['value']='weighted-warp'
        values=gb.periodic_warp(job['mosaic'],n,x-halo,y-halo,width+2*halo,height+2*halo)
        warped=time.monotonic()
        phase['value']='normalized-gaussian'
        filtered=gb.surface(values[0],values[1],sigma)
        smoothed=time.monotonic()
        extent=gb.bounds(n,x,y,width,height)
        phase['value']='scalar-contours'
        rows=gb.contours(filtered,gb.bounds(n,x-halo,y-halo,width+2*halo,height+2*halo),shapely.box(*extent))
        contoured=time.monotonic()
        footprint=shapely.union_all([geometry for _,geometry in rows])
        phase['value']='ocean-domain'
        domain=gb.ocean_domain(Path(mask['path']),mask['layer'],extent,footprint=footprint)
        phase['value']='mask-clip'
        def alternate_domain():
            phase['value']='mask-clip-strict-superset'
            superset=shapely.buffer(footprint,.01)
            if not shapely.covers(superset,footprint): raise gb.CoverageError('Strict mask crop does not contain original footprint')
            return gb.ocean_domain(Path(mask['path']),mask['layer'],extent,footprint=superset)
        rows,fallback=gb.validated_clip(rows,domain,alternate_domain)
        masked=time.monotonic()
        core=filtered[halo:halo+height,halo:halo+width]
        class_areas={str(depth):sum(geometry.area for value,geometry in rows if value==depth) for depth in gb.DEPTHS}
        return dict(zoom=z,shard=[sx,sy],latticeCells=n,meanPitchCssPx=512*2**z/n,
            sigma=sigma,halo=halo,bounds3857=extent,scalarSupportedCells=int(np.count_nonzero(core!=gb.NODATA)),
            scalarUnknownCells=int(np.count_nonzero(core==gb.NODATA)),classAreas3857=class_areas,
            bathymetryOceanSupportArea3857=domain.area,maskClipFallback=fallback,**gb.write_shard(path,rows),seconds=time.monotonic()-started,
            stageSeconds=dict(warp=warped-started,smooth=smoothed-warped,contour=contoured-smoothed,
                              domainAndClip=masked-contoured,write=time.monotonic()-masked))
    try:return checkpoint(target,job['identity'],build)
    except Exception as failure:
        detail=dict(zoom=z,shard=[sx,sy],stage=phase['value'],error=repr(failure),identity=job['identity'])
        save(target.with_name(target.name+'.failure.json'),detail)
        print(json.dumps(dict(event='shard-failed',**detail)),flush=True)
        raise RuntimeError(f'GEBCO z{z}/{sx}/{sy} failed at {phase["value"]}: {failure}') from failure

def weighted_job(job):
    raw=Path(job['raw']); target=Path(job['target']); mask=job['mask']
    return checkpoint(target,job['identity'],lambda path:masked_weighted(
        raw,Path(mask['path']),mask['layer'],path,Path(job['work']),job['reserve']))

def run_jobs(worker,jobs,workers):
    """Bound queue; cancel unstarted on error and drain owners before returning."""
    if workers==1: return [worker(job) for job in jobs]
    output=[None]*len(jobs); cursor=0
    with concurrent.futures.ProcessPoolExecutor(max_workers=workers,mp_context=multiprocessing.get_context('spawn')) as pool:
        pending={}
        try:
            while cursor<len(jobs) or pending:
                while cursor<len(jobs) and len(pending)<2*workers:
                    pending[pool.submit(worker,jobs[cursor])]=cursor; cursor+=1
                done,_=concurrent.futures.wait(pending,return_when=concurrent.futures.FIRST_COMPLETED)
                for future in done: output[pending.pop(future)]=future.result()
        except BaseException:
            for future in pending: future.cancel()
            # Context manager joins running workers, preserving completed exact
            # checkpoints before the parent can release work/heavy admission.
            raise
    return output

def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source',type=Path,required=True)
    parser.add_argument('--ocean-low',type=Path,required=True)
    parser.add_argument('--ocean-low-layer',default='ne_50m_ocean')
    parser.add_argument('--ocean-high',type=Path,required=True)
    parser.add_argument('--ocean-low-receipt',type=Path,required=True)
    parser.add_argument('--ocean-high-receipt',type=Path,required=True)
    parser.add_argument('--work',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--zooms',default='0,1,2,3,4,5,6,7,8')
    parser.add_argument('--schedule',type=Path,help='JSON nine [mean-pitch-CSS-px,sigma-cells] pairs; candidate screening')
    parser.add_argument('--members',help='Comma-separated exact TIFF names for bounded qualification only')
    parser.add_argument('--shards',help='Comma-separated z:x:y shard indices for bounded qualification only')
    parser.add_argument('--shard-cells',type=int,default=1024)
    parser.add_argument('--workers',type=int,choices=range(1,5),default=1,help='Independent bounded weighted-member/shard processes, each with 128 MiB GDAL cache')
    parser.add_argument('--reserve-gib',type=float,default=100)
    parser.add_argument('--stage',choices=['extract','weighted','all'],default='all')
    args=parser.parse_args(argv)
    if args.schedule:
        schedule=json.loads(args.schedule.read_text())
        if len(schedule)!=9 or any(len(row)!=2 or not (0.5<=row[0]<=32) or not (0<=row[1]<=4) for row in schedule):
            parser.error('Invalid nine-tier schedule')
        gb.SCHEDULE=tuple(tuple(row) for row in schedule)
    if args.shard_cells<32 or args.shard_cells>4096: parser.error('shard-cells must be 32..4096')
    zooms=sorted(set(map(int,args.zooms.split(','))))
    for z in zooms: gb.lattice(z)
    args.work.mkdir(parents=True,exist_ok=True); args.output.mkdir(parents=True,exist_ok=True)
    locks=[owned_lock(args.work,dict(schema='bst.gebco-work/v1',sourceSha256=SOURCE_SHA))]
    reserve=int(args.reserve_gib*2**30); check_space(args.work,reserve); check_space(args.output,reserve)
    # External caller must hold admission for this full hash and all preparation.
    source=pin(args.source)
    if source['sha256']!=SOURCE_SHA or source['bytes']!=SOURCE_BYTES: raise ValueError('GEBCO source pin mismatch')
    masks={}
    for role,path,layer,receipt in [('low',args.ocean_low,args.ocean_low_layer,args.ocean_low_receipt),
                                    ('high',args.ocean_high,None,args.ocean_high_receipt)]:
        masks[role]=verified_mask(path,layer,receipt)
    recipe=dict(schema='bst.gebco-bathymetry-recipe/v1',source=source,masks=masks,
        schedule=gb.SCHEDULE,shardCells=args.shard_cells,code=[pin(Path(__file__)),pin(Path(gb.__file__))],
        runtime=dict(python=sys.version,gdal=gdal.VersionInfo(),numpy=np.__version__,shapely=shapely.__version__,geos=shapely.geos_version_string),
        selectedMembers=args.members,selectedShards=args.shards,zooms=zooms,
        scalar='valid-negative-elevation times native boolean ocean times latitude-strip-area',
        smoothing='finite separable Gaussian on sums/weights; original-support guard; periodic x; real polar neighbours')
    recipe=json.loads(json.dumps(recipe))
    fingerprint=hashlib.sha256(json.dumps(recipe,sort_keys=True).encode()).hexdigest()
    locks.append(owned_lock(args.output,dict(schema='bst.gebco-output/v1',recipeSha256=fingerprint)))
    recipe_path=args.work/('recipe-'+fingerprint+'.json')
    save(recipe_path,recipe)
    extracted=[]; documentation=[]
    with zipfile.ZipFile(args.source) as archive:
        for name in ('GEBCO_Grid_documentation.pdf','GEBCO_Grid_terms_of_use.pdf'):
            info=archive.getinfo(name)
            def extract_document(target):
                with archive.open(name) as stream,target.open('wb') as output:
                    shutil.copyfileobj(stream,output,1024*1024)
            record=checkpoint(args.output/name,dict(source=SOURCE_SHA,member=name,crc=info.CRC),extract_document)
            record=dict(record);record['path']=name;documentation.append(record)
        tiffs=sorted(info.filename for info in archive.infolist() if info.filename.lower().endswith('.tif'))
        if len(tiffs)!=8 or len(set(tiffs))!=8 or any(Path(p).name!=p for p in tiffs): raise ValueError('Unexpected eight GEBCO TIFF members')
        chosen=tiffs if not args.members else args.members.split(',')
        if not set(chosen)<=set(tiffs): raise ValueError('Unknown selected source member')
        for name in chosen:
            path=args.work/name; info=archive.getinfo(name)
            def extract(target):
                with archive.open(name) as src,target.open('wb') as dst:
                    while block:=src.read(8*1024*1024):
                        check_space(args.work,reserve); dst.write(block)
                gt=verify_tiff(target)
                return dict(zipCrc32=info.CRC,geotransform=gt)
            checkpoint(path,dict(source=SOURCE_SHA,member=name,crc=info.CRC),extract)
            extracted.append(path)
    slots=[verify_tiff(p)[::3] for p in extracted]
    if len(set(slots))!=len(extracted): raise ValueError('Duplicate decoded source grid slots')
    if args.stage=='extract': return
    mosaics={}
    for role in sorted({'low' if z<=4 else 'high' for z in zooms}):
        files=[]; mask=masks[role]; weighted_jobs=[]
        weighted_identity=dict(schema='bst.gebco-weighted/v1',source=SOURCE_SHA,mask=mask,
            implementation=hashlib.sha256(inspect.getsource(masked_weighted).encode()).hexdigest(),
            gdal=gdal.VersionInfo(),numpy=np.__version__)
        weighted_key=hashlib.sha256(json.dumps(weighted_identity,sort_keys=True).encode()).hexdigest()
        for raw in extracted:
            target=args.work/(role+'-'+weighted_key[:16]+'-'+raw.name)
            weighted_jobs.append(dict(target=str(target),raw=str(raw),mask=mask,work=str(args.work),reserve=reserve,
                identity=dict(weighted=weighted_key,source=sha(raw))))
            files.append(str(target))
        run_jobs(weighted_job,weighted_jobs,args.workers)
        vrt=args.work/(role+'.vrt'); ds=gdal.BuildVRT(str(vrt),files); ds=None
        mosaics[role]=str(vrt)
    if args.stage=='weighted': return
    selected=None if not args.shards else {tuple(map(int,item.split(':'))) for item in args.shards.split(',')}
    jobs=[]; resolved=set()
    for z in zooms:
        n,step,sigma=gb.lattice(z); size=args.shard_cells; halo=math.ceil(4*sigma)+3
        role='low' if z<=4 else 'high'; mask=masks[role]
        for sy,y in enumerate(range(0,n,size)):
            for sx,x in enumerate(range(0,n,size)):
                if selected is not None and (z,sx,sy) not in selected: continue
                resolved.add((z,sx,sy))
                width=min(size,n-x); height=min(size,n-y)
                target=args.output/f'z{z}-{sx}-{sy}.gpkg'
                jobs.append(dict(n=n,x=x,y=y,width=width,height=height,halo=halo,sigma=sigma,zoom=z,sx=sx,sy=sy,
                    target=str(target),mask=mask,reserve=reserve,work=str(args.work),mosaic=mosaics[role],
                    identity=dict(recipe=fingerprint,zoom=z,x=sx,y=sy)))
    if not jobs or selected is not None and resolved!=selected: raise ValueError('Selected shard inventory unresolved or empty')
    outputs=run_jobs(shard_job,jobs,args.workers)
    tiers=[]
    for z in zooms:
        shards=[row for row in outputs if row['zoom']==z]
        if not shards: continue
        def consolidate(path):
            for index,row in enumerate(shards):
                check_space(args.output,reserve)
                options=dict(format='GPKG',layerName='bathymetry_polygon') if index==0 else dict(accessMode='append',layerName='bathymetry_polygon')
                result=gdal.VectorTranslate(str(path),row['path'],**options)
                if result is None: raise RuntimeError('Tier consolidation failed')
                result=None
            return dict(zoom=z,shards=len(shards),features=sum(row['features'] for row in shards),vertices=sum(row['vertices'] for row in shards),
                classAreas3857={str(depth):sum(row['classAreas3857'][str(depth)] for row in shards) for depth in gb.DEPTHS})
        tier=checkpoint(args.output/f'z{z}.gpkg',dict(recipe=fingerprint,shards=[row['sha256'] for row in shards]),consolidate)
        tier=dict(tier); tier['path']=Path(tier['path']).name
        tiers.append(tier)
    manifest=dict(schema='bst.gebco-bathymetry/v1',status='candidate',fingerprint=fingerprint,
        coverage='global' if not args.members and not args.shards and zooms==list(range(9)) else 'bounded',recipe=recipe,outputs=tiers,
        layer='bathymetry_polygon',routing='Each output is visible at its exact zoom only',documentation=documentation,
        thresholds=gb.DEPTHS,depthMax='next threshold; absent for terminal class',
        attribution='GEBCO Compilation Group (2026) GEBCO 2026 Grid; Natural Earth; © OpenStreetMap contributors (ODbL)',
        doi='10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa',
        limitations='Generalized basemap derivative, not for navigation or safety at sea. GEBCO ice surface elevation; local vertical datums vary. Detailed ocean support does not reach the southern geographic pole.',
        qualification='Candidate only. Independent MVT topology, seam, byte-size and browser review required.')
    manifest_path=args.output/'manifest.json'
    if manifest_path.exists():
        if json.loads(manifest_path.read_text())!=json.loads(json.dumps(manifest)):
            raise ValueError('Immutable manifest already exists with different contents')
    else: save(manifest_path,manifest)

if __name__=='__main__': main()
