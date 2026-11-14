/** Add the validated independent SEAICE archive to fresh derived config/styles. */
import fs from 'node:fs';import path from 'node:path';import {createHash} from 'node:crypto';
import {validateStyleMin} from '@maplibre/maplibre-gl-style-spec';import {addSeaIce} from './lib/sea-ice-style-v4.mjs';
const args=process.argv.slice(2),opt=(k,d)=>{const i=args.indexOf(k);return i<0?d:args[i+1]};
const root=path.resolve(import.meta.dirname,'..'),base=path.resolve(opt('--base-config',path.join(root,'test-data/tileserver-gl/config/config.json'))),output=path.resolve(opt('--output'));
const familyFile=path.resolve(opt('--family')),family=JSON.parse(fs.readFileSync(familyFile,'utf8'));
if(family.status!=='validated-sea-ice-cartographic-display'||family.nextBuildReady!==true)throw new Error('Sea-ice family is not accepted');
function sha(p){const h=createHash('sha256'),fd=fs.openSync(p,'r'),b=Buffer.alloc(8*1024**2);try{let n;while((n=fs.readSync(fd,b,0,b.length,null)))h.update(b.subarray(0,n));return h.digest('hex');}finally{fs.closeSync(fd);}}
for(const [p,h]of [[family.archive,family.archiveSha256],[family.edgeArchive,family.edgeArchiveSha256]])if(sha(p)!==h)throw new Error('Archive differs from accepted family');
if(fs.existsSync(output))throw new Error('Fresh deployment directory required');
const protectedTree=path.join(root,'test-data/tileserver-gl'),protectedRoot=fs.existsSync(protectedTree)?fs.realpathSync(protectedTree):null;
const parent=fs.realpathSync(path.dirname(output));if(protectedRoot&&(parent===protectedRoot||parent.startsWith(protectedRoot+path.sep)))throw new Error('Original tree is protected');
const original=JSON.parse(fs.readFileSync(base,'utf8')),baseHash=sha(base),config=structuredClone(original),p=original.options.paths;
const oldRoot=path.resolve(path.dirname(base),p.root??''),stylesRoot=path.resolve(oldRoot,p.styles??'');
const sourceStyleRoot=fs.realpathSync(stylesRoot),inside=path.relative(sourceStyleRoot,parent);if(!inside||(!inside.startsWith('..'+path.sep)&&inside!=='..'&&!path.isAbsolute(inside)))throw new Error('Input style tree is protected');
config.options.paths={...p,root,fonts:path.resolve(oldRoot,p.fonts??''),mbtiles:root,styles:path.join(output,'styles')};
config.options.minRendererPoolSizes=[0,0];config.options.maxRendererPoolSizes=[1,1];
for(const item of Object.values(config.data))if(item.mbtiles)item.mbtiles=path.resolve(oldRoot,p.mbtiles??'',item.mbtiles);
if(config.data.SEAICE||config.data.SEAICEEDGE)throw new Error('Sea-ice data binding already exists');config.data.SEAICE={mbtiles:family.archive};config.data.SEAICEEDGE={mbtiles:family.edgeArchive};
config.styles={};const pins={};
const month=opt('--month',null);
for(const [id,entry] of Object.entries(original.styles)){
 const from=path.resolve(stylesRoot,entry.style);if(!fs.existsSync(from))continue;
 const before=sha(from),style=JSON.parse(fs.readFileSync(from,'utf8'));
 if(!style.layers.some(l=>l['source-layer']==='ocean_polygon'))continue;
 const patched=addSeaIce(style,{month:month===null?null:Number(month),period:family.referencePeriod}),errors=validateStyleMin(patched);
 if(errors.length)throw new Error(JSON.stringify(errors));
 if(JSON.stringify(patched.layers.filter(l=>!l.id.startsWith('sea-ice--')))!==JSON.stringify(style.layers))throw new Error('Existing layers changed');
 const destination=path.join(output,'styles',id);fs.cpSync(path.dirname(from),destination,{recursive:true});fs.writeFileSync(path.join(destination,'style.json'),JSON.stringify(patched,null,2)+'\n');
 config.styles[id]={...entry,style:id+'/style.json'};if(sha(from)!==before)throw new Error('Input style drift');pins[from]=before;
}
if(Object.keys(config.styles).length!==5)throw new Error('All five RBT styles required');
fs.writeFileSync(path.join(output,'config.json'),JSON.stringify(config,null,2)+'\n');
const styleRecipe=path.join(root,'scripts/lib/sea-ice-style-v4.mjs');
const receipt={status:'prepared-validated-cartographic-sea-ice-deployment',displayVersion:6,styleRecipe,styleRecipeSha256:sha(styleRecipe),familyFile,familySha256:sha(familyFile),baseConfig:base,baseConfigSha256:baseHash,config:path.join(output,'config.json'),stylePins:pins,month,originalStylesUnchanged:true,baseArchivesCopied:false,baseArchivePayloadsModified:false,sourceAttribution:family.attribution};
fs.writeFileSync(path.join(output,'deployment.source.json'),JSON.stringify(receipt,null,2)+'\n');if(sha(base)!==baseHash)throw new Error('Original config changed');console.log(JSON.stringify(receipt));
