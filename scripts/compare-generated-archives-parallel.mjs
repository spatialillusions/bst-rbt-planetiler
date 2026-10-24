import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { generatedPath } from './lib/output-path.mjs';
import { OrderedWorkerPool } from './lib/ordered-worker-pool.mjs';

const args=process.argv.slice(2),option=(name,fallback)=>{const i=args.indexOf(name);return i<0?fallback:args[i+1];};
const names={reference:option('--reference'),candidate:option('--candidate')};
if(!names.reference||!names.candidate)throw new Error('Provide --reference FILE --candidate FILE');
const output=generatedPath(option('--output','test-output/comparisons/data/generated-archive-parallel-control.json'));
if(!output.endsWith('.json')||fs.existsSync(output))throw new Error('Provide a fresh JSON report under test-output');
const threads=Number(option('--threads','8')),maximumTileBytes=128*1024*1024;
const toolFiles=['scripts/compare-generated-archives-parallel.mjs','scripts/lib/ordered-worker-pool.mjs','scripts/lib/ordered-worker-bridge.mjs','scripts/lib/tile-comparison-task.mjs','scripts/lib/mvt.mjs','scripts/lib/geometry-comparison.mjs','scripts/lib/contract-validation.mjs','scripts/lib/output-path.mjs','config/layer-contract.json'];
const fileHash=file=>createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const toolPins=Object.fromEntries(toolFiles.map(file=>[file,fileHash(file)]));
const pool=new OrderedWorkerPool(new URL('./lib/tile-comparison-task.mjs',import.meta.url),{threads,maximumInputBytes:2*maximumTileBytes,maximumResultBytes:2*1024*1024});
const report={formatVersion:2,parityAccepted:false,canonicalEquivalent:false,numericCarriers:'exact',sources:{},tools:toolPins,nodeVersion:process.version,nodeExecutableSha256:fileHash(process.execPath),contractSha256:toolPins['config/layer-contract.json'],tiles:0,byteIdenticalTiles:0,missingTiles:{reference:0,candidate:0},schemaErrors:{reference:0,candidate:0},layers:{},examples:[],limitations:[
  'Complete generated-archive control; geometry canonicalization retains vertices apart from consecutive duplicate coordinates and ignores path direction, ring start and multipart order.',
  'Checks exact numeric wire carriers, feature IDs, attributes and per-tile feature sequence; does not reconcile split/merged features or establish RBT/visual/release acceptance.'
]};
const query='SELECT zoom_level z,tile_column x,tile_row t,tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row',compare=(a,b)=>a.z-b.z||a.x-b.x||a.t-b.t;
const sources=[];const started=performance.now();
try {
  for(const [side,name] of Object.entries(names)){
    const before=fs.statSync(name),db=new DatabaseSync(name,{readOnly:true});const source={side,db,before,name,previous:null};sources.push(source);
    db.exec('PRAGMA query_only=ON; PRAGMA cache_size=-2048');
    if(db.prepare('EXPLAIN QUERY PLAN '+query).all().some(row=>/TEMP B-TREE/i.test(row.detail)))throw new Error('Comparison needs indexed coordinates; refusing unbounded sort');
    source.iterator=db.prepare(query).iterate();source.row=source.iterator.next().value;
    report.sources[side]={archive:path.resolve(name),bytes:before.size,mtimeMs:before.mtimeMs};
  }
  const advance=source=>{source.previous=source.row;source.row=source.iterator.next().value;if(source.row&&compare(source.previous,source.row)>=0)throw new Error('Duplicate/unsorted comparison coordinates');};
  while(sources.some(source=>source.row)){
    const first=sources.filter(source=>source.row).reduce((a,b)=>compare(a.row,b.row)<=0?a:b).row;
    if(![first.z,first.x,first.t].every(Number.isInteger)||first.z<0||first.z>13||first.x<0||first.t<0||first.x>=2**first.z||first.t>=2**first.z)throw new Error('Invalid comparison tile coordinate');
    const payload={z:first.z,x:first.x,t:first.t,maximumTileBytes};let inputBytes=0;
    for(const source of sources)if(source.row&&compare(source.row,first)===0){const bytes=source.row.tile_data;if(!bytes||bytes.length>maximumTileBytes)throw new Error('Invalid/oversized comparison tile');payload[source.side]=bytes;inputBytes+=bytes.length;advance(source);}
    await pool.submit(payload,Math.max(1,inputBytes),item=>{
      report.tiles++;report.byteIdenticalTiles+=item.byteIdenticalTiles;
      for(const side of ['reference','candidate']){report.missingTiles[side]+=item.missingTiles[side];report.schemaErrors[side]+=item.schemaErrors[side];}
      for(const [name,counts] of Object.entries(item.layers)){const sum=report.layers[name]??={};for(const [key,value] of Object.entries(counts))sum[key]=(sum[key]??0)+value;}
      for(const example of item.examples)if(report.examples.length<30)report.examples.push(example);
      if(report.tiles%10000===0)console.log('Compared tiles='+report.tiles);
    });
  }
  await pool.drain();report.workers=pool.diagnostics();
  for(const source of sources){const now=fs.statSync(source.name);if(now.size!==source.before.size||now.mtimeMs!==source.before.mtimeMs)throw new Error('Comparison source changed');}
  if(toolFiles.some(file=>fileHash(file)!==toolPins[file]))throw new Error('Comparison implementation changed during execution');
  report.canonicalEquivalent=report.tiles>0&&!Object.values(report.missingTiles).some(Boolean)&&!Object.values(report.schemaErrors).some(Boolean)&&!Object.values(report.layers).some(layer=>layer.extraReference||layer.extraCandidate);
  report.featureSequenceEquivalent=report.canonicalEquivalent&&!Object.values(report.layers).some(layer=>layer.tilesWithSequenceChanges);
  report.elapsedSeconds=(performance.now()-started)/1000;report.completedUtc=new Date().toISOString();fs.mkdirSync(path.dirname(output),{recursive:true});fs.writeFileSync(output,JSON.stringify(report,null,2)+'\n',{flag:'wx'});
  console.log(JSON.stringify({output,tiles:report.tiles,byteIdenticalTiles:report.byteIdenticalTiles,canonicalEquivalent:report.canonicalEquivalent,featureSequenceEquivalent:report.featureSequenceEquivalent}));
  if(!report.canonicalEquivalent||args.includes('--require-sequence')&&!report.featureSequenceEquivalent)process.exitCode=1;
}finally{await pool.close();for(const source of sources){source.iterator?.return();source.db.close();}}
