import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { decodeTile, fields, packed } from './mvt.mjs';
import { extractLayerPayloads, mergeDisjointTiles, selectTileLayers } from './mvt-layer-merge.mjs';
import { generatedPath, repositoryRoot } from './output-path.mjs';
import { assertCandidateStatus } from './candidate-status.mjs';

const readJson=file=>JSON.parse(fs.readFileSync(file,'utf8').replace(/^\uFEFF/,''));
const metadata=db=>Object.fromEntries(db.prepare('SELECT name,value FROM metadata').all().map(r=>[r.name,r.value]));
const snapshot=file=>{const s=fs.statSync(file,{bigint:true});return {bytes:Number(s.size),mtimeNs:String(s.mtimeNs),inode:String(s.ino)};};
const same=(a,b)=>JSON.stringify(a)===JSON.stringify(b);
const sha=bytes=>createHash('sha256').update(bytes).digest('hex');
function fileSha(file){const hash=createHash('sha256'),buffer=Buffer.alloc(8*1024*1024),fd=fs.openSync(file,'r');try{let length;while((length=fs.readSync(fd,buffer,0,buffer.length,null)))hash.update(buffer.subarray(0,length));return hash.digest('hex');}finally{fs.closeSync(fd);}}
const yFor=(lat,n)=>Math.floor((1-Math.asinh(Math.tan(lat*Math.PI/180))/Math.PI)/2*n);

export function windowCoordinates(bounds,minzoom,maxzoom,maximumCoordinates=20000) {
  if(!Array.isArray(bounds) || bounds.length!==4 || !bounds.every(Number.isFinite) || bounds[0]<-180 || bounds[2]>180 || bounds[1]<-85.05112878 || bounds[3]>85.05112878 || bounds[0]>=bounds[2] || bounds[1]>=bounds[3])throw new Error('Invalid non-wrapping window bounds');
  if(![minzoom,maxzoom,maximumCoordinates].every(Number.isSafeInteger) || minzoom<0 || maxzoom>13 || minzoom>maxzoom || maximumCoordinates<1 || maximumCoordinates>20000)throw new Error('Invalid zoom/coordinate budget');
  const rows=[];
  for(let z=minzoom;z<=maxzoom;z++) {
    const n=2**z,clamp=v=>Math.max(0,Math.min(n-1,v));
    const x0=clamp(Math.floor((bounds[0]+180)/360*n)),x1=clamp(Math.floor((bounds[2]+180)/360*n));
    const y0=clamp(yFor(bounds[3],n)),y1=clamp(yFor(bounds[1],n));
    if(rows.length+(x1-x0+1)*(y1-y0+1)>maximumCoordinates)throw new Error('Window exceeds coordinate budget; global composition is a separate stage');
    for(let x=x0;x<=x1;x++)for(let t=n-y1-1;t<=n-y0-1;t++)rows.push([z,x,t]);
  }
  return rows;
}

/** Strict decoded QA for the external layer subset, after bounded wire inspection. */
export function validateTerrainTile(bytes,zoom,contract) {
  if(zoom<contract.minzoom || zoom>contract.maxzoom)throw new Error('Overlay tile outside declared zoom range');
  const names=new Set(Object.keys(contract.layers));
  const payloads=extractLayerPayloads(bytes,{zoom,allowedLayers:names,extentByLayer:contract.extentByLayer});
  for(const layer of payloads)for(const feature of fields(layer.payload).filter(f=>f.id===2)) {
    const encoded=fields(feature.value),type=Number(encoded.find(f=>f.id===3)?.value),commands=encoded.filter(f=>f.id===4).flatMap(f=>packed(f.value));
    if(commands.some(c=>c>0xffffffff))throw new Error('Overlay geometry exceeds uint32');
    let i=0,points=0,started=false;
    while(i<commands.length){
      const command=commands[i++],operation=command&7,count=command>>>3;
      if(!count || (operation!==1 && operation!==2) || i+count*2>commands.length)throw new Error('Invalid overlay geometry command');
      if(operation===1){if((type===2 && count!==1) || (started && points<2) || (type===1 && (started || count!==1)))throw new Error('Invalid overlay MoveTo');points=count;started=true;}
      else{if(type!==2 || !started)throw new Error('Invalid overlay LineTo');points+=count;}
      i+=count*2;
    }
  }
  const layers=decodeTile(bytes,{geometry:true});
  for(const layer of layers)for(const feature of layer.features) {
    const rule=contract.layers[layer.name];
    if(feature.type!==rule.geometryType)throw new Error('Wrong overlay geometry: '+layer.name);
    for(const key of rule.required)if(!Object.hasOwn(feature.properties,key))throw new Error('Missing overlay property: '+key);
    for(const [key,value] of Object.entries(feature.properties)) {
      if(!Object.hasOwn(rule.properties,key) || feature.propertyTypes[key]!==rule.properties[key])throw new Error('Unknown/wrong overlay property type: '+key);
      if(rule.properties[key]==='int' && !Number.isSafeInteger(value))throw new Error('Invalid overlay integer: '+key);
      if(typeof value==='number' && !Number.isSafeInteger(value))throw new Error('Invalid overlay numeric value: '+key);
      if(typeof value!=='string' && typeof value!=='number')throw new Error('Invalid overlay value: '+key);
    }
    if(layer.name==='contours'){
      const p=feature.properties,e=p.ele,expectedIndex=contract.validation.contourIndexDivisors.find(divisor=>e%divisor===0);
      const intervalOk=zoom<=11?e%(zoom<=10?200:100)===0:e%20===0 || e%50===0;
      if(e===0 || !intervalOk || p.index!==expectedIndex || ![0,1].includes(p.is_ice))throw new Error('Invalid contour elevation/interval/ice/index value');
    }
    if(layer.name==='peaks' && (!contract.validation.peakClasses.includes(feature.properties.class) || feature.properties.rank<1 ||
      (Object.hasOwn(feature.properties,'ele') && !contract.validation.peakElevationSources.includes(feature.properties.ele_source))))throw new Error('Invalid peak class/rank/elevation source');
    if(!feature.geometry.length || feature.geometry.some(p=>p.length<(feature.type===2?2:1) || p.some(point=>!point.every(Number.isSafeInteger))))throw new Error('Invalid/empty overlay geometry');
    const buffer=contract.validation.coordinateBuffer;
    if(feature.geometry.some(p=>p.some(point=>point.some(n=>n< -buffer || n>layer.extent+buffer))))throw new Error('Overlay coordinate exceeds declared buffer');
  }
  return layers;
}

function accumulate(hashes,counts,coordinate,layers) {
  for(const layer of layers) {
    const frame=Buffer.alloc(20);coordinate.forEach((n,i)=>frame.writeUInt32BE(n,i*4));frame.writeBigUInt64BE(BigInt(layer.payload.length),12);
    if(!hashes.has(layer.name))hashes.set(layer.name,createHash('sha256'));
    hashes.get(layer.name).update(frame).update(layer.payload);
    const c=counts[layer.name]??={tiles:0,features:0};c.tiles++;c.features+=layer.features;
  }
}
const finish=hashes=>Object.fromEntries([...hashes].sort(([a],[b])=>a.localeCompare(b)).map(([name,h])=>[name,h.digest('hex')]));

/** Development windows only. Never produces a publishable whole-family receipt. */
export function composeTerrainWindow(plan) {
  const output=generatedPath(plan.output),receipt=output+'.overlay.json',partial=output+'.partial.mbtiles';
  if([output,receipt,partial].some(fs.existsSync))throw new Error('Composition requires fresh output, partial and receipt paths');
  if(!['candidate','reference-control'].includes(plan.mode))throw new Error('Explicit candidate/reference-control mode required');
  const contract=readJson(plan.contract??path.join(repositoryRoot,'config/terrain-overlay-contract.json'));
  const core=readJson(path.join(repositoryRoot,'config/layer-contract.json')),coreNames=new Set(core.layers.map(l=>l.id));
  const overlayNames=new Set(Object.keys(contract.layers)),allNames=new Set([...coreNames,...overlayNames]);
  const coordinates=windowCoordinates(plan.bounds,plan.minzoom??0,plan.maxzoom??13,plan.maximumCoordinates??20000);
  const maximumOutputBytes=plan.maximumOutputBytes??1024**3,minimumFreeBytes=plan.minimumFreeBytes??64*1024**3,maximumSeconds=plan.maximumSeconds??1200;
  if(![maximumOutputBytes,minimumFreeBytes,maximumSeconds].every(Number.isSafeInteger) || maximumOutputBytes<65536 || maximumOutputBytes>4*1024**3 || minimumFreeBytes<0 || maximumSeconds<1 || maximumSeconds>3600)throw new Error('Invalid composition resource budget');
  const inputs=[plan.base,plan.overlay].map(file=>fs.realpathSync(file));
  if(inputs[0]===inputs[1])throw new Error('Base and overlay must be separate archives');
  for(const file of inputs)for(const suffix of ['-wal','-journal'])if(fs.existsSync(file+suffix))throw new Error('Source has an active SQLite sidecar: '+file);
  const before=inputs.map(snapshot),fingerprint=readJson(plan.sourceFingerprint);
  if(fs.realpathSync(fingerprint.source)!==inputs[1] || fingerprint.bytes!==before[1].bytes || Number(fingerprint.mtimeNs)!==Number(before[1].mtimeNs) || fingerprint.sha256!==contract.source.sha256 || fingerprint.bytes!==contract.source.bytes)throw new Error('Overlay fingerprint differs from current file/contract');
  let baseBuild=null;
  if(plan.mode==='candidate')baseBuild=assertCandidateStatus(readJson(plan.base+'.build.json'));
  fs.mkdirSync(path.dirname(output),{recursive:true});
  const started=Date.now(),dbs=[];let out;
  const guard=()=>{if((Date.now()-started)/1000>maximumSeconds)throw new Error('Composition time budget exceeded');const s=fs.statfsSync(path.dirname(output));if(s.bavail*s.bsize<minimumFreeBytes)throw new Error('Composition free-space reserve reached');};
  try {
    guard();
    for(const file of inputs) {const db=new DatabaseSync(file,{readOnly:true});dbs.push(db);db.exec('PRAGMA query_only=ON; PRAGMA cache_size=-4096; BEGIN');}
    const [baseMeta,overlayMeta]=dbs.map(metadata);
    if(baseMeta.format!=='pbf' || overlayMeta.format!=='pbf')throw new Error('Both archives must contain vector PBF tiles');
    const baseBounds=baseMeta.bounds?.split(',').map(Number);
    if(!baseBounds || baseBounds.length!==4 || !baseBounds.every(Number.isFinite) || plan.bounds[0]<baseBounds[0] || plan.bounds[1]<baseBounds[1] || plan.bounds[2]>baseBounds[2] || plan.bounds[3]>baseBounds[3])throw new Error('Window exceeds base archive coverage');
    const vectorLayers=JSON.parse(baseMeta.json).vector_layers.filter(l=>!overlayNames.has(l.id));
    const declaredCore=vectorLayers.map(l=>l.id);
    if(!declaredCore.length || new Set(declaredCore).size!==declaredCore.length || declaredCore.some(name=>!coreNames.has(name)))throw new Error('Base metadata contains unknown/duplicate core layers');
    const externalMetadata=JSON.parse(overlayMeta.json).vector_layers;
    if(!same(externalMetadata.map(l=>l.id).sort(),[...overlayNames].sort()))throw new Error('External metadata layers differ from extension contract');
    const lookup='SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?';
    const queries=dbs.map(db=>{
      if(db.prepare('EXPLAIN QUERY PLAN '+lookup).all(0,0,0).some(r=>/SCAN\s/i.test(r.detail)))throw new Error('Source requires an indexed coordinate lookup');
      return db.prepare(lookup);
    });
    out=new DatabaseSync(partial);out.exec(`PRAGMA page_size=4096; PRAGMA journal_mode=DELETE; PRAGMA synchronous=FULL; PRAGMA cache_size=-8192; PRAGMA max_page_count=${Math.floor(maximumOutputBytes/4096)};
      CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT NOT NULL);
      CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID;`);
    const insert=out.prepare('INSERT INTO tiles VALUES(?,?,?,?)'),hashes=new Map(),counts={};let tiles=0,overlayTiles=0,baseTiles=0,overlayOnlyTiles=0,removedReferenceContourTiles=0;
    out.exec('BEGIN');
    for(const coordinate of coordinates) {
      if(tiles%100===0)guard();
      const [z]=coordinate,options={zoom:z,extentByLayer:contract.extentByLayer};
      const [baseRows,externalRows]=queries.map(q=>q.all(...coordinate));
      if(baseRows.length>1 || externalRows.length>1)throw new Error('Duplicate tile address in source');
      let base=baseRows[0]?.tile_data,external=externalRows[0]?.tile_data;
      if(base) {
        const allowed=plan.mode==='reference-control'?new Set([...coreNames,'contours']):coreNames;
        const layers=extractLayerPayloads(base,{...options,allowedLayers:allowed});
        if(layers.some(l=>l.name==='contours'))removedReferenceContourTiles++;
        base=selectTileLayers(base,coreNames,{...options,allowedLayers:allowed});
      }
      if(external){validateTerrainTile(external,z,contract);overlayTiles++;if(!base)overlayOnlyTiles++;}
      if(base)baseTiles++;
      const parts=[base,external].filter(Boolean);if(!parts.length)continue;
      for(const bytes of parts)accumulate(hashes,counts,coordinate,extractLayerPayloads(bytes,{...options,allowedLayers:allNames}));
      insert.run(...coordinate,mergeDisjointTiles(parts,{...options,allowedLayers:allNames}).tileData);tiles++;
    }
    out.exec('COMMIT');
    if(!tiles || !overlayTiles)throw new Error('Window must contain both usable data and overlay tiles');
    const expected=finish(hashes),actualHashes=new Map(),actualCounts={};let verified=0;
    for(const r of out.prepare('SELECT * FROM tiles ORDER BY zoom_level,tile_column,tile_row').iterate()) {
      if(verified%100===0)guard();
      accumulate(actualHashes,actualCounts,[r.zoom_level,r.tile_column,r.tile_row],extractLayerPayloads(r.tile_data,{zoom:r.zoom_level,allowedLayers:allNames,extentByLayer:contract.extentByLayer}));verified++;
    }
    if(verified!==tiles || !same(expected,finish(actualHashes)) || !same(Object.entries(counts).sort(),Object.entries(actualCounts).sort()))throw new Error('Stored layer payload conservation failed');
    const finalMetadata={...baseMeta,name:'RBT external terrain development window',bounds:plan.bounds.join(','),minzoom:String(plan.minzoom??0),maxzoom:String(plan.maxzoom??13),
      attribution:[baseMeta.attribution,overlayMeta.attribution].filter(Boolean).join(' | '),
      json:JSON.stringify({vector_layers:[...vectorLayers,...externalMetadata]})};
    delete finalMetadata.center;
    const mi=out.prepare('INSERT INTO metadata VALUES(?,?)');out.exec('BEGIN');for(const [k,v] of Object.entries(finalMetadata))mi.run(k,v);out.exec('COMMIT');
    if(out.prepare('PRAGMA quick_check').get().quick_check!=='ok')throw new Error('Output SQLite integrity failure');
    guard();if(!same(before,inputs.map(snapshot)))throw new Error('Source changed during composition');
    out.close();out=null;fs.renameSync(partial,output);
    const result={formatVersion:1,status:'development-window-validated',mode:plan.mode,parityAccepted:false,wholeSourceValidated:false,output,bounds:plan.bounds,
      minzoom:plan.minzoom??0,maxzoom:plan.maxzoom??13,coordinates:coordinates.length,tiles,baseTiles,overlayTiles,overlayOnlyTiles,removedReferenceContourTiles,
      declaredLayers:[...declaredCore,...overlayNames],absentCoreMetadataLayers:[...coreNames].filter(name=>!declaredCore.includes(name)),
      layerCounts:counts,layerPayloadSha256:expected,outputSha256:fileSha(output),outputBytes:fs.statSync(output).size,
      inputs:inputs.map((file,i)=>({file,...before[i]})),overlaySourceSha256:fingerprint.sha256,sourceFingerprintRecomputed:false,
      fingerprintNote:'Previously computed full-file fingerprint checked against path/size/mtime; this run validates every selected overlay tile and proves stored Layer-byte conservation, not the whole source.',
      baseBuild,baseBuildManifestSha256:baseBuild?sha(fs.readFileSync(plan.base+'.build.json')):null,
      extensionContractSha256:sha(fs.readFileSync(plan.contract??path.join(repositoryRoot,'config/terrain-overlay-contract.json'))),elapsedSeconds:(Date.now()-started)/1000,completedUtc:new Date().toISOString()};
    fs.writeFileSync(receipt,JSON.stringify(result,null,2)+'\n',{flag:'wx'});return result;
  }catch(error){fs.writeFileSync(receipt,JSON.stringify({status:'failed',parityAccepted:false,error:String(error),partial,completedUtc:new Date().toISOString()},null,2)+'\n',{flag:'wx'});throw error;}
  finally {out?.close();for(const db of dbs)db.close();}
}
