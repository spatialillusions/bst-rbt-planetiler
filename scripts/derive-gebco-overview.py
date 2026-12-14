"""Derive an optional inward-only GEBCO overview portrayal from verified vector tiers.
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
parent_reader=importlib.import_module('derive-gebco-portrayal')
read_guard=parent_reader.read_guard
read_rows=parent_reader.read_rows

def derive_job(job):
    target=Path(job['target'])
    def build(path):
        base.check_space(target.parent,job['reserve']);started=time.monotonic()
        normalization={}
        rows,source_features=read_rows(Path(job['parentTier']),job['extent'],with_count=True,normalization_lines=job['parentGridLines'],normalization_report=normalization);read=time.monotonic()
        output,stats=portrayal.conservative_overview(rows,job['zoom'])
        simplified=time.monotonic()
        return dict(zoom=job['zoom'],shard=job['shard'],bounds3857=job['extent'],parentFeatures=source_features,projectionNormalization=normalization,**stats,
            **gb.write_shard(path,output),classAreas3857={str(depth):sum(g.area for d,g in output if d==depth) for depth in gb.DEPTHS},
            seconds=time.monotonic()-started,stageSeconds=dict(read=read-started,simplify=simplified-read,write=time.monotonic()-simplified))
    return base.checkpoint(target,job['identity'],build)

def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--parent-manifest',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--zooms',default='0',help='Explicit subset of 0,1,2,3; initial bounded qualification defaults to z0')
    parser.add_argument('--allow-bounded',action='store_true')
    parser.add_argument('--workers',type=int,choices=range(1,5),default=1)
    parser.add_argument('--reserve-gib',type=float,default=100)
    args=parser.parse_args(argv);parent=args.parent_manifest.resolve(strict=True)
    zooms=sorted(set(int(z) for z in args.zooms.split(',')))
    if not zooms or any(z not in range(4) for z in zooms):raise ValueError('Conservative overview requires explicit z0–3 subset')
    if args.workers!=1:raise ValueError('Whole-tier conservative stage currently requires --workers=1 for bounded peak memory')
    args.output.mkdir(parents=True,exist_ok=True);reserve=int(args.reserve_gib*2**30)
    base.check_space(args.output,reserve)
    with contextlib.ExitStack() as stack:
        stack.enter_context(read_guard(parent));state=json.loads(parent.read_text(encoding='utf-8'))
        if state.get('schema')!='bst.gebco-bathymetry/v1' or state.get('status')!='candidate': raise ValueError('GEBCO parent artifact required')
        if state.get('coverage')!='global' and not args.allow_bounded: raise ValueError('Bounded parent requires explicit --allow-bounded')
        source_recipe=state['recipe']
        while 'sourceRecipe' in source_recipe:source_recipe=source_recipe['sourceRecipe']
        if 'schedule' not in source_recipe or 'shardCells' not in source_recipe: raise ValueError('Original scalar-shard recipe required')
        source_sha=base.sha(parent)
        recipe=dict(schema='bst.gebco-conservative-overview-recipe/v1',parentManifestSha256=source_sha,parentRecipeFingerprint=state['fingerprint'],
            method='0.5 CSS wholly-wet cells; all-four-cell corners; interpolated guard; 0.25 CSS inward DP; 1 CSS canonical cut collars; 3 CSS shared interior simplification',
            overviewZooms=zooms,supportSpacingCss=.5,guardEpsilonCss=.25,internalToleranceCss=3,cutCollarCss=1,
            memory='one global overview tier at a time; max8192² plus 8-cell periodic halo; single worker',
            toleranceSemantics='Visvalingam area-length scale, not a maximum displacement guarantee',
            code=[dict(name=Path(p).name,sha256=base.sha(p)) for p in (Path(__file__),Path(parent_reader.__file__),Path(portrayal.__file__),Path(gb.__file__),Path(base.__file__))],
            runtime=dict(gdal=gdal.VersionInfo(),shapely=shapely.__version__,geos=shapely.geos_version_string),
            sourceRecipe=source_recipe)
        recipe['parentRead']='half-open representative-point assignment of preserved shard fragments; only â‰¤1Âµm boundary-roundoff snap'
        fingerprint=__import__('hashlib').sha256(json.dumps(recipe,sort_keys=True).encode()).hexdigest()
        lock=base.owned_lock(args.output,dict(schema='bst.gebco-conservative-overview-output/v1',recipeSha256=fingerprint))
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
            if z not in zooms: outputs.append(copy(row))
            else: tier_sources[z]=(row,verify(row))
        if state['coverage']=='global' and seen!=set(range(9)): raise ValueError('Global parent requires complete nine-tier inventory')
        for row in state.get('documentation',[]): documents.append(copy(row))
        if source_recipe.get('selectedShards') or source_recipe.get('selectedMembers'):
            raise ValueError('Conservative overview requires complete global-spatial parent tiers')
        if set(tier_sources)!=set(zooms):raise ValueError('Requested overview tier missing')
        jobs=[]
        for z,(record,path) in sorted(tier_sources.items()):
            n=math.ceil(512*2**z/source_recipe['schedule'][z][0]);step=source_recipe['shardCells']
            positions=[-gb.A+2*gb.A*k/n for k in range(step,n,step)]
            jobs.append(dict(parentTier=str(path),target=str(args.output/f'z{z}-overview.gpkg'),zoom=z,shard=[0,0],
                extent=(-gb.A,-gb.A,gb.A,gb.A),reserve=reserve,parentGridLines=[positions,[-p for p in positions]],
                identity=dict(recipe=fingerprint,parentTierSha256=record['sha256'],zoom=z,selection='complete verified parent tier; globally aligned periodic support')))
        shards=base.run_jobs(derive_job,jobs,args.workers)
        for z in sorted(tier_sources):
            selected_rows=[row for row in shards if row['zoom']==z]
            if len(selected_rows)!=1: raise ValueError('Incomplete overview tier')
            if sum(row['parentFeatures'] for row in selected_rows)!=tier_sources[z][0]['features']:
                raise ValueError('Complete parent-tier feature inventory differs')
            def consolidate(path):
                for index,row in enumerate(selected_rows):
                    base.check_space(args.output,reserve)
                    result=gdal.VectorTranslate(str(path),row['path'],**(dict(format='GPKG',layerName='bathymetry_polygon') if index==0 else dict(accessMode='append',layerName='bathymetry_polygon')))
                    if result is None: raise RuntimeError('Derived tier consolidation failed')
                    result=None
                return dict(zoom=z,shards=1,parentShards=tier_sources[z][0]['shards'],features=sum(row['features'] for row in selected_rows),vertices=sum(row['vertices'] for row in selected_rows),
                    verticesBefore=sum(row['verticesBefore'] for row in selected_rows),
                    classAreas3857={str(depth):sum(row['classAreas3857'][str(depth)] for row in selected_rows) for depth in gb.DEPTHS})
            tier=base.checkpoint(args.output/f'z{z}.gpkg',dict(recipe=fingerprint,shards=[row['sha256'] for row in selected_rows]),consolidate)
            tier=dict(tier);tier['path']=Path(tier['path']).name;outputs.append(tier)
        manifest=dict(state);manifest.update(fingerprint=fingerprint,recipe=recipe,outputs=sorted(outputs,key=lambda r:r['zoom']),documentation=documents,
            sourceParent=dict(manifestSha256=source_sha,recipeFingerprint=state['fingerprint'],manifest=state),
            qualification='Candidate inward-only overview; independent encoded containment, full buffers, ring limits, sizes, shelf losses and browser review required.')
        path=args.output/'manifest.json'
        if path.exists():
            if json.loads(path.read_text())!=json.loads(json.dumps(manifest)): raise ValueError('Immutable derivative manifest differs')
        else: base.save(path,manifest)
if __name__=='__main__':main()
