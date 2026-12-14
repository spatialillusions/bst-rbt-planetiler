"""Assemble an explicit candidate z0–3 overview / z4–8 static tier composition.

Copies verified static products only; no raster, OSM or geometry work. Neither
the input artifacts nor any approved/default selector is modified.
"""
import argparse
import contextlib
import hashlib
import importlib
import json
from pathlib import Path
derivative=importlib.import_module('derive-gebco-portrayal')
base=derivative.base

def content(value):
    if isinstance(value,dict):return {k:content(v) for k,v in value.items() if k!='path'}
    if isinstance(value,list):return [content(v) for v in value]
    return value

def source_recipe(state):
    recipe=state['recipe']
    while 'sourceRecipe' in recipe:recipe=recipe['sourceRecipe']
    return recipe

def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-manifest',type=Path,required=True)
    parser.add_argument('--overview-manifest',type=Path,required=True)
    parser.add_argument('--output',type=Path,required=True)
    parser.add_argument('--reserve-gib',type=float,default=100)
    args=parser.parse_args(argv);reserve=int(args.reserve_gib*2**30)
    args.output.mkdir(parents=True,exist_ok=True);base.check_space(args.output,reserve)
    with contextlib.ExitStack() as stack:
        parents=[]
        for path in (args.base_manifest,args.overview_manifest):
            path=path.resolve(strict=True);stack.enter_context(derivative.read_guard(path))
            state=json.loads(path.read_text(encoding='utf-8'))
            if state.get('schema')!='bst.gebco-bathymetry/v1' or state.get('status')!='candidate':raise ValueError('Candidate GEBCO parent required')
            parents.append((path,state,base.sha(path)))
        normal,overview=parents;normal_recipe=source_recipe(normal[1]);overview_recipe=source_recipe(overview[1])
        for key in ('source','masks','scalar'):
            if not normal_recipe.get(key) or content(normal_recipe[key])!=content(overview_recipe.get(key)):
                raise ValueError('Composition changes underlying source, ocean masks or native scalar semantics: '+key)
        if normal[1].get('coverage')!='global' or sorted(row['zoom'] for row in normal[1]['outputs'])!=list(range(9)):
            raise ValueError('Base must contain all nine unrestricted global tiers')
        if sorted(row['zoom'] for row in overview[1]['outputs'])!=list(range(4)) or overview_recipe.get('selectedMembers') or overview_recipe.get('selectedShards'):
            raise ValueError('Overview must contain exactly z0–3 with unrestricted global spatial coverage')
        if any(normal[1].get(key)!=overview[1].get(key) for key in ('layer','thresholds','depthMax','doi')):
            raise ValueError('Composition layer/depth/DOI contract differs')
        for row in overview[1]['outputs']:
            z=row['zoom'];n=__import__('math').ceil(512*2**z/overview_recipe['schedule'][z][0])
            if row['shards']!=__import__('math').ceil(n/overview_recipe['shardCells'])**2:
                raise ValueError('Overview has incomplete global shard coverage')
        lineage={str(row['zoom']):dict(parentManifestSha256=sha,parentRecipeFingerprint=state['fingerprint'],parentTierSha256=row['sha256'])
            for path,state,sha in parents for row in state['outputs'] if (sha==normal[2] and row['zoom']>=4) or (sha==overview[2] and row['zoom']<=3)}
        if len(lineage)!=9:raise ValueError('Exact nine-tier composition lineage required')
        recipe=dict(schema='bst.gebco-tier-composition/v1',method='exact per-zoom verified static byte copies',
            lineage=lineage,sourceRecipe=normal_recipe,codeSha256=base.sha(Path(__file__)))
        fingerprint=hashlib.sha256(json.dumps(recipe,sort_keys=True).encode()).hexdigest()
        owner=base.owned_lock(args.output,dict(schema='bst.gebco-composition-output/v1',recipeSha256=fingerprint));stack.callback(owner.close)
        def copy(parent,row):
            member=Path(row['path'])
            if member.is_absolute() or len(member.parts)!=1:raise ValueError('Portable parent basename required')
            path=(parent/member).resolve(strict=True)
            if path.parent!=parent:raise ValueError('Parent member escapes artifact root')
            stack.enter_context(derivative.read_guard(path))
            if path.stat().st_size!=row['bytes'] or base.sha(path)!=row['sha256']:raise ValueError('Parent member digest differs')
            def build(target):
                with path.open('rb') as src,target.open('wb') as dst:
                    while block:=src.read(8*1024*1024):base.check_space(args.output,reserve);dst.write(block)
            recorded=base.checkpoint(args.output/member,dict(composition=fingerprint,parentSha256=row['sha256']),build)
            if recorded['sha256']!=row['sha256']:raise ValueError('Static tier copy differs')
            result=dict(row);result['path']=member.name;return result
        outputs=[]
        for z in range(9):
            path,state,_=overview if z<=3 else normal
            row=next(row for row in state['outputs'] if row['zoom']==z);outputs.append(copy(path.parent,row))
        documents=[copy(normal[0].parent,row) for row in normal[1].get('documentation',[])]
        result=dict(normal[1]);result.update(fingerprint=fingerprint,recipe=recipe,outputs=outputs,documentation=documents,
            sourceParents=[dict(manifestSha256=sha,recipeFingerprint=state['fingerprint'],selectedZooms=list(range(4,9)) if index==0 else list(range(4)),manifest=state)
                for index,(path,state,sha) in enumerate(parents)],
            qualification='Candidate tier composition; validate actual final encoded global coverage/seams/zoom transitions/bytes/browser before approval')
        manifest=args.output/'manifest.json'
        if manifest.exists():
            if json.loads(manifest.read_text())!=json.loads(json.dumps(result)):raise ValueError('Immutable composition manifest differs')
        else:base.save(manifest,result)

if __name__=='__main__':main()
