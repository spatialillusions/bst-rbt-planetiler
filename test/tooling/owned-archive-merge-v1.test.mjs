import test, { after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { gzipSync } from 'node:zlib';
import { createHash } from 'node:crypto';
import { mergeOwnedArchives, ownedOutputPath } from '../../scripts/lib/owned-archive-merge-v1.mjs';
import { extractLayerPayloads } from '../../scripts/lib/mvt-layer-merge.mjs';

const root=process.env.RBT_NEW_REGIONAL_TEST_ROOT;
if(!root || !path.isAbsolute(root))throw new Error('Explicit admitted owned fixture root required');
// Bind actual loaded DLLs/executable, not an inferred Node installation tree.
new DatabaseSync(':memory:').close();
function runtime() {
  const objects=[process.execPath,...process.report.getReport().sharedObjects];
  const paths=[...new Set(objects.map(value=>fs.realpathSync.native(value)))].sort();
  if(paths.length>512)throw new Error('Bounded actual Node runtime exceeded');
  return paths.map(file=>{
    const a=fs.statSync(file,{bigint:true}),raw=fs.readFileSync(file),b=fs.statSync(file,{bigint:true});
    if(a.dev!==b.dev || a.ino!==b.ino || a.size!==b.size || a.mtimeNs!==b.mtimeNs)throw new Error('Node runtime changed while binding');
    return {path:file,bytes:Number(a.size),device:String(a.dev),fileId:String(a.ino),mtimeNs:String(a.mtimeNs),sha256:createHash('sha256').update(raw).digest('hex')};
  });
}
const before=runtime();
fs.writeFileSync(path.join(root,'node-runtime-before.json'),JSON.stringify(before,null,2),{flag:'wx'});
after(()=>{
  const end=runtime();
  fs.writeFileSync(path.join(root,'node-runtime-after.json'),JSON.stringify(end,null,2),{flag:'wx'});
  assert.deepEqual(end,before,'Actual Node runtime must remain bound');
});
const directory=path.join(root,'owned-merge');fs.mkdirSync(directory);
fs.writeFileSync(path.join(directory,'source-bindings.json'),'{}',{flag:'wx'});
function tile(name) {
  const bytes=Buffer.from(name);
  const layer=Buffer.concat([Buffer.from([10,bytes.length]),bytes,Buffer.from([18,9,8,1,24,1,34,3,9,20,40,40,128,32,120,2])]);
  return gzipSync(Buffer.concat([Buffer.from([26,layer.length]),layer]));
}
function source(name,blob) {
  const archive=path.join(directory,name+'.mbtiles'),db=new DatabaseSync(archive);
  try {
    db.exec('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID');
    db.prepare('INSERT INTO tiles VALUES(0,0,0,?)').run(blob);
  } finally {db.close();}
  return {archive,layers:[name],expectedTiles:1};
}

test('new owned transport preserves complete layer bytes outside the historical checkout output alias',()=>{
  const a=tile('a'),b=tile('b'),sources=[source('a',a),source('b',b)];
  const before=sources.map(row=>fs.readFileSync(row.archive));
  const plan={schema:'bst.rbt.owned-layer-merge/v1',ownedRoot:directory,sources,
    output:path.join(directory,'output.mbtiles'),report:path.join(directory,'report.json'),
    metadata:{format:'pbf'},maximumOutputBytes:1024*1024};
  const result=mergeOwnedArchives(plan);
  assert.equal(result.tiles,1);assert.equal(result.combinedTiles,1);
  const db=new DatabaseSync(plan.output,{readOnly:true});
  try {
    const actual=extractLayerPayloads(db.prepare('SELECT tile_data FROM tiles').get().tile_data,{zoom:0});
    assert.deepEqual(actual.map(row=>row.payload),[a,b].map(blob=>extractLayerPayloads(blob,{zoom:0})[0].payload));
  } finally {db.close();}
  sources.forEach((row,index)=>assert.deepEqual(fs.readFileSync(row.archive),before[index]));
  assert.throws(()=>mergeOwnedArchives(plan),/Fresh/);
});

test('explicit root blocks escaping, existing and root-level output destinations',()=>{
  for(const target of [directory,path.join(directory,'../escape.mbtiles'),path.join(directory,'source-bindings.json')])
    assert.throws(()=>ownedOutputPath(directory,target));
  assert.throws(()=>ownedOutputPath(directory,'relative.mbtiles'));
});
