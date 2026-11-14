import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { composeTerrainWindow, validateTerrainTile, windowCoordinates } from '../../scripts/lib/terrain-overlay.mjs';
import { extractLayerPayloads } from '../../scripts/lib/mvt-layer-merge.mjs';
import { repositoryRoot } from '../../scripts/lib/output-path.mjs';

const originalContract=JSON.parse(fs.readFileSync('config/terrain-overlay-contract.json','utf8'));
const core=JSON.parse(fs.readFileSync('config/layer-contract.json','utf8'));
const v=n=>{let value=BigInt(n),out=[];do{let b=Number(value&127n);value>>=7n;out.push(b|(value?128:0));}while(value);return Buffer.from(out);};
const scalar=(i,n)=>Buffer.concat([v(i*8),v(n)]),msg=(i,b)=>Buffer.concat([v(i*8+2),v(b.length),b]);
function layer(name,type,properties,extent=4096){
  const entries=Object.entries(properties),tags=entries.flatMap((_,i)=>[i,i]);
  const commands=type===2?[9,0,0,10,20,20]:[9,10,10];
  const feature=Buffer.concat([scalar(1,9007199254740993n),msg(2,Buffer.concat(tags.map(v))),scalar(3,type),msg(4,Buffer.concat(commands.map(v)))]);
  return msg(3,Buffer.concat([msg(1,Buffer.from(name)),msg(2,feature),...entries.map(([k])=>msg(3,Buffer.from(k))),...entries.map(([,value])=>msg(4,typeof value==='string'?msg(1,Buffer.from(value)):scalar(4,value))),scalar(5,extent),scalar(15,2)]));
}
const contours=()=>layer('contours',2,{ele:100,index:100,is_ice:0});
const peaks=()=>layer('peaks',1,{name:'Mountain',ele:4807,ele_source:'osm',class:'peak',rank:1});

function setup(callback,{index=true,duplicate=false,reference=false}={}) {
  fs.mkdirSync('test-output',{recursive:true});const dir=fs.mkdtempSync(path.join(repositoryRoot,'test-output/terrain-test-'));
  try {
    const base=path.join(dir,'base.mbtiles'),overlay=path.join(dir,'overlay.mbtiles');
    const baseTile=layer('adm0_label',1,{},16384),external=Buffer.concat([contours(),peaks()]);
    function archive(file,layers,rows){const db=new DatabaseSync(file);try{
      db.exec('CREATE TABLE metadata(name TEXT,value TEXT);CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)');
      if(index)db.exec('CREATE INDEX coords ON tiles(zoom_level,tile_column,tile_row)');
      const mi=db.prepare('INSERT INTO metadata VALUES(?,?)');for(const [k,value]of Object.entries({format:'pbf',bounds:'-180,-85,180,85',attribution:file===base?'Base credit':'Overlay credit',json:JSON.stringify({vector_layers:layers})}))mi.run(k,value);
      const insert=db.prepare('INSERT INTO tiles VALUES(?,?,?,?)');for(const row of rows)insert.run(...row);
    }finally{db.close();}}
    archive(base,[...core.layers.map(l=>({id:l.id})),...(reference?[{id:'contours'}]:[])],[[13,4096,4096,reference?Buffer.concat([baseTile,contours()]):baseTile]]);
    archive(overlay,[{id:'contours'},{id:'peaks'}],[[13,4096,4096,external],[13,4097,4096,external],...(duplicate?[[13,4097,4096,external]]:[])]);
    fs.writeFileSync(base+'.build.json',JSON.stringify({status:'partial-development',processingFailures:0}));
    const stat=fs.statSync(overlay,{bigint:true}),sha256=createHash('sha256').update(fs.readFileSync(overlay)).digest('hex');
    const contract=structuredClone(originalContract);contract.source.bytes=Number(stat.size);contract.source.sha256=sha256;
    const contractPath=path.join(dir,'contract.json'),fingerprint=path.join(dir,'fingerprint.json');
    fs.writeFileSync(contractPath,JSON.stringify(contract));fs.writeFileSync(fingerprint,JSON.stringify({source:overlay,bytes:Number(stat.size),mtimeNs:Number(stat.mtimeNs),sha256}));
    const plan={base,overlay,sourceFingerprint:fingerprint,contract:contractPath,mode:reference?'reference-control':'candidate',bounds:[0.001,0.001,0.08,0.03],minzoom:13,maxzoom:13,output:path.join(dir,'result.mbtiles'),minimumFreeBytes:0};
    callback({dir,plan,baseTile,external});
  }finally{fs.rmSync(dir,{recursive:true,force:true});}
}

test('bounded composition includes overlay-only coordinates, preserves mixed extents/bytes and source archives',()=>setup(({plan,baseTile,external})=>{
  const before=[plan.base,plan.overlay].map(f=>fs.readFileSync(f));
  const result=composeTerrainWindow(plan);assert.equal(result.tiles,2);assert.equal(result.overlayOnlyTiles,1);assert.equal(result.wholeSourceValidated,false);assert.equal(result.parityAccepted,false);
  const db=new DatabaseSync(plan.output,{readOnly:true});try {
    const rows=db.prepare('SELECT * FROM tiles ORDER BY tile_column').all();
    const options={zoom:13,extentByLayer:originalContract.extentByLayer};
    const expected=[...extractLayerPayloads(baseTile,options),...extractLayerPayloads(external,options)];
    for(const l of extractLayerPayloads(rows[0].tile_data,options))assert.deepEqual(l.payload,expected.find(e=>e.name===l.name).payload);
    assert.deepEqual(Buffer.from(rows[1].tile_data),external);
    const meta=Object.fromEntries(db.prepare('SELECT * FROM metadata').all().map(r=>[r.name,r.value]));assert.equal(JSON.parse(meta.json).vector_layers.length,core.layers.length+2);assert.equal(meta.attribution,'Base credit | Overlay credit');
  }finally{db.close();}
  [plan.base,plan.overlay].forEach((f,i)=>assert.deepEqual(fs.readFileSync(f),before[i]));
  assert.throws(()=>composeTerrainWindow(plan),/fresh/);
}));

test('reference control removes old contours and labels provenance explicitly',()=>setup(({plan})=>{
  const result=composeTerrainWindow(plan);assert.equal(result.mode,'reference-control');assert.equal(result.removedReferenceContourTiles,1);assert.equal(result.baseBuild,null);
},{reference:true}));

test('rejects duplicate addresses and unindexed source reads without a successful output',()=>{
  for(const options of [{duplicate:true},{index:false}])setup(({plan})=>{
    assert.throws(()=>composeTerrainWindow(plan),options.duplicate?/Duplicate/:/indexed/);assert.equal(fs.existsSync(plan.output),false);
    assert.equal(JSON.parse(fs.readFileSync(plan.output+'.overlay.json')).status,'failed');
  },options);
});

test('rejects source drift, missing build provenance and invalid/outside windows',()=>{
  setup(({plan})=>{fs.appendFileSync(plan.overlay,Buffer.from([0]));assert.throws(()=>composeTerrainWindow(plan),/fingerprint/);});
  setup(({plan})=>{fs.unlinkSync(plan.base+'.build.json');assert.throws(()=>composeTerrainWindow(plan));});
  assert.throws(()=>windowCoordinates([170,-1,-170,1],9,13),/bounds/);
  assert.throws(()=>windowCoordinates([-180,-85,180,85],0,13),/budget/);
  assert.throws(()=>windowCoordinates([0,0,1,1],0,14),/zoom/);
});

test('overlay QA rejects wrong fields, geometry, ice values and peak ranks',()=>{
  assert.equal(validateTerrainTile(Buffer.concat([contours(),peaks()]),13,originalContract).length,2);
  for(const bytes of [layer('peaks',1,{class:'peak',rank:0}),layer('peaks',2,{class:'peak',rank:1}),layer('contours',2,{ele:100,index:20,is_ice:2}),layer('contours',2,{ele:'100',index:20,is_ice:0}),layer('contours',2,{ele:100,index:20,is_ice:0,unexpected:1})])assert.throws(()=>validateTerrainTile(bytes,13,originalContract));
  assert.throws(()=>validateTerrainTile(contours(),8,originalContract),/zoom/);
});

