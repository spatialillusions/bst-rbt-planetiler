import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { DatabaseSync } from 'node:sqlite';
import { gzipSync } from 'node:zlib';
import { generatedPath, repositoryRoot } from '../../scripts/lib/output-path.mjs';

const varint=value=>{let n=BigInt(value),out=[];do{const b=Number(n&127n);n>>=7n;out.push(b|(n?128:0));}while(n);return Buffer.from(out);};
const integer=(field,value)=>Buffer.concat([varint(field*8),varint(value)]);
const blob=(field,value)=>Buffer.concat([varint(field*8+2),varint(value.length),value]);
const point=(id,x)=>Buffer.concat([integer(1,id),blob(2,Buffer.from([0,0])),integer(3,1),blob(4,Buffer.concat([varint(9),varint(x*2),varint(40)]))]);
const tile=(features,{extent=16384,valueField=4,value=10}={})=>blob(3,Buffer.concat([blob(1,Buffer.from('utility_point')),...features.map(feature=>blob(2,feature)),blob(3,Buffer.from('height')),blob(4,integer(valueField,value)),integer(5,extent),integer(15,2)]));
function fixture(callback){
  const directory=fs.mkdtempSync(generatedPath(path.join(repositoryRoot,'test-output/parallel-comparison-test-')));let sequence=0;
  const archive=(name,rows,{index=true}={})=>{
    const file=path.join(directory,name+'.mbtiles'),db=new DatabaseSync(file);
    try{db.exec('CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)');if(index)db.exec('CREATE INDEX coords ON tiles(zoom_level,tile_column,tile_row)');const insert=db.prepare('INSERT INTO tiles VALUES(13,?,8190,?)');for(const [x,data] of rows)insert.run(x,data);}finally{db.close();}return file;
  };
  const run=(reference,candidate,extra=[])=>{
    const report=path.join(directory,'report-'+sequence+++'.json');
    const result=spawnSync(process.execPath,['scripts/compare-generated-archives-parallel.mjs','--reference',reference,'--candidate',candidate,'--output',report,'--threads','4',...extra],{encoding:'utf8',timeout:30000});
    assert.equal(result.error,undefined);return {code:result.status,report:fs.existsSync(report)?JSON.parse(fs.readFileSync(report,'utf8')):null,stderr:result.stderr};
  };
  try{callback(archive,run);}finally{fs.rmSync(generatedPath(directory),{recursive:true,force:true});}
}
test('parallel complete comparison preserves exact controls and detects collision-order changes',()=>fixture((archive,run)=>{
  const rows=Array.from({length:64},(_,i)=>[i,gzipSync(tile([point(1,10),point(2,20)]))]);const a=archive('a',rows),b=archive('b',rows);
  const same=run(a,b);assert.equal(same.code,0,same.stderr);assert.equal(same.report.byteIdenticalTiles,64);assert.equal(same.report.layers.utility_point.equivalentFeatures,128);assert.ok(same.report.workers.peakActiveWorkers>1);
  const reordered=archive('reordered',[[0,tile([point(2,20),point(1,10)])]]),one=archive('one',[rows[0]]);
  const result=run(one,reordered,['--require-sequence']);assert.equal(result.code,1);assert.equal(result.report.canonicalEquivalent,true);assert.equal(result.report.featureSequenceEquivalent,false);
}));
test('numeric-carrier-only drift and unsafe integer changes cannot pass parallel comparison',()=>fixture((archive,run)=>{
  const a=archive('a',[[1,tile([point(1,10)],{valueField:4})]]),b=archive('b',[[1,tile([point(1,10)],{valueField:5})]]);
  const carriers=run(a,b);assert.equal(carriers.code,1);assert.deepEqual(carriers.report.schemaErrors,{reference:0,candidate:0});assert.equal(carriers.report.layers.utility_point.extraReference,1);assert.equal(carriers.report.layers.utility_point.extraCandidate,1);
  const large=archive('large',[[1,tile([point(1,10)],{valueField:5,value:9007199254740993n})]]),nearby=archive('nearby',[[1,tile([point(1,10)],{valueField:5,value:9007199254740992n})]]);
  assert.equal(run(large,nearby).code,1);
}));
test('parallel comparison rejects geometry loss, asymmetric coverage, identical bad schema and unindexed inputs',()=>fixture((archive,run)=>{
  const a=archive('a',[[1,tile([point(1,10)])]]),b=archive('b',[[1,tile([point(1,11)])],[2,tile([point(2,20)])]]);
  const result=run(a,b);assert.equal(result.code,1);assert.equal(result.report.missingTiles.reference,1);assert.equal(result.report.layers.utility_point.extraReference,1);assert.equal(result.report.layers.utility_point.extraCandidate,2);
  const bad=archive('bad',[[1,tile([point(1,10)],{extent:4096})]]);const schema=run(bad,bad);assert.equal(schema.code,1);assert.equal(schema.report.byteIdenticalTiles,1);assert.equal(schema.report.schemaErrors.candidate,1);
  const unordered=archive('unordered',[[1,tile([point(1,10)])]],{index:false});const rejected=run(a,unordered);assert.equal(rejected.code,1);assert.equal(rejected.report,null);assert.match(rejected.stderr,/unbounded sort/);
}));
