/** Publish validated regional maps and local preview assets into a fresh deployment. */
import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {pipeline} from 'node:stream/promises';
import {fileURLToPath} from 'node:url';
import {DatabaseSync} from 'node:sqlite';
import {loadCandidateProvenance} from './lib/candidate-provenance.mjs';

const root=fileURLToPath(new URL('../',import.meta.url));
const args=process.argv.slice(2);
const opt=(key)=>{const i=args.indexOf(key);return i<0?null:args[i+1];};
const output=path.resolve(opt('--output')??'');
const reference=path.resolve(opt('--reference')??'');
if(!opt('--output')||!opt('--reference'))throw new Error('Required: --reference DIRECTORY --output FRESH-DIRECTORY --candidate ID=ARCHIVE (repeatable)');
if(fs.existsSync(output))throw new Error('Publication requires a fresh directory; preserve earlier deployments');
const inside=(base,target)=>{const relative=path.relative(base,target);return relative===''||(!relative.startsWith('..'+path.sep)&&relative!=='..'&&!path.isAbsolute(relative));};
// Resolve the existing ancestor, including junctions, before creating output.
let ancestor=path.dirname(output),tail=[path.basename(output)];
while(!fs.existsSync(ancestor)){tail.unshift(path.basename(ancestor));ancestor=path.dirname(ancestor);}
const canonicalOutput=path.join(fs.realpathSync(ancestor),...tail),canonicalReference=fs.realpathSync(reference);
if(inside(canonicalReference,canonicalOutput))throw new Error('Cannot publish into reference assets');
const candidates=[];
for(let i=0;i<args.length;i++)if(args[i]==='--candidate'){
  const value=args[++i]??'',split=value.indexOf('='),id=value.slice(0,split),archive=path.resolve(value.slice(split+1));
  if(split<1||!(/^[a-z][a-z0-9-]{0,40}$/).test(id)||candidates.some(item=>item.id===id))throw new Error('Candidate IDs must be unique lowercase names');
  if(inside(canonicalOutput,fs.realpathSync(archive)))throw new Error('Input archive is inside output');
  candidates.push({id,archive});
}
if(!candidates.length)throw new Error('At least one validated candidate is required');
for(const item of candidates)item.provenance=await loadCandidateProvenance(item.archive);
const hash=async file=>{const digest=createHash('sha256');await pipeline(fs.createReadStream(file),digest);return digest.digest('hex');};
const original=JSON.parse(fs.readFileSync(path.join(reference,'config/config.json'),'utf8'));
const styleIds=JSON.parse(fs.readFileSync(path.join(root,'config/comparison-cases.json'),'utf8')).styles;
const terrain=path.join(reference,'data/TERRAIN.mbtiles');
if(!fs.statSync(terrain).isFile())throw new Error('Reference terrain is missing');
const terrainBefore=fs.statSync(terrain,{bigint:true});
fs.mkdirSync(output,{recursive:true});
fs.mkdirSync(path.join(output,'data'));fs.mkdirSync(path.join(output,'config'));
fs.cpSync(path.join(reference,'fonts'),path.join(output,'fonts'),{recursive:true,errorOnExist:true,force:false});
// Immutable shared terrain: no duplicate 111-GB copy on the same volume.
// A normal copy is used when publishing onto a different filesystem.
let terrainMode='hard-link';
try{fs.linkSync(terrain,path.join(output,'data/TERRAIN.mbtiles'));}
catch(error){if(error.code!=='EXDEV')throw error;terrainMode='copy';await fs.promises.copyFile(terrain,path.join(output,'data/TERRAIN.mbtiles'),fs.constants.COPYFILE_EXCL);}
const config={options:{paths:{root:'..',fonts:'fonts',styles:'styles',sprites:'styles',mbtiles:'data'},
  serveAllFonts:true,maxScaleFactor:2,minRendererPoolSizes:[0,0],maxRendererPoolSizes:[1,1]},
  data:{TERRAIN:{mbtiles:'TERRAIN.mbtiles',encoding:'mapbox',tileSize:256}},styles:{}};
const published=[];
// Bounded parallel publication; each input's provenance is already independently verified.
async function publish(item){
  const filename=path.basename(item.archive),target=path.join(output,'data',filename);
  if(fs.existsSync(target))throw new Error('Colliding archive filenames');
  await fs.promises.copyFile(item.archive,target,fs.constants.COPYFILE_EXCL);
  const digest=await hash(target);
  const expected=item.provenance.archiveSha256??JSON.parse(fs.readFileSync(item.provenance.receipt,'utf8')).outputSha256;
  if(digest!==expected)throw new Error('Copied candidate digest differs: '+item.id);
  const db=new DatabaseSync(target,{readOnly:true});let metadata;
  try{metadata=Object.fromEntries(db.prepare('SELECT name,value FROM metadata').all().map(row=>[row.name,row.value]));}finally{db.close();}
  const sourceId='RBT-'+item.id.toUpperCase();config.data[sourceId]={mbtiles:filename};
  const cameras={sweden:[18.0686,59.3293],washington:[-77.0365,38.8977]};
  for(const id of styleIds){
    const directory=id+'-'+item.id.toUpperCase(),source=path.join(reference,'styles',id);
    fs.cpSync(source,path.join(output,'styles',directory),{recursive:true,errorOnExist:true,force:false});
    const style=JSON.parse(fs.readFileSync(path.join(source,'style.json'),'utf8'));
    style.name=id+' / '+item.id+' / BattleStaffTools';
    style.sources.RBT.url='mbtiles://{'+sourceId+'}';
    style.layers=style.layers.filter(layer=>layer['source-layer']!=='contours');
    style.metadata??={};style.metadata['rbt:deployment']={candidate:item.id,parityAccepted:false,contours:false};
    style.center=cameras[item.id]??metadata.center?.split(',').slice(0,2).map(Number)??[0,0];style.zoom=11;
    fs.writeFileSync(path.join(output,'styles',directory,'style.json'),JSON.stringify(style,null,2)+'\n');
    config.styles[directory]={style:directory+'/style.json',serve_data:true,serve_rendered:true};
  }
  const proof=JSON.parse(fs.readFileSync(item.provenance.receipt,'utf8'));
  fs.writeFileSync(target+'.original-publication.json',JSON.stringify(proof,null,2)+'\n');
  return {id:item.id,path:'data/'+filename,bytes:fs.statSync(target).size,sha256:digest,
    originalArchive:item.archive,originalReceipt:item.provenance.receipt,originalReceiptSha256:item.provenance.receiptSha256,
    status:item.provenance.status,tiles:item.provenance.tiles,features:item.provenance.features,
    familyCoverage:item.provenance.familyProfiles,parityAccepted:false};
}
for(let i=0;i<candidates.length;i+=2)published.push(...await Promise.all(candidates.slice(i,i+2).map(publish)));
const terrainAfter=fs.statSync(terrain,{bigint:true});
if(['size','ino','dev','mtimeNs'].some(key=>terrainBefore[key]!==terrainAfter[key]))throw new Error('Reference terrain changed');
fs.writeFileSync(path.join(output,'config/config.json'),JSON.stringify(config,null,2)+'\n');
const manifest={kind:'tileserver-regional-deployment-v1',status:'published-development',createdUtc:new Date().toISOString(),
  referenceAssets:reference,originalConfigSha256:await hash(path.join(reference,'config/config.json')),
  archives:published,terrain:{path:'data/TERRAIN.mbtiles',source:terrain,mode:terrainMode,bytes:Number(terrainAfter.size)},
  originalAbsentStyles:Object.keys(original.styles).filter(id=>!fs.existsSync(path.join(reference,'styles',id,'style.json'))),
  contours:false,peaks:false,parityAccepted:false,
  note:'Independent map copies and derived styles. Shared original terrain is immutable. Build scratch and signed historical evidence remain in project outputs. Original proof copies are historical receipts, not relocated producer receipts.'};
fs.writeFileSync(path.join(output,'publication.json'),JSON.stringify(manifest,null,2)+'\n');
console.log(JSON.stringify({status:manifest.status,output,archives:published.map(item=>item.id),styles:Object.keys(config.styles).length,terrainMode}));
