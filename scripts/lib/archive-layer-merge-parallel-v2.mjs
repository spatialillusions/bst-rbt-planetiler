import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { generatedPath } from './output-path.mjs';
import { OrderedWorkerPool } from './ordered-worker-pool.mjs';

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
export async function mergeArchivesParallel(plan) {
  const output=generatedPath(plan.output),report=generatedPath(plan.report);
  if(!Array.isArray(plan.sources) || plan.sources.length<2 || plan.sources.length>64 || !Number.isSafeInteger(plan.maximumOutputBytes) || plan.maximumOutputBytes<4096)throw new Error('Invalid archive merge plan');
  if(fs.existsSync(output) || fs.existsSync(report))throw new Error('Merge stage requires fresh output and report');
  const owners=new Set();
  for(const source of plan.sources) {
    if(!source.layers?.length || path.resolve(source.archive)===output)throw new Error('Invalid source layer ownership/path');
    for(const name of source.layers) {if(owners.has(name) || name==='contours')throw new Error('Overlapping/excluded archive layer ownership: '+name);owners.add(name);}
  }
  fs.mkdirSync(path.dirname(output),{recursive:true});fs.mkdirSync(path.dirname(report),{recursive:true});
  const threads=plan.threads??8,maximumTileBytes=plan.maximumTileBytes??128*1024*1024;
  if(!Number.isSafeInteger(maximumTileBytes)||maximumTileBytes<1||maximumTileBytes>128*1024*1024)throw new Error('Invalid tile byte budget');
  const pool=new OrderedWorkerPool(new URL('./tile-merge-task-v2.mjs',import.meta.url),{threads,maximumInputBytes:maximumTileBytes,maximumResultBytes:2*maximumTileBytes});
  const sources=[];let database;
  try {
    for(const source of plan.sources) {
      const db=new DatabaseSync(source.archive,{readOnly:true});sources.push({db,archive:source.archive,allowed:new Set(source.layers),previous:undefined,row:undefined,tiles:0,expectedTiles:source.expectedTiles});
      db.exec('PRAGMA query_only=ON; PRAGMA cache_size=-2048');
      if(db.prepare('EXPLAIN QUERY PLAN '+query).all().some(row=>/TEMP B-TREE/i.test(row.detail)))throw new Error('Source needs an indexed coordinate scan; refusing unbounded sort');
      const scan=db.prepare(query).iterate();sources.at(-1).scan=scan;sources.at(-1).row=scan.next().value;
    }
    database=new DatabaseSync(output);
    database.exec(`PRAGMA page_size=4096; PRAGMA journal_mode=DELETE; PRAGMA synchronous=FULL; PRAGMA cache_size=-8192; PRAGMA max_page_count=${Math.floor(plan.maximumOutputBytes/4096)};
      CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT NOT NULL);
      CREATE TABLE tiles(zoom_level INTEGER NOT NULL,tile_column INTEGER NOT NULL,tile_row INTEGER NOT NULL,tile_data BLOB NOT NULL,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID;`);
    const insert=database.prepare('INSERT INTO tiles VALUES(?,?,?,?)');
    const hashes=new Map(),counts={};let tiles=0,overlaps=0,copied=0,emptyInputs=0,emptyTiles=0;
    database.exec('BEGIN IMMEDIATE');
    while(sources.some(source=>source.row)) {
      const first=sources.filter(source=>source.row).reduce((a,b)=>compare(key(a.row),key(b.row))<=0?a:b).row;
      const group=sources.filter(source=>source.row && compare(key(source.row),key(first))===0);
      for(const source of group) {
        address(source.row);
        if(source.previous && compare(source.previous,key(source.row))>=0)throw new Error('Duplicate/unsorted source tile coordinate');
        source.tiles++;
      }
      const inputs=group.map(source=>({archive:source.archive,bytes:source.row.tile_data,layers:[...source.allowed]}));
      const inputBytes=inputs.reduce((sum,input)=>sum+input.bytes.length,0);
      if(inputBytes>maximumTileBytes)throw new Error('Combined compressed inputs exceed tile budget');
      await pool.submit({inputs,tileAddress:key(first),zoom:first.zoom_level,owners:[...owners],maximumTileBytes},Math.max(1,inputBytes),merged=>{
        emptyInputs+=merged.emptyInputs;if(merged.emptyOutput)emptyTiles++;
        accumulate(hashes,counts,first,merged.layers);
        insert.run(...key(first),merged.tileData);tiles++;if(merged.copiedUnchanged)copied++;else overlaps++;
        if(tiles%500===0){database.exec('COMMIT; BEGIN IMMEDIATE');if(tiles%10000===0)console.log('Merged tiles='+tiles);}
      });
      for(const source of group){source.previous=key(source.row);source.row=source.scan.next().value;}
    }
    await pool.drain();const mergeWorkers=pool.diagnostics();database.exec('COMMIT');
    if(!tiles)throw new Error('No source tiles to merge');
    for(const source of sources)if(source.expectedTiles!==undefined && source.tiles!==source.expectedTiles)throw new Error('Source tile count differs from whole-family QA');
    const metadata=database.prepare('INSERT INTO metadata VALUES(?,?)');
    database.exec('BEGIN');for(const [name,value] of Object.entries(plan.metadata))metadata.run(name,String(value));database.exec('COMMIT');
    if(database.prepare('PRAGMA quick_check').get().quick_check!=='ok')throw new Error('Merged SQLite quick_check failed');
    const expected=finish(hashes),actualHashes=new Map(),actualCounts={};let verifiedTiles=0,verifiedEmptyTiles=0;
    for(const row of database.prepare(query).iterate()) {
      const bytes=row.tile_data;
      await pool.submit({inputs:[{bytes,layers:[...owners]}],zoom:row.zoom_level,maximumTileBytes,verify:true},Math.max(1,bytes.length),result=>{
        accumulate(actualHashes,actualCounts,row,result.layers);verifiedTiles++;if(result.emptyOutput)verifiedEmptyTiles++;
      });
    }
    await pool.drain();
    const actual=finish(actualHashes);
    if(verifiedEmptyTiles!==emptyTiles || verifiedTiles!==tiles || JSON.stringify(expected)!==JSON.stringify(actual) || JSON.stringify(Object.entries(counts).sort())!==JSON.stringify(Object.entries(actualCounts).sort()))throw new Error('Stored layer payload conservation failed');
    const result={status:'pass',parityAccepted:false,tiles,emptySourceTileContributions:emptyInputs,emptyOutputTiles:emptyTiles,emptyPolicy:'Only the zero-field protobuf Tile is empty; malformed nonempty containers remain rejected and tile coordinates remain present.',copiedTiles:copied,combinedTiles:overlaps,layerCounts:counts,layerPayloadSha256:actual,
      workers:{merge:mergeWorkers,all:pool.diagnostics()},conservation:'SHA-256 of coordinate-framed complete Layer payload bytes per layer agrees before and after SQLite storage; single-source tile blobs are copied unchanged.'};
    fs.writeFileSync(report,JSON.stringify(result,null,2)+'\n',{flag:'wx'});return result;
  } finally {
    await pool.close();
    if(database)database.close();
    for(const source of sources) {source.scan?.return();source.db.close();}
  }
}
