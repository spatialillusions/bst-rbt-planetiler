import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { generatedPath, repositoryRoot as root } from './lib/output-path.mjs';
import { addPeakDisplay } from './lib/terrain-overlay-style.mjs';

const args=process.argv.slice(2),opt=(name,fallback)=>{const i=args.indexOf(name);return i<0?fallback:args[i+1];};
const candidate=path.resolve(opt('--candidate')),assets=path.join(root,'test-data/tileserver-gl');
const reference=path.resolve(opt('--reference',path.join(assets,'data/RBT.mbtiles'))),suppliedReference=path.join(assets,'data/RBT.mbtiles');
const output=generatedPath(opt('--output','test-output/comparisons/terrain-overlay')),peaks=opt('--peaks','on');
if(!['on','off'].includes(peaks))throw new Error('Use --peaks on or off');
if(fs.existsSync(output))throw new Error('Comparison preparation requires a fresh directory');
const hash=file=>createHash('sha256').update(fs.readFileSync(file)).digest('hex');
function receipt(archive){
  const file=archive+'.overlay.json',r=JSON.parse(fs.readFileSync(file,'utf8'));
  if(r.status!=='development-window-validated' || r.outputBytes!==fs.statSync(archive).size || r.outputSha256!==hash(archive))throw new Error('Archive does not match its successful overlay receipt');
  return {file,sha256:hash(file),mode:r.mode,wholeSourceValidated:r.wholeSourceValidated,parityAccepted:false};
}
const candidateReceipt=receipt(candidate),referenceReceipt=fs.realpathSync(reference)===fs.realpathSync(suppliedReference)?null:receipt(reference);
const styles=JSON.parse(fs.readFileSync('config/comparison-cases.json','utf8')).styles;
const originalConfig=path.join(assets,'config/config.json');
const manifest={formatVersion:2,purpose:reference===candidate?'peak-display-isolation':'external-contour-comparison',
  excludedLayers:[],parityAccepted:false,peaks,referenceConfigSha256:hash(originalConfig),sides:[],
  note:'Original contour layers retained. LIGHT/BROWN/GRAY have no contour display in the supplied styles; peaks are an optional candidate addition.'};
for(const [side,archive,overlayReceipt] of [['reference',reference,referenceReceipt],['candidate',candidate,candidateReceipt]]){
  const target=path.join(output,side),styleConfigs={};fs.mkdirSync(target,{recursive:true});
  for(const id of styles){
    const sourceDir=path.join(assets,'styles',id),destination=path.join(target,'styles',id);fs.cpSync(sourceDir,destination,{recursive:true});
    let style=JSON.parse(fs.readFileSync(path.join(sourceDir,'style.json'),'utf8'));
    if(side==='candidate' && peaks==='on')style=addPeakDisplay(style);
    fs.writeFileSync(path.join(destination,'style.json'),JSON.stringify(style,null,2)+'\n');
    styleConfigs[id]={style:`${id}/style.json`,serve_data:true,serve_rendered:true};
  }
  const config={options:{paths:{root,fonts:path.join(assets,'fonts'),styles:path.join(target,'styles'),mbtiles:root},serveAllFonts:true,maxScaleFactor:2,
    minRendererPoolSizes:[0,0],maxRendererPoolSizes:[2,1]},data:{RBT:{mbtiles:archive},TERRAIN:{mbtiles:path.join(assets,'data/TERRAIN.mbtiles'),encoding:'mapbox',tileSize:256}},styles:styleConfigs};
  const configPath=path.join(target,'config.json');fs.writeFileSync(configPath,JSON.stringify(config,null,2)+'\n');
  const db=new DatabaseSync(archive,{readOnly:true});let meta;try{meta=Object.fromEntries(db.prepare('SELECT name,value FROM metadata').all().map(r=>[r.name,r.value]));}finally{db.close();}
  manifest.sides.push({side,config:configPath,archive,archiveBytes:fs.statSync(archive).size,bounds:meta.bounds.split(',').map(Number),minzoom:Number(meta.minzoom),maxzoom:Number(meta.maxzoom),overlayReceipt,
    originalStyleSha256:Object.fromEntries(styles.map(id=>[id,hash(path.join(assets,'styles',id,'style.json'))]))});
}
fs.writeFileSync(path.join(output,'manifest.json'),JSON.stringify(manifest,null,2)+'\n');console.log(JSON.stringify(manifest));
