import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { DatabaseSync } from 'node:sqlite';
import { gzipSync } from 'node:zlib';

const varint=value=>{let n=BigInt(value),out=[];do{let b=Number(n&127n);n>>=7n;out.push(b|(n?128:0));}while(n);return Buffer.from(out);};
const integer=(field,value)=>Buffer.concat([varint(field*8),varint(value)]);
const blob=(field,value)=>Buffer.concat([varint(field*8+2),varint(value.length),value]);
const point=(id,x)=>Buffer.concat([integer(1,id),integer(3,1),blob(4,Buffer.concat([varint(9),varint(x*2),varint(40)]))]);
const tile=(features,extent=16384)=>blob(3,Buffer.concat([blob(1,Buffer.from('utility_point')), ...features.map(f=>blob(2,f)),integer(5,extent),integer(15,2)]));
function fixture(action) {
  fs.mkdirSync('test-output',{recursive:true});const root=fs.realpathSync('test-output'),directory=fs.mkdtempSync(path.join(root,'archive-control-fixture-'));
  const archive=(name,rows)=>{
    const file=path.join(directory,name+'.mbtiles'),db=new DatabaseSync(file);
    try{db.exec('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)');const q=db.prepare('INSERT INTO tiles VALUES(13,?,8190,?)');for(const [x,data] of rows)q.run(x,data);}finally{db.close();}return file;
  };
  const run=(reference,candidate,extra=[])=>{
    const report=path.join(directory,'report.json');
    const result=spawnSync(process.execPath,['--disable-warning=ExperimentalWarning','scripts/compare-generated-archives.mjs','--reference',reference,'--candidate',candidate,'--output',report,...extra],{encoding:'utf8',timeout:15000});
    assert.equal(result.error,undefined);assert.ok(fs.existsSync(report),result.stderr+result.stdout);
    return {code:result.status,report:JSON.parse(fs.readFileSync(report,'utf8'))};
  };
  try{action(archive,run);}finally{
    const target=fs.realpathSync(directory);if(!target.startsWith(root+path.sep))throw new Error('Fixture cleanup escapes generated root');fs.rmSync(target,{recursive:true,force:true});
  }
}
test('archive control distinguishes equivalent features, byte encoding and collision sequence',()=>fixture((archive,run)=>{
  const a=archive('a',[[1,gzipSync(tile([point(1,10),point(2,20)]))]]),b=archive('b',[[1,tile([point(2,20),point(1,10)])]]);
  const result=run(a,b);assert.equal(result.code,0);assert.equal(result.report.canonicalEquivalent,true);assert.equal(result.report.featureSequenceEquivalent,false);assert.equal(result.report.byteIdenticalTiles,0);
  assert.equal(result.report.layers.utility_point.equivalentFeatures,2);assert.equal(run(a,b,['--require-sequence']).code,1);
}));
test('archive control rejects displaced geometry and asymmetric tile coverage',()=>fixture((archive,run)=>{
  const a=archive('a',[[1,tile([point(1,10)])]]),b=archive('b',[[1,tile([point(1,11)])],[2,tile([point(2,20)])]]);
  const result=run(a,b);assert.equal(result.code,1);assert.equal(result.report.tiles,2);assert.equal(result.report.canonicalEquivalent,false);assert.equal(result.report.missingTiles.reference,1);assert.equal(result.report.layers.utility_point.extraReference,1);assert.equal(result.report.layers.utility_point.extraCandidate,2);
}));
test('archive control rejects identical bytes that violate the output schema',()=>fixture((archive,run)=>{
  const a=archive('a',[[1,tile([point(1,10)],4096)]]),b=archive('b',[[1,tile([point(1,10)],4096)]]);
  const result=run(a,b);assert.equal(result.code,1);assert.equal(result.report.byteIdenticalTiles,1);assert.equal(result.report.schemaErrors.candidate,1);assert.equal(result.report.canonicalEquivalent,false);
}));
