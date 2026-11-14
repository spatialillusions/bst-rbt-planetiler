import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { gzipSync } from 'node:zlib';
import { mergeArchives } from '../../scripts/lib/archive-layer-merge.mjs';
import { extractLayerPayloads } from '../../scripts/lib/mvt-layer-merge.mjs';
import { generatedPath, repositoryRoot } from '../../scripts/lib/output-path.mjs';

function tile(name) {
  const bytes=Buffer.from(name);
  const layer=Buffer.concat([Buffer.from([10,bytes.length]),bytes,Buffer.from([18,9,8,1,24,1,34,3,9,20,40,40,128,32,120,2])]);
  return gzipSync(Buffer.concat([Buffer.from([26,layer.length]),layer]));
}
function setup(callback) {
  const directory=fs.mkdtempSync(path.join(generatedPath(path.join(repositoryRoot,'test-output/archive-merge-test-'))));
  try {
    function source(name,rows,{index=true,expectedTiles=rows.length}={}) {
      const archive=path.join(directory,name+'.mbtiles'),db=new DatabaseSync(archive);
      db.exec('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)');
      if(index)db.exec('CREATE INDEX coords ON tiles(zoom_level,tile_column,tile_row)');
      const insert=db.prepare('INSERT INTO tiles VALUES(?,?,?,?)');for(const row of rows)insert.run(...row);db.close();
      return {archive,layers:[name],expectedTiles};
    }
    const plan=sources=>({sources,output:path.join(directory,'out.mbtiles'),report:path.join(directory,'report.json'),maximumOutputBytes:1024*1024,metadata:{format:'pbf',json:'{}'}});
    callback({directory,source,plan});
  } finally {fs.rmSync(generatedPath(directory),{recursive:true,force:true});}
}
test('archive streaming conserves overlapping layer bytes and copies isolated compressed tiles',()=>setup(({source,plan})=>{
  const a=tile('a'),b=tile('b'),sources=[source('a',[[1,0,0,a],[1,1,0,a]]),source('b',[[1,0,0,b],[1,0,1,b]])];
  const before=sources.map(s=>fs.readFileSync(s.archive));const p=plan(sources),result=mergeArchives(p);
  assert.equal(result.tiles,3);assert.equal(result.combinedTiles,1);assert.equal(result.copiedTiles,2);
  assert.deepEqual(result.layerCounts,{a:{tiles:2,features:2},b:{tiles:2,features:2}});
  const db=new DatabaseSync(p.output,{readOnly:true});
  try {
    const rows=db.prepare('SELECT * FROM tiles ORDER BY zoom_level,tile_column,tile_row').all();
    const layers=extractLayerPayloads(rows[0].tile_data,{zoom:1});
    assert.deepEqual(layers[0].payload,extractLayerPayloads(a,{zoom:1})[0].payload);
    assert.deepEqual(layers[1].payload,extractLayerPayloads(b,{zoom:1})[0].payload);
    assert.deepEqual(Buffer.from(rows[1].tile_data),b);assert.deepEqual(Buffer.from(rows[2].tile_data),a);
    assert.equal(db.prepare('SELECT value FROM metadata WHERE name=?').get('format').value,'pbf');
  } finally {db.close();}
  sources.forEach((s,i)=>assert.deepEqual(fs.readFileSync(s.archive),before[i]));
  assert.throws(()=>mergeArchives(p),/fresh/);
}));
test('archive merge rejects duplicate source addresses and false source QA counts',()=>{
  setup(({source,plan})=>assert.throws(()=>mergeArchives(plan([source('a',[[1,0,0,tile('a')],[1,0,0,tile('a')]]),source('b',[])])),/Duplicate/));
  setup(({source,plan})=>assert.throws(()=>mergeArchives(plan([source('a',[[1,0,0,tile('a')]],{expectedTiles:2}),source('b',[])])),/tile count/));
});
test('routine merge records complete producer counters without exhaustive storage reread',()=>setup(({source,plan})=>{
  const p=plan([source('a',[[1,0,0,tile('a')]]),source('b',[[1,0,0,tile('b')]])]);
  p.verificationMode='routine';const result=mergeArchives(p);
  assert.equal(result.verificationMode,'routine');assert.equal(result.sourceCount,2);assert.equal(result.completedSources,2);
  assert.equal(result.tiles,result.copiedTiles+result.combinedTiles);
  assert.equal(result.coverage.fullStoredPayloadConservation,false);assert.equal(result.coverage.wholeDatabaseIntegrity,false);
  assert.equal(result.layerPayloadSha256,undefined);
}));
test('unknown merge mode fails before output creation',()=>setup(({source,plan})=>{
  const p=plan([source('a',[]),source('b',[])]);p.verificationMode='unknown';
  assert.throws(()=>mergeArchives(p),/mode/);assert.equal(fs.existsSync(p.output),false);
}));
test('archive merge rejects overlapping family ownership before creating output',()=>setup(({source,plan})=>{
  const a=source('a',[]),b=source('b',[]);b.layers=['a'];const p=plan([a,b]);
  assert.throws(()=>mergeArchives(p),/Overlapping/);assert.equal(fs.existsSync(p.output),false);
}));
test('archive merge refuses unbounded source sorting and SQLite output overflow',()=>{
  setup(({source,plan})=>assert.throws(()=>mergeArchives(plan([source('a',[[1,0,0,tile('a')]],{index:false}),source('b',[])])),/unbounded sort/));
  setup(({source,plan})=>{const p=plan([source('a',[[1,0,0,tile('a')]]),source('b',[])]);p.maximumOutputBytes=4096;assert.throws(()=>mergeArchives(p),/full/);assert.equal(fs.existsSync(p.report),false);});
});
