/** Render matched local ABT/Planetiler MBTiles with the installed Node renderer. */
import fs from 'node:fs';
import path from 'node:path';
import {createRequire} from 'node:module';
import {createHash} from 'node:crypto';
import {gunzipSync} from 'node:zlib';
import {DatabaseSync} from 'node:sqlite';
import {PNG} from 'pngjs';
import pixelmatch from 'pixelmatch';
import {validateStyleMin} from '@maplibre/maplibre-gl-style-spec';
import {getFontsPbf,listFonts} from '../node_modules/tileserver-gl/src/utils.js';

const require=createRequire(import.meta.url);
const args=process.argv.slice(2);
if(args.length!==2 || args[0]!=='--spec')throw new Error('Usage: node scripts/render-abt-comparison.mjs --spec FILE');
const specification=JSON.parse(fs.readFileSync(args[1],'utf8'));
const positive=(value,name)=>{if(!Number.isSafeInteger(value)||value<=0)throw new Error('Positive finite '+name+' required');return value;};
const maximumRequests=positive(specification.maximum_requests,'maximum_requests');
const maximumBytes=positive(specification.maximum_tile_bytes,'maximum_tile_bytes');
const maximumTileSize=positive(specification.maximum_tile_size_bytes??16*2**20,'maximum_tile_size_bytes');
if(!Array.isArray(specification.themes)||!specification.themes.length||!Array.isArray(specification.views)||!specification.views.length)throw new Error('Explicit themes and views required');
for(const row of [...specification.themes,...specification.views.map(view=>view.id)])if(typeof row!=='string'||!/^[A-Za-z0-9_-]+$/.test(row))throw new Error('Safe unique theme/view names required');
if(new Set(specification.themes).size!==specification.themes.length||new Set(specification.views.map(view=>view.id)).size!==specification.views.length)throw new Error('Duplicate theme or view');
const output=path.resolve(specification.output);
if(!path.isAbsolute(specification.output)||fs.existsSync(output))throw new Error('Fresh absolute output directory required');
for(const view of specification.views){
 if(!Array.isArray(view.center)||view.center.length!==2||!view.center.every(Number.isFinite)||Math.abs(view.center[0])>180||Math.abs(view.center[1])>85.051129||!Number.isFinite(view.zoom)||view.zoom<0||view.zoom>24)throw new Error('Invalid view center or zoom');
 for(const dimension of ['width','height'])if(positive(view[dimension],dimension)>2048)throw new Error('Bounded viewport required');
 if(![view.bearing??0,view.pitch??0].every(Number.isFinite))throw new Error('Invalid bearing/pitch');
}
const mbgl=require('@maplibre/maplibre-gl-native');
const rendererVersion=require('@maplibre/maplibre-gl-native/package.json').version;
const digest=bytes=>createHash('sha256').update(bytes).digest('hex');
const stamp=file=>{const stat=fs.statSync(file,{bigint:true});return {device:String(stat.dev),inode:String(stat.ino),bytes:String(stat.size),mtime_ns:String(stat.mtimeNs)};};
const sameStamp=(a,b)=>JSON.stringify(a)===JSON.stringify(b);
const assets=new Map();
function asset(file){
 const absolute=fs.realpathSync.native(file),before=stamp(absolute),bytes=fs.readFileSync(absolute);
 const previous=assets.get(absolute);
 if(!sameStamp(before,stamp(absolute))||(previous&&!sameStamp(previous.identity,before)))throw new Error('Render asset changed: '+absolute);
 assets.set(absolute,{path:absolute,identity:before,sha256:digest(bytes)});
 return bytes;
}
const databases=[];
let requests=0,tileBytes=0,missingTiles=0;
const messages=[];
mbgl.on('message',message=>{if(message.severity==='ERROR')messages.push(message);});
function openArchive(row){
 const file=typeof row==='string'?row:row.path;
 if(!path.isAbsolute(file)||!file.toLowerCase().endsWith('.mbtiles'))throw new Error('Absolute local MBTiles input required');
 const filename=fs.realpathSync.native(file),identity=stamp(filename);
 if(typeof row==='object'&&row.bytes!==undefined&&BigInt(row.bytes)!==BigInt(identity.bytes))throw new Error('Declared archive size differs');
 const db=new DatabaseSync(filename,{readOnly:true});
 db.exec('PRAGMA query_only=ON; PRAGMA cache_size=-4096');
 const metadata=Object.fromEntries(db.prepare('SELECT name,value FROM metadata').all().map(item=>[item.name,item.value]));
 const size=db.prepare('SELECT length(tile_data) AS bytes FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?');
 const read=db.prepare('SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?');
 const result={filename,identity,db,metadata,declared_sha256:row.sha256??null,get(z,x,y){
  if(![z,x,y].every(Number.isSafeInteger)||z<0||z>26||x<0||y<0||x>=2**z||y>=2**z)throw new Error('Invalid tile coordinate');
  const coordinate=[z,x,2**z-1-y],length=size.get(...coordinate)?.bytes;
  if(length===undefined){missingTiles++;return undefined;}
  if(length>maximumTileSize||tileBytes+length>maximumBytes)throw new Error('Tile read budget exceeded');
  const bytes=Buffer.from(read.get(...coordinate).tile_data);tileBytes+=bytes.length;
  return bytes[0]===31&&bytes[1]===139?gunzipSync(bytes,{maxOutputLength:maximumTileSize}):bytes;
 }};
 databases.push(result);return result;
}
fs.mkdirSync(output,{recursive:true});
try {
 const archives={reference:openArchive(specification.reference),candidate:openArchive(specification.candidate)};
 const shared=Object.fromEntries(Object.entries(specification.shared_sources??{}).map(([name,row])=>[name,openArchive(row)]));
 const fonts=await listFonts(specification.fonts),fontCache=new Map();
 async function glyph(url){
  const match=/^glyphs:\/\/([^/]+)\/(\d+-\d+)\.pbf$/.exec(url);
  if(!match)throw new Error('Invalid local glyph request');
  const names=decodeURIComponent(match[1]);
  for(const name of names.split(',')){
   if(path.basename(name)!==name||name==='.'||name==='..')throw new Error('Invalid font name');
   asset(path.join(specification.fonts,name,match[2]+'.pbf'));
  }
  const key=names+'/'+match[2];
  if(!fontCache.has(key))fontCache.set(key,await getFontsPbf(null,specification.fonts,names,match[2],fonts));
  return fontCache.get(key);
 }
 async function draw(base,theme,view,side){
  const style=structuredClone(base),sources={...shared,[specification.style_source??'RBT']:archives[side]};
  style.glyphs='glyphs://{fontstack}/{range}.pbf';
  if(style.sprite)style.sprite='sprites://'+theme+'/sprite';
  for(const [name,source] of Object.entries(style.sources)){
   const archive=sources[name];
   if(!archive)throw new Error('Missing explicit shared/source archive '+name);
   delete source.url;source.tiles=['tiles://'+name+'/{z}/{x}/{y}'];
   if(archive.metadata.minzoom!==undefined)source.minzoom=Number(archive.metadata.minzoom);
   if(archive.metadata.maxzoom!==undefined)source.maxzoom=Number(archive.metadata.maxzoom);
  }
  const styleErrors=validateStyleMin(style);if(styleErrors.length)throw new Error(JSON.stringify(styleErrors));
  const errorsBefore=messages.length;
  const map=new mbgl.Map({ratio:1,request:(request,callback)=>{
   Promise.resolve().then(async()=>{
    if(++requests>maximumRequests)throw new Error('Render request budget exceeded');
    const url=request.url;
    if(url.startsWith('glyphs://'))return {data:await glyph(url)};
    if(url.startsWith('sprites://')){
     const match=/^sprites:\/\/([A-Za-z0-9_-]+)\/sprite(@2x)?\.(json|png)$/.exec(url);
     if(!match||match[1]!==theme)throw new Error('Invalid sprite request');
     return {data:asset(path.join(specification.styles,'RBT-'+theme,'sprite'+(match[2]??'')+'.'+match[3]))};
    }
    const match=/^tiles:\/\/([^/]+)\/(\d+)\/(\d+)\/(\d+)$/.exec(url);
    if(!match||!sources[match[1]])throw new Error('Unexpected external render request '+url);
    const data=sources[match[1]].get(...match.slice(2).map(Number));return data?{data}:{};
   }).then(value=>callback(null,value),error=>callback(error));
  }});
  try {
   map.load(style);
   const raw=await new Promise((resolve,reject)=>{
    const timer=setTimeout(()=>reject(new Error('Bounded native render timed out')),60000);
    map.render({center:view.center,zoom:view.zoom,width:view.width,height:view.height,bearing:view.bearing??0,pitch:view.pitch??0},(error,bytes)=>{clearTimeout(timer);error?reject(error):resolve(bytes);});
   });
   if(messages.length!==errorsBefore)throw new Error(JSON.stringify(messages.slice(errorsBefore)));
   const image={width:view.width,height:view.height,data:Buffer.from(raw)};
   if(image.data.length!==view.width*view.height*4)throw new Error('Unexpected native image size');
   const png=PNG.sync.write(image),name=theme+'-'+view.id+'-'+side+'.png';
   fs.writeFileSync(path.join(output,name),png,{flag:'wx'});return {image,name,sha256:digest(png)};
  } finally {map.release();}
 }
 const results=[];
 for(const theme of specification.themes){
  const base=JSON.parse(asset(path.join(specification.styles,'RBT-'+theme,'style.json')));
  for(const view of specification.views){
   const reference=await draw(base,theme,view,'reference');
   const candidate=await draw(base,theme,view,'candidate');
   const difference=new PNG({width:view.width,height:view.height});
   const changed=pixelmatch(reference.image.data,candidate.image.data,difference.data,view.width,view.height,{threshold:0.1,includeAA:false});
   const differenceName=theme+'-'+view.id+'-difference.png';fs.writeFileSync(path.join(output,differenceName),PNG.sync.write(difference),{flag:'wx'});
   results.push({theme,view,reference:{file:reference.name,sha256:reference.sha256},candidate:{file:candidate.name,sha256:candidate.sha256},difference:differenceName,changed_pixels:changed,changed_fraction:changed/(view.width*view.height)});
  }
 }
 for(const row of databases)if(!sameStamp(row.identity,stamp(row.filename)))throw new Error('Rendered archive changed');
 for(const row of assets.values())if(!sameStamp(row.identity,stamp(row.path)))throw new Error('Render asset changed');
 const report={status:'rendered-for-cartographic-review',results,requests,tile_bytes:tileBytes,missing_tiles:missingTiles,errors:messages,assets:[...assets.values()],
  renderer:{name:'MapLibre GL Native',version:rendererVersion,node:process.version,node_abi:process.versions.modules,executable:process.execPath,addon_sha256:digest(fs.readFileSync(require.resolve('@maplibre/maplibre-gl-native/lib/node-v'+process.versions.modules+'/mbgl.node')))},
  archives:databases.map(({filename,identity,declared_sha256})=>({path:filename,identity,declared_sha256})),acceptance:'Pixel metrics are diagnostic; meaningful differences require semantic/cartographic review.'};
 fs.writeFileSync(path.join(output,'comparison.json'),JSON.stringify(report,null,2)+'\n',{flag:'wx'});
} catch(error){
 fs.writeFileSync(path.join(output,'comparison.failed.json'),JSON.stringify({status:'failed',error:String(error),requests,tile_bytes:tileBytes,errors:messages},null,2)+'\n',{flag:'wx'});
 throw error;
} finally {for(const row of databases)row.db.close();}
