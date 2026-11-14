import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { extractLayerPayloads, mergeDisjointTiles } from './mvt-layer-merge.mjs';
import { generatedPath } from './output-path.mjs';

const query='SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row';
const key=row=>[row.zoom_level,row.tile_column,row.tile_row];
const compare=(a,b)=>a[0]-b[0] || a[1]-b[1] || a[2]-b[2];
function address(row) {
  const [z,x,t]=key(row);
  if(![z,x,t].every(Number.isInteger) || z<0 || z>13 || x<0 || t<0 || x>=2**z || t>=2**z)throw new Error('Invalid source tile address');
}
function accumulate(hashes,counts,row,layers) {
  for(const layer of layers) {
    if(!hashes.has(layer.name))hashes.set(layer.name,createHash('sha256'));
    const frame=Buffer.alloc(24);key(row).forEach((value,index)=>frame.writeUInt32BE(value,index*4));
    frame.writeUInt32BE(Buffer.byteLength(layer.name),12);frame.writeBigUInt64BE(BigInt(layer.payload.length),16);
    hashes.get(layer.name).update(frame).update(layer.name).update(layer.payload);
    const count=counts[layer.name]??={tiles:0,features:0};count.tiles++;count.features+=layer.features;
  }
}
const finish=hashes=>Object.fromEntries([...hashes].sort(([a],[b])=>a.localeCompare(b)).map(([name,hash])=>[name,hash.digest('hex')]));

/** Internal wire stage. The Python runner verifies input provenance and budgets. */
export function mergeArchives(plan, {outputPath=generatedPath,extractLayers=extractLayerPayloads,mergeTiles=mergeDisjointTiles}={}) {
  const mode=plan.verificationMode??'deep';
  if(!['routine','deep'].includes(mode))throw new Error('Unknown archive merge verification mode');
  const output=outputPath(plan.output),report=outputPath(plan.report);
  if(!Array.isArray(plan.sources) || plan.sources.length<2 || plan.sources.length>64 || !Number.isSafeInteger(plan.maximumOutputBytes) || plan.maximumOutputBytes<4096)throw new Error('Invalid archive merge plan');
  if(fs.existsSync(output) || fs.existsSync(report))throw new Error('Merge stage requires fresh output and report');
  const owners=new Set();
  for(const source of plan.sources) {
    if(!source.layers?.length || path.resolve(source.archive)===output)throw new Error('Invalid source layer ownership/path');
    for(const name of source.layers) {if(owners.has(name) || name==='contours')throw new Error('Overlapping/excluded archive layer ownership: '+name);owners.add(name);}
  }
  fs.mkdirSync(path.dirname(output),{recursive:true});fs.mkdirSync(path.dirname(report),{recursive:true});
  const sources=[];let database;
  try {
    for(const source of plan.sources) {
      const db=new DatabaseSync(source.archive,{readOnly:true});sources.push({db,allowed:new Set(source.layers),previous:undefined,row:undefined,tiles:0,expectedTiles:source.expectedTiles});
      db.exec('PRAGMA query_only=ON; PRAGMA cache_size=-2048');
      if(db.prepare('EXPLAIN QUERY PLAN '+query).all().some(row=>/TEMP B-TREE/i.test(row.detail)))throw new Error('Source needs an indexed coordinate scan; refusing unbounded sort');
      const scan=db.prepare(query).iterate();sources.at(-1).scan=scan;sources.at(-1).row=scan.next().value;
    }
    database=new DatabaseSync(output);
    database.exec(`PRAGMA page_size=4096; PRAGMA journal_mode=DELETE; PRAGMA synchronous=FULL; PRAGMA cache_size=-8192; PRAGMA max_page_count=${Math.floor(plan.maximumOutputBytes/4096)};
      CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT NOT NULL);
      CREATE TABLE tiles(zoom_level INTEGER NOT NULL,tile_column INTEGER NOT NULL,tile_row INTEGER NOT NULL,tile_data BLOB NOT NULL,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID;`);
    const insert=database.prepare('INSERT INTO tiles VALUES(?,?,?,?)');
    const hashes=new Map(),counts={};let tiles=0,overlaps=0,copied=0;
    database.exec('BEGIN IMMEDIATE');
    while(sources.some(source=>source.row)) {
      const first=sources.filter(source=>source.row).reduce((a,b)=>compare(key(a.row),key(b.row))<=0?a:b).row;
      const group=sources.filter(source=>source.row && compare(key(source.row),key(first))===0);
      for(const source of group) {
        address(source.row);
        if(source.previous && compare(source.previous,key(source.row))>=0)throw new Error('Duplicate/unsorted source tile coordinate');
        const layers=extractLayers(source.row.tile_data,{zoom:first.zoom_level,allowedLayers:source.allowed});
        if(mode==='deep')accumulate(hashes,counts,first,layers);
        else for(const layer of layers){const count=counts[layer.name]??={tiles:0,features:0};count.tiles++;count.features+=layer.features;}
        source.tiles++;
      }
      const merged=mergeTiles(group.map(source=>source.row.tile_data),{zoom:first.zoom_level,allowedLayers:owners});
      insert.run(...key(first),merged.tileData);tiles++;if(merged.copiedUnchanged)copied++;else overlaps++;
      for(const source of group) {source.previous=key(source.row);source.row=source.scan.next().value;}
      if(tiles%500===0) {database.exec('COMMIT; BEGIN IMMEDIATE');if(tiles%10000===0)console.log('Merged tiles='+tiles);}
    }
    database.exec('COMMIT');
    if(!tiles)throw new Error('No source tiles to merge');
    for(const source of sources)if(source.expectedTiles!==undefined && source.tiles!==source.expectedTiles)throw new Error('Source tile count differs from whole-family QA');
    const metadata=database.prepare('INSERT INTO metadata VALUES(?,?)');
    database.exec('BEGIN');for(const [name,value] of Object.entries(plan.metadata))metadata.run(name,String(value));database.exec('COMMIT');
    let actual;
    if(mode==='deep') {
      if(database.prepare('PRAGMA quick_check').get().quick_check!=='ok')throw new Error('Merged SQLite quick_check failed');
      const expected=finish(hashes),actualHashes=new Map(),actualCounts={};let verifiedTiles=0;
      for(const row of database.prepare(query).iterate()) {accumulate(actualHashes,actualCounts,row,extractLayers(row.tile_data,{zoom:row.zoom_level,allowedLayers:owners}));verifiedTiles++;}
      actual=finish(actualHashes);
      if(verifiedTiles!==tiles || JSON.stringify(expected)!==JSON.stringify(actual) || JSON.stringify(Object.entries(counts).sort())!==JSON.stringify(Object.entries(actualCounts).sort()))throw new Error('Stored layer payload conservation failed');
    }
    const result={status:'pass',verificationMode:mode,parityAccepted:false,tiles,copiedTiles:copied,combinedTiles:overlaps,layerCounts:counts,
      sourceCount:sources.length,completedSources:sources.filter(source=>!source.row).length,
      sources:sources.map((source,index)=>({archive:plan.sources[index].archive,tiles:source.tiles,complete:!source.row})),
      coverage:{inlineSourcePayloadValidation:true,mergeCounters:true,fullStoredPayloadConservation:mode==='deep',wholeDatabaseIntegrity:mode==='deep'},
      conservation:mode==='deep'?'Coordinate-framed complete Layer payload SHA-256 and counts agree before and after storage.':'All declared sources exhausted during merge, layer ownership and tile addresses checked inline, inserts and transaction completed.'};
    if(mode==='deep')result.layerPayloadSha256=actual;
    fs.writeFileSync(report,JSON.stringify(result,null,2)+'\n',{flag:'wx'});return result;
  } finally {
    if(database)database.close();
    for(const source of sources) {source.scan?.return();source.db.close();}
  }
}
