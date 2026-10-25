import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {gzipSync} from 'node:zlib';
import {DatabaseSync} from 'node:sqlite';
import {loadCandidateProvenance} from '../../scripts/lib/candidate-provenance.mjs';
import {repositoryRoot,generatedPath} from '../../scripts/lib/output-path.mjs';

const hash=file=>createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const write=(file,value)=>fs.writeFileSync(file,JSON.stringify(value));
function tile(names) {
  const integer=value=>{const bytes=[];do{const next=value&127;value>>>=7;bytes.push(next|(value?128:0));}while(value);return Buffer.from(bytes);};
  const layers=names.map(name=>{
    const label=name.endsWith('_label'),geometry=Buffer.from(label?[9,16,16]:[9,0,0,26,32,0,0,32,31,31,15]);
    const feature=Buffer.concat([Buffer.from([8,1,24,label?1:3,34]),integer(geometry.length),geometry]);
    const text=Buffer.from(name),layer=Buffer.concat([Buffer.from([10]),integer(text.length),text,Buffer.from([18]),integer(feature.length),feature,Buffer.from([40,128,32,120,2])]);
    return Buffer.concat([Buffer.from([26]),integer(layer.length),layer]);
  });return gzipSync(Buffer.concat(layers));
}
async function fixture(callback) {
  const directory=fs.mkdtempSync(generatedPath(path.join(repositoryRoot,'test-output/preview-provenance-test-')));
  try {
    const archive=path.join(directory,'map.mbtiles'),receipt=archive+'.merge.json';
    const groups=[['cemeteries',['cemetery_label','cemetery_polygon']],['landcover',['landcover_label','landcover_polygon']]];
    const sources=groups.map(([family,layers],i)=>{
      const file=path.join(directory,family+'.family.json'),profile=String(i+1).repeat(64);
      const published={status:'validated-family-development',family,outputSha256:'a'.repeat(64),outputBytes:100,
        signature:{pins:{[path.join(directory,family,'frozen-profile.jar')]:profile}}};write(file,published);
      return {kind:'independent-osm-family',archive:path.join(directory,family+'.mbtiles'),sha256:published.outputSha256,bytes:100,
        receipt:file,receiptSha256:hash(file),profileArtifactSha256:profile,layers,expectedFeaturesByLayer:Object.fromEntries(layers.map(name=>[name,1])),context:{scope:'synthetic-test-only'},metadata:{bounds:'0,-1,1,0',minzoom:'12',maxzoom:'12'}};
    });
    const names=groups.flatMap(([,names])=>names),counts=Object.fromEntries(names.map(name=>[name,1]));
    const metadata={format:'pbf','rbt:status':'partial-development','rbt:assembly':'disjoint-layer-payload-conservation',
      json:JSON.stringify({vector_layers:names.map(id=>({id,fields:{}}))}),bounds:'0,-1,1,0',minzoom:'12',maxzoom:'12'};
    const db=new DatabaseSync(archive);db.exec('CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT);CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row));');
    for(const [name,value] of Object.entries(metadata))db.prepare('INSERT INTO metadata VALUES(?,?)').run(name,value);
    db.prepare('INSERT INTO tiles VALUES(12,2048,2048,?)').run(tile(names));db.close();
    const plan={sources,threads:2,output:archive+'.partial.mbtiles',metadata};
    // Synthetic receipts exercise provenance corruption; actual producer archives
    // are checked separately by the real assembly preview integration control.
    const wire={status:'pass',tiles:1,layerCounts:Object.fromEntries(names.map(name=>[name,{tiles:1,features:1}])),
      layerPayloadSha256:Object.fromEntries(names.map(name=>[name,'b'.repeat(64)])),workers:{merge:{threads:2,completed:1},all:{completed:2}}};
    const qa={status:'pass',errors:0,archive:archive+'.partial.mbtiles',archiveBytes:fs.statSync(archive).size,tiles:1,features:4,layers:counts,workers:{threads:2,completed:1}};
    const files=['wire.plan.json','wire.validation.json','archive.validation.json','frozen-validator.jar'].map(name=>path.join(directory,name));
    const state={status:'validated-family-assembly-development',parityAccepted:false,output:archive,outputBytes:fs.statSync(archive).size,outputSha256:hash(archive),
      contractSha256:hash(path.join(repositoryRoot,'config/layer-contract.json')),sources,execution:{tileWorkers:2,mode:'bounded-parallel-v1'},pins:{}};
    state.pins[path.join(repositoryRoot,'config/source-credits.json')]=hash(path.join(repositoryRoot,'config/source-credits.json'));
    state.pins[path.join(repositoryRoot,'scripts/merge-independent-families-parallel.py')]='c'.repeat(64);
    function refresh() {
      write(files[0],plan);write(files[1],wire);write(files[2],qa);fs.writeFileSync(files[3],'synthetic validator bytes');
      state.artifacts=files.map(file=>({path:file,sha256:hash(file)}));
      for(const file of [files[0],files[3]])state.pins[file]=hash(file);
      write(receipt,state);
    }
    refresh();await callback({archive,receipt,directory,state,plan,wire,qa,files,refresh});
  } finally {
    const real=fs.realpathSync(directory),allowed=fs.realpathSync(path.join(repositoryRoot,'test-output')),relative=path.relative(allowed,real);
    if(!relative||path.isAbsolute(relative)||relative.startsWith('..')||!path.basename(real).startsWith('preview-provenance-test-'))throw new Error('Refuse cleanup outside test output');
    fs.rmSync(real,{recursive:true,force:true});
  }
}

test('verified assembly retains separate family profiles and does not fabricate build provenance',async()=>fixture(async({archive})=>{
  const proof=await loadCandidateProvenance(archive);assert.equal(proof.kind,'family-assembly');assert.equal(proof.features,4);
  assert.equal(proof.familyProfiles.length,2);assert.equal(proof.profileArtifactSha256,null);assert.equal(proof.proofWorkers.threads,4);
  assert.equal(proof.archiveSha256,hash(archive));assert.equal(fs.existsSync(archive+'.build.json'),false);
}));
test('changed archive and validator bytes cannot reuse a successful receipt',async()=>{
  await fixture(async({archive})=>{const fd=fs.openSync(archive,'r+');fs.writeSync(fd,Buffer.from([99]),0,1,100);fs.closeSync(fd);await assert.rejects(loadCandidateProvenance(archive),/SHA differs/);});
  await fixture(async({archive,files})=>{fs.appendFileSync(files[3],'changed');await assert.rejects(loadCandidateProvenance(archive),/SHA differs/);});
});
test('coherently rehashed failed QA, source counts and missing worker coverage are rejected',async()=>{
  for(const mutate of [f=>{f.qa.errors=1;},f=>{f.qa.layers.cemetery_label=2;},f=>{f.wire.workers.all.completed=1;},f=>{delete f.state.execution;}]) {
    await fixture(async f=>{mutate(f);f.refresh();await assert.rejects(loadCandidateProvenance(f.archive),/QA failed|counts differ|parallel coverage/);});
  }
});
test('overlapping ownership, wrong family profile and ambiguous receipts are rejected',async()=>{
  await fixture(async f=>{f.state.sources[1].layers=f.state.sources[0].layers;f.refresh();await assert.rejects(loadCandidateProvenance(f.archive),/overlapping/);});
  await fixture(async f=>{f.state.sources[1].profileArtifactSha256='d'.repeat(64);f.refresh();await assert.rejects(loadCandidateProvenance(f.archive),/profile identity/);});
  await fixture(async f=>{write(f.archive+'.build.json',{status:'partial-development',processingFailures:0});await assert.rejects(loadCandidateProvenance(f.archive),/ambiguous/);});
});
