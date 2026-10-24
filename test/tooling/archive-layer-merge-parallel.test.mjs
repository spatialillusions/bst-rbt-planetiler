import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { gzipSync } from 'node:zlib';
import { mergeArchives } from '../../scripts/lib/archive-layer-merge.mjs';
import { mergeArchivesParallel } from '../../scripts/lib/archive-layer-merge-parallel.mjs';
import { generatedPath, repositoryRoot } from '../../scripts/lib/output-path.mjs';

function tile(name) {
  const bytes=Buffer.from(name),layer=Buffer.concat([Buffer.from([10,bytes.length]),bytes,Buffer.from([18,9,8,1,24,1,34,3,9,20,40,40,128,32,120,2])]);
  return gzipSync(Buffer.concat([Buffer.from([26,layer.length]),layer]));
}
async function setup(callback) {
  const directory=fs.mkdtempSync(generatedPath(path.join(repositoryRoot,'test-output/parallel-archive-merge-test-')));
  try {
    function source(name,rows,{index=true,expectedTiles=rows.length}={}) {
      const archive=path.join(directory,name+'.mbtiles'),db=new DatabaseSync(archive);
      db.exec('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)');
      if(index)db.exec('CREATE INDEX coords ON tiles(zoom_level,tile_column,tile_row)');
      const insert=db.prepare('INSERT INTO tiles VALUES(?,?,?,?)');for(const row of rows)insert.run(...row);db.close();return {archive,layers:[name],expectedTiles};
    }
    const plan=(sources,name='out')=>({threads:4,sources,output:path.join(directory,name+'.mbtiles'),report:path.join(directory,name+'.json'),maximumOutputBytes:4*1024*1024,metadata:{format:'pbf',json:'{}'}});
    await callback({directory,source,plan});
  }finally{fs.rmSync(generatedPath(directory),{recursive:true,force:true});}
}
test('parallel whole-archive merge preserves every serial tile, layer digest and commit boundary',()=>setup(async ({source,plan})=>{
  const a=tile('a'),b=tile('b'),sources=[source('a',Array.from({length:650},(_,i)=>[10,i,0,a])),source('b',Array.from({length:600},(_,i)=>[10,i+300,0,b]))];
  const before=sources.map(s=>fs.readFileSync(s.archive));const serialPlan=plan(sources,'serial'),parallelPlan=plan(sources,'parallel');
  const serial=mergeArchives(serialPlan),parallel=await mergeArchivesParallel(parallelPlan);
  for(const key of ['tiles','combinedTiles','copiedTiles','layerCounts','layerPayloadSha256'])assert.deepEqual(parallel[key],serial[key],key);
  const left=new DatabaseSync(serialPlan.output,{readOnly:true}),right=new DatabaseSync(parallelPlan.output,{readOnly:true});
  try{assert.deepEqual(right.prepare('SELECT * FROM tiles ORDER BY zoom_level,tile_column,tile_row').all(),left.prepare('SELECT * FROM tiles ORDER BY zoom_level,tile_column,tile_row').all());}
  finally{left.close();right.close();}
  assert.ok(parallel.workers.merge.peakActiveWorkers>1);assert.equal(parallel.workers.merge.completed,900);
  assert.equal(parallel.workers.all.completed,1800);assert.ok(parallel.workers.all.peakPendingItems<=8);
  sources.forEach((s,i)=>assert.deepEqual(fs.readFileSync(s.archive),before[i]));
}));
test('parallel merge rejects damaged messages, duplicate addresses and false source counts',async()=>{
  await setup(async({source,plan})=>assert.rejects(mergeArchivesParallel(plan([source('a',[[1,0,0,Buffer.from([31,139])]]),source('b',[])])),/gzip|end|buffer|unexpected|invalid/i));
  await setup(async({source,plan})=>assert.rejects(mergeArchivesParallel(plan([source('a',[[1,0,0,tile('a')],[1,0,0,tile('a')]]),source('b',[])])),/Duplicate/));
  await setup(async({source,plan})=>assert.rejects(mergeArchivesParallel(plan([source('a',[[1,0,0,tile('a')]],{expectedTiles:2}),source('b',[])])),/tile count/));
});
test('parallel merge rejects ownership overlap, unbounded sorting, tile and output overruns',async()=>{
  await setup(async({source,plan})=>{const a=source('a',[]),b=source('b',[]);b.layers=['a'];await assert.rejects(mergeArchivesParallel(plan([a,b])),/Overlapping/);});
  await setup(async({source,plan})=>assert.rejects(mergeArchivesParallel(plan([source('a',[[1,0,0,tile('a')]],{index:false}),source('b',[])])),/unbounded sort/));
  await setup(async({source,plan})=>{const p=plan([source('a',[[1,0,0,tile('a')]]),source('b',[])]);p.maximumTileBytes=8;await assert.rejects(mergeArchivesParallel(p),/budget/);assert.equal(fs.existsSync(p.report),false);});
  await setup(async({source,plan})=>{const p=plan([source('a',[[1,0,0,tile('a')]]),source('b',[])]);p.maximumOutputBytes=4096;await assert.rejects(mergeArchivesParallel(p),/full/);assert.equal(fs.existsSync(p.report),false);});
});
