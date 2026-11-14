import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { gzipSync, gunzipSync } from 'node:zlib';
import { extractLayerPayloads, mergeDisjointTiles } from '../../scripts/lib/mvt-layer-merge-v2.mjs';
import { mergeOwnedArchives } from '../../scripts/lib/owned-archive-merge-v2.mjs';

const empty=Buffer.from('1f8b08000000000000ff03000000000000000000','hex');
function tile(name) {
  const bytes=Buffer.from(name);
  const layer=Buffer.concat([Buffer.from([10,bytes.length]),bytes,Buffer.from([18,9,8,1,24,1,34,3,9,20,40,40,128,32,120,2])]);
  return gzipSync(Buffer.concat([Buffer.from([26,layer.length]),layer]));
}

test('valid raw and gzip empty Tiles are preserved; malformed messages still fail',()=>{
  assert.equal(gunzipSync(empty).length,0);
  for(const value of [Buffer.alloc(0),empty]) {
    assert.deepEqual(extractLayerPayloads(value,{zoom:9}),[]);
    assert.deepEqual(mergeDisjointTiles([value],{zoom:9}).tileData,value);
  }
  assert.deepEqual(extractLayerPayloads(mergeDisjointTiles([empty,Buffer.alloc(0)],{zoom:9}).tileData,{zoom:9}),[]);
  for(const value of [Buffer.from([26,128]),Buffer.from([26,0]),Buffer.from([8,1]),empty.subarray(0,19)])
    assert.throws(()=>extractLayerPayloads(value,{zoom:9}));
  assert.throws(()=>extractLayerPayloads(gzipSync(Buffer.alloc(10000)),{zoom:9,maxBytes:1000}));
  assert.throws(()=>mergeDisjointTiles([tile('a'),tile('a')],{zoom:9}),/overlaps/);
});

test('owned archive merge conserves empty coordinates, feature payloads and source counts',()=>{
  const root=process.env.RBT_EMPTY_TILE_TEST_ROOT;
  assert.ok(root && path.isAbsolute(root));
  const directory=path.join(root,'owned-empty-merge');fs.mkdirSync(directory);
  fs.writeFileSync(path.join(directory,'source-bindings.json'),'{}',{flag:'wx'});
  const rowsA=[[1,0,0,empty],[1,0,1,Buffer.alloc(0)],[1,1,0,empty],[1,1,1,tile('a')]];
  const rowsB=[[1,0,0,empty],[1,0,1,tile('b')]];
  function source(name,rows) {
    const archive=path.join(directory,name+'.mbtiles'),db=new DatabaseSync(archive);
    db.exec('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row))');
    const insert=db.prepare('INSERT INTO tiles VALUES(?,?,?,?)');for(const row of rows)insert.run(...row);db.close();
    return {archive,layers:[name],expectedTiles:rows.length};
  }
  const sources=[source('a',rowsA),source('b',rowsB)],before=sources.map(s=>fs.readFileSync(s.archive));
  const plan={schema:'bst.rbt.owned-layer-merge/v1',ownedRoot:directory,sources,output:path.join(directory,'output.mbtiles'),report:path.join(directory,'report.json'),maximumOutputBytes:1024*1024,metadata:{format:'pbf'}};
  const result=mergeOwnedArchives(plan);
  assert.equal(result.status,'pass');assert.equal(result.tiles,4);
  assert.deepEqual(result.layerCounts,{b:{tiles:1,features:1},a:{tiles:1,features:1}});
  const db=new DatabaseSync(plan.output,{readOnly:true});
  try {
    const rows=db.prepare('SELECT tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row').all();
    assert.deepEqual(extractLayerPayloads(rows[0].tile_data,{zoom:1}),[]);
    assert.deepEqual(extractLayerPayloads(rows[1].tile_data,{zoom:1})[0].payload,extractLayerPayloads(rowsB[1][3],{zoom:1})[0].payload);
    assert.deepEqual(Buffer.from(rows[2].tile_data),empty);
    assert.deepEqual(Buffer.from(rows[3].tile_data),rowsA[3][3]);
  } finally {db.close();}
  sources.forEach((s,i)=>assert.deepEqual(fs.readFileSync(s.archive),before[i]));
  const routine=mergeOwnedArchives({...plan,verificationMode:'routine',output:path.join(directory,'routine.mbtiles'),report:path.join(directory,'routine-report.json')});
  assert.equal(routine.tiles,4);assert.equal(routine.completedSources,2);
  assert.deepEqual(routine.layerCounts,result.layerCounts);
  assert.equal(routine.coverage.fullStoredPayloadConservation,false);
});
