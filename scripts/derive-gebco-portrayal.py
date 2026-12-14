"""Derive optional shared-edge portrayal from verified GEBCO vector artifacts.

No native raster read, OSM traversal or default replacement. Caller owns heavy
admission; completed original static tiers are the only data prerequisite.
"""
import argparse
import contextlib
import ctypes
import importlib
import json
import math
import os
from pathlib import Path
import shutil
import time
import numpy as np
import shapely
from osgeo import gdal,ogr,osr
from lib import gebco_bathymetry as gb
from lib import gebco_portrayal as portrayal
base=importlib.import_module('prepare-gebco-bathymetry')
gdal.UseExceptions();ogr.UseExceptions()

@contextlib.contextmanager
def read_guard(path):
    before=path.stat();handle=None
    if os.name=='nt':
        kernel=ctypes.WinDLL('kernel32',use_last_error=True)
        kernel.CreateFileW.argtypes=[ctypes.c_wchar_p,ctypes.c_uint32,ctypes.c_uint32,ctypes.c_void_p,ctypes.c_uint32,ctypes.c_uint32,ctypes.c_void_p]
        kernel.CreateFileW.restype=ctypes.c_void_p
        kernel.CloseHandle.argtypes=[ctypes.c_void_p];kernel.CloseHandle.restype=ctypes.c_int
        handle=kernel.CreateFileW(str(path),0x80000000,1,None,3,0x80,None)
        if handle==ctypes.c_void_p(-1).value: raise ctypes.WinError(ctypes.get_last_error())
    try:
        yield
        after=path.stat()
        if (before.st_dev,before.st_ino,before.st_size,before.st_mtime_ns)!=(after.st_dev,after.st_ino,after.st_size,after.st_mtime_ns):
            raise ValueError('Frozen parent input changed: '+str(path))
    finally:
        if handle is not None: kernel.CloseHandle(handle)

def remove_retraced_normalization_wires(value):
    """Remove only exact twice-traversed zero-area wires after grid normalization.

    This cannot be used to fill a gap or move a shoreline. Every lost segment
    must have equal forward/backward coverage in the original ring edges, and
    the repaired polygon boundary must add no segment.
    """
    repaired=shapely.union_all(gb.polygonal(shapely.make_valid(value,method='linework')))
    if not repaired.is_valid:raise ValueError('Normalized polygon repair invalid')
    source=shapely.union_all(shapely.get_parts(value.boundary));target=repaired.boundary
    if not shapely.difference(target,source).is_empty:raise ValueError('Normalization repair added a boundary')
    lost=shapely.difference(source,target)
    if lost.is_empty:return repaired
    segments=[]
    for polygon in gb.polygonal(value):
        for ring in [polygon.exterior,*polygon.interiors]:
            points=list(ring.coords)
            segments.extend((a,b,shapely.LineString([a,b])) for a,b in zip(points,points[1:]) if a!=b)
    for line in shapely.get_parts(shapely.line_merge(lost)):
        if line.geom_type!='LineString':raise ValueError('Normalization repair lost non-wire support')
        points=list(line.coords)
        for a,b in zip(points,points[1:]):
            piece=shapely.LineString([a,b]);forward=backward=0
            for c,d,edge in segments:
                if edge.covers(piece):
                    direction=(b[0]-a[0])*(d[0]-c[0])+(b[1]-a[1])*(d[1]-c[1])
                    if direction>0:forward+=1
                    elif direction<0:backward+=1
            if not forward or forward!=backward:raise ValueError('Normalization repair removed a non-retraced boundary')
    return repaired


def normalize_shared_cut_junctions(rows,extent,lines,report):
    """Share projected cut crossings within the declared 1µm CRS roundtrip bound."""
    epsilon=1e-6;maps={};maximum=0;changed=0;area=0
    boundaries=[sorted(set((extent[0],extent[2],*lines[0]))),sorted(set((extent[1],extent[3],*lines[1])))]
    for axis in (0,1):
        for boundary in boundaries[axis]:
            values=[]
            for _,g in rows:
                c=shapely.get_coordinates(g);values.extend(c[c[:,axis]==boundary,1-axis].tolist())
            ordered=sorted(set(values));mapping={};anchor=None
            for value in ordered:
                if anchor is None or value-anchor>epsilon:anchor=value
                if value!=anchor:mapping[value]=anchor
            if mapping:maps[(axis,boundary)]=mapping
    if not maps:return rows
    result=[]
    for depth,g in rows:
        def normalize(c):
            c=c.copy()
            for (axis,boundary),mapping in maps.items():
                selected=np.where(c[:,axis]==boundary)[0]
                for index in selected:
                    old=c[index,1-axis]
                    if old in mapping:c[index,1-axis]=mapping[old]
            return c
        raw=shapely.transform(g,normalize)
        if shapely.equals_exact(g,raw,0):result.append((depth,g));continue
        delta=np.max(np.abs(shapely.get_coordinates(g)-shapely.get_coordinates(raw)))
        if delta>epsilon:raise ValueError('Projected shared crossing exceeds declared CRS normalization bound')
        try:fixed=gb.point_touch_coverage(raw)
        except ValueError:fixed=remove_retraced_normalization_wires(raw)
        difference=shapely.symmetric_difference(g,fixed).area
        # A physical bound, derived from the declared coordinate movement and
        # polygon perimeter, rather than a new absolute-bit acceptance gate.
        bound=(g.length+fixed.length)*epsilon+max(g.area,fixed.area)*1e-14
        if difference>bound:raise ValueError('Shared crossing normalization changed meaningful area')
        maximum=max(maximum,float(delta));area+=difference;changed+=1
        result.extend((depth,part) for part in gb.polygonal(fixed))
    report.update(sharedCutNormalizedFeatures=changed,maximumProjectedJunctionMovementMetres=maximum,
        summedFeatureSymmetricDifferenceArea3857=area,coordinateBoundMetres=epsilon)
    return result


def read_rows(path,extent,with_count=False,normalization_lines=None,normalization_report=None):
    ds=ogr.Open(str(path));layer=ds.GetLayerByName('bathymetry_polygon')
    if layer is None or layer.GetSpatialRef().GetAuthorityCode(None)!='4326': raise ValueError('Parent tier schema/CRS differs')
    inverse=osr.CoordinateTransformation(gb.srs(3857),gb.srs(4326))
    lo=inverse.TransformPoint(extent[0],extent[1]);hi=inverse.TransformPoint(extent[2],extent[3])
    layer.SetSpatialFilterRect(lo[0]-1e-8,lo[1]-1e-8,hi[0]+1e-8,hi[1]+1e-8)
    project=osr.CoordinateTransformation(gb.srs(4326),gb.srs(3857));rows=[];owned=0
    for feature in layer:
        depth=feature.GetField('depth')
        if depth not in gb.DEPTHS: raise ValueError('Parent depth schema differs')
        expected=None if depth==10000 else 1000 if depth==200 else depth+1000
        if feature.GetField('depth_max')!=expected: raise ValueError('Parent depth_max differs')
        geometry=feature.GetGeometryRef().Clone();geometry.Transform(project)
        value=shapely.from_wkb(bytes(geometry.ExportToWkb()))
        point=shapely.point_on_surface(value)
        # Parent tiers preserve original shard fragments. Assign them once by
        # deterministic half-open interior ownership, without clipping nearby
        # fragments into nanometre-wide strips after the CRS round trip.
        if not (extent[0]<=point.x<extent[2] and extent[1]<point.y<=extent[3]): continue
        box=value.bounds;epsilon=1e-6
        if box[0]<extent[0]-epsilon or box[1]<extent[1]-epsilon or box[2]>extent[2]+epsilon or box[3]>extent[3]+epsilon:
            raise ValueError('Parent feature crosses its declared original shard')
        def normalize(coordinates):
            result=coordinates.copy()
            for axis,limits in ((0,(extent[0],extent[2])),(1,(extent[1],extent[3]))):
                if normalization_lines is not None:limits=tuple(limits)+tuple(normalization_lines[axis])
                for boundary in limits:
                    result[np.abs(result[:,axis]-boundary)<=epsilon,axis]=boundary
            return result
        normalized=shapely.transform(value,normalize)
        try:value=gb.point_touch_coverage(normalized)
        except ValueError:
            if normalization_lines is None or not value.is_valid:raise
            value=remove_retraced_normalization_wires(normalized)
        rows.extend((depth,part) for part in gb.polygonal(value));owned+=1
    ds=None
    if normalization_lines is not None:
        rows=normalize_shared_cut_junctions(rows,extent,normalization_lines,normalization_report if normalization_report is not None else {})
    if rows and not shapely.coverage_is_valid(np.array([g for _,g in rows],dtype=object)):
        raise ValueError('Reconstructed original shard coverage invalid')
    return (rows,owned) if with_count else rows

def derive_job(job):
    target=Path(job['target'])
    def build(path):
        base.check_space(target.parent,job['reserve']);started=time.monotonic()
        rows,source_features=read_rows(Path(job['parentTier']),job['extent'],with_count=True);read=time.monotonic()
        output,stats=portrayal.simplify_coverage(rows,job['extent'],job['toleranceMetres'],job['fringeMetres'])
        simplified=time.monotonic()
        return dict(zoom=job['zoom'],shard=job['shard'],bounds3857=job['extent'],parentFeatures=source_features,**stats,
            **gb.write_shard(path,output),classAreas3857={str(depth):sum(g.area for d,g in output if d==depth) for depth in gb.DEPTHS},
            seconds=time.monotonic()-started,stageSeconds=dict(read=read-started,simplify=simplified-read,write=time.monotonic()-simplified))
    return base.checkpoint(target,job['identity'],build)

def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--parent-manifest',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--tolerance-css-pixels',type=float,required=True,choices=(3.,5.))
    parser.add_argument('--allow-bounded',action='store_true')
    parser.add_argument('--workers',type=int,choices=range(1,5),default=1)
    parser.add_argument('--reserve-gib',type=float,default=100)
    args=parser.parse_args(argv);parent=args.parent_manifest.resolve(strict=True)
    args.output.mkdir(parents=True,exist_ok=True);reserve=int(args.reserve_gib*2**30)
    base.check_space(args.output,reserve)
    with contextlib.ExitStack() as stack:
        stack.enter_context(read_guard(parent));state=json.loads(parent.read_text(encoding='utf-8'))
        if state.get('schema')!='bst.gebco-bathymetry/v1' or state.get('status')!='candidate': raise ValueError('GEBCO parent artifact required')
        if state.get('coverage')!='global' and not args.allow_bounded: raise ValueError('Bounded parent requires explicit --allow-bounded')
        source_recipe=state['recipe']
        if 'schedule' not in source_recipe or 'shardCells' not in source_recipe: raise ValueError('Original scalar-shard recipe required')
        source_sha=base.sha(parent)
        recipe=dict(schema='bst.gebco-portrayal-recipe/v1',parentManifestSha256=source_sha,parentRecipeFingerprint=state['fingerprint'],
            method='GEOS coverage_simplify Visvalingam shared interior edges; simplify_boundary=false; original fringe retained',
            highZooms=[6,7,8],toleranceCssPixels=args.tolerance_css_pixels,
            fringeCssPixels=args.tolerance_css_pixels+10,
            toleranceSemantics='Visvalingam area-length scale, not a maximum displacement guarantee',
            code=[dict(name=Path(p).name,sha256=base.sha(p)) for p in (Path(__file__),Path(portrayal.__file__),Path(gb.__file__))],
            runtime=dict(gdal=gdal.VersionInfo(),shapely=shapely.__version__,geos=shapely.geos_version_string),
            sourceRecipe=source_recipe)
        recipe['parentRead']='half-open representative-point assignment of preserved shard fragments; only ≤1µm boundary-roundoff snap'
        fingerprint=__import__('hashlib').sha256(json.dumps(recipe,sort_keys=True).encode()).hexdigest()
        lock=base.owned_lock(args.output,dict(schema='bst.gebco-portrayal-output/v1',recipeSha256=fingerprint))
        stack.callback(lock.close)
        tier_sources={};documents=[];outputs=[]
        def verify(row):
            member=Path(row['path'])
            if member.is_absolute() or len(member.parts)!=1: raise ValueError('Parent members must be portable basenames')
            path=(parent.parent/member).resolve(strict=True)
            if path.parent!=parent.parent: raise ValueError('Parent member escapes root')
            stack.enter_context(read_guard(path))
            if path.stat().st_size!=row['bytes'] or base.sha(path)!=row['sha256']: raise ValueError('Parent member digest differs')
            return path
        def copy(row):
            source=verify(row);target=args.output/source.name
            def build(path):
                with source.open('rb') as src,path.open('wb') as dst:
                    while block:=src.read(8*1024*1024): base.check_space(args.output,reserve);dst.write(block)
            record=base.checkpoint(target,dict(parentSha256=row['sha256']),build)
            if record['sha256']!=row['sha256']: raise ValueError('Unchanged parent member copy differs')
            result=dict(row);result['path']=target.name;return result
        seen=set()
        for row in state['outputs']:
            z=row['zoom']
            if z not in range(9) or z in seen: raise ValueError('Invalid parent tier inventory')
            seen.add(z)
            if z<6: outputs.append(copy(row))
            else: tier_sources[z]=(row,verify(row))
        if state['coverage']=='global' and seen!=set(range(9)): raise ValueError('Global parent requires complete nine-tier inventory')
        for row in state.get('documentation',[]): documents.append(copy(row))
        selected=None if not source_recipe.get('selectedShards') else {tuple(map(int,item.split(':'))) for item in source_recipe['selectedShards'].split(',')}
        jobs=[]
        for z,(record,path) in sorted(tier_sources.items()):
            pitch=source_recipe['schedule'][z][0];n=math.ceil(512*2**z/pitch);size=source_recipe['shardCells']
            metres=2*gb.A/(512*2**z)
            for sy,y in enumerate(range(0,n,size)):
                for sx,x in enumerate(range(0,n,size)):
                    if selected is not None and (z,sx,sy) not in selected: continue
                    extent=gb.bounds(n,x,y,min(size,n-x),min(size,n-y))
                    jobs.append(dict(parentTier=str(path),target=str(args.output/f'z{z}-{sx}-{sy}.gpkg'),zoom=z,shard=[sx,sy],
                        extent=extent,reserve=reserve,toleranceMetres=args.tolerance_css_pixels*metres,
                        fringeMetres=(args.tolerance_css_pixels+10)*metres,
                        identity=dict(recipe=fingerprint,parentTierSha256=record['sha256'],zoom=z,shard=[sx,sy],selection='indexed-parent-tier clipped to original canonical scalar core')))
        if not jobs: raise ValueError('No high-zoom parent shards selected')
        shards=base.run_jobs(derive_job,jobs,args.workers)
        for z in sorted(tier_sources):
            selected_rows=[row for row in shards if row['zoom']==z]
            if len(selected_rows)!=tier_sources[z][0]['shards']: raise ValueError('Parent high-tier shard inventory differs')
            if sum(row['parentFeatures'] for row in selected_rows)!=tier_sources[z][0]['features']:
                raise ValueError('Parent feature ownership is incomplete or duplicated')
            def consolidate(path):
                for index,row in enumerate(selected_rows):
                    base.check_space(args.output,reserve)
                    result=gdal.VectorTranslate(str(path),row['path'],**(dict(format='GPKG',layerName='bathymetry_polygon') if index==0 else dict(accessMode='append',layerName='bathymetry_polygon')))
                    if result is None: raise RuntimeError('Derived tier consolidation failed')
                    result=None
                return dict(zoom=z,shards=len(selected_rows),features=sum(row['features'] for row in selected_rows),vertices=sum(row['vertices'] for row in selected_rows),
                    verticesBefore=sum(row['verticesBefore'] for row in selected_rows),
                    classAreas3857={str(depth):sum(row['classAreas3857'][str(depth)] for row in selected_rows) for depth in gb.DEPTHS})
            tier=base.checkpoint(args.output/f'z{z}.gpkg',dict(recipe=fingerprint,shards=[row['sha256'] for row in selected_rows]),consolidate)
            tier=dict(tier);tier['path']=Path(tier['path']).name;outputs.append(tier)
        manifest=dict(state);manifest.update(fingerprint=fingerprint,recipe=recipe,outputs=sorted(outputs,key=lambda r:r['zoom']),documentation=documents,
            sourceParent=dict(manifestSha256=source_sha,recipeFingerprint=state['fingerprint'],manifest=state),
            qualification='Candidate portrayal derivative; independent encoded coverage/full buffers/size/transects/browser review required.')
        path=args.output/'manifest.json'
        if path.exists():
            if json.loads(path.read_text())!=json.loads(json.dumps(manifest)): raise ValueError('Immutable derivative manifest differs')
        else: base.save(path,manifest)

if __name__=='__main__':main()
