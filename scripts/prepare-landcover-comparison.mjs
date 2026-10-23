// Prepare a same-source selected-landcover original/candidate visual control.
import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {execFileSync} from 'node:child_process';
import {DatabaseSync} from 'node:sqlite';
import {generatedPath} from './lib/output-path.mjs';
import {assertCandidateStatus} from './lib/candidate-status.mjs';

const args=process.argv.slice(2),option=name=>{const index=args.indexOf(name);return index<0?undefined:args[index+1];};
const native=option('--native'),candidate=option('--candidate'),execution=option('--native-execution'),destination=option('--output');
if(!native||!candidate||!execution||!destination)throw new Error('Provide --native ARCHIVE --native-execution RECEIPT --candidate ARCHIVE --output FRESH_DIRECTORY');
const output=generatedPath(destination),repeat=args.includes('--native-repeat');
if(fs.existsSync(output))throw new Error('Retain existing comparison evidence; select a fresh output directory');
const hash=file=>createHash('sha256').update(fs.readFileSync(file)).digest('hex');
const read=file=>JSON.parse(fs.readFileSync(file,'utf8').replace(/^\uFEFF/,''));
if(fs.statSync(execution).size>8*1024*1024)throw new Error('Native receipt exceeds its bounded selected-case size');
const receipt=read(execution),build=read(candidate+'.build.json');
const candidateStatus=assertCandidateStatus(build);
if(!receipt.executionPerformed||!receipt.bundleExecuted||!receipt.privateDatabaseStopped||!receipt.tileExport?.bundleExecuted||
   receipt.status!=='upstream-selected-layer-bundle-executed'||receipt.scope!=='original-abt-selected-landcover-import-sql-export-and-bundle')
  throw new Error('Require a successful original selected-layer import/SQL/export/bundle receipt with private database cleanup');
if(fs.statSync(build.input).size>16*1024*1024||hash(build.input)!==receipt.inputSha256)
  throw new Error('Native and candidate inputs differ or exceed the bounded selected-case limit');
if([native,candidate].some(file=>fs.statSync(file).size>512*1024*1024))throw new Error('Selected-case archive exceeds 512 MiB');
if(hash(native)!==receipt.tileExport.bundle.sha256)throw new Error('Native archive differs from its actual execution receipt');
const identities=Object.fromEntries([native,candidate,execution,build.input,candidate+'.build.json'].map(file=>[path.resolve(file),hash(file)]));
// Reuse the normal preview preparation, including successful candidate-status checks.
execFileSync(process.execPath,['scripts/prepare-comparison.mjs','--candidate',candidate,'--output',destination],{stdio:'pipe'});
const manifestPath=path.join(output,'manifest.json'),manifest=read(manifestPath);
const keep=new Set(['landcover_polygon','landcover_label']);
const scope={formatVersion:1,purpose:repeat?'two-server-native-repeat-control':'same-source-original-versus-converter-landcover',
  sourceLayers:[...keep],sourceSha256:receipt.inputSha256,nativeExecution:path.resolve(execution),identities,
  helperSha256:hash('scripts/prepare-landcover-comparison.mjs'),styles:[],parityAccepted:false,
  limitations:['Selected land-cover fixture only; full basemap/context and visual tolerance acceptance remain open.','Retained style expressions are unchanged; only other vector source layers are filtered.']};
for(const side of manifest.sides) {
  const config=read(side.config);
  if(side.side==='reference'||repeat) {
    config.data.RBT.mbtiles=path.resolve(native);side.archive=path.resolve(native);side.archiveBytes=fs.statSync(native).size;side.buildManifest=null;
    delete side.candidateStatus;
    side.originalExecution=path.resolve(execution);
    const db=new DatabaseSync(native,{readOnly:true});
    try {
      if(db.prepare('PRAGMA quick_check').get().quick_check!=='ok')throw new Error('Native archive failed SQLite integrity check');
      const metadata=Object.fromEntries(db.prepare('SELECT name,value FROM metadata').all().map(row=>[row.name,row.value]));
      side.bounds=metadata.bounds.split(',').map(Number);side.minzoom=Number(metadata.minzoom);side.maxzoom=Number(metadata.maxzoom);
      if(side.bounds.length!==4||!side.bounds.every(Number.isFinite)||!Number.isInteger(side.minzoom)||!Number.isInteger(side.maxzoom)||side.minzoom<0||side.maxzoom>13)
        throw new Error('Native metadata has unsupported bounds/zoom');
    } finally {db.close();}
  } else side.candidateStatus=candidateStatus;
  side.archiveSha256=identities[path.resolve(side.archive)];
  fs.writeFileSync(side.config,JSON.stringify(config,null,2)+'\n');
  for(const id of Object.keys(config.styles)) {
    const original=path.join('test-data/tileserver-gl/styles',id,'style.json'),target=path.join(output,side.side,'styles',id,'style.json');
    const style=read(original),removed=style.layers.filter(layer=>layer['source-layer']&&!keep.has(layer['source-layer'])).map(layer=>layer.id);
    style.layers=style.layers.filter(layer=>!layer['source-layer']||keep.has(layer['source-layer']));
    fs.writeFileSync(target,JSON.stringify(style,null,2)+'\n');
    scope.styles.push({side:side.side,id,originalSha256:hash(original),derivedSha256:hash(target),retainedLayers:style.layers.map(layer=>layer.id),removedLayers:removed});
  }
}
for(const [file,digest] of Object.entries(identities))if(hash(file)!==digest)throw new Error('Comparison input changed during preparation: '+file);
fs.writeFileSync(manifestPath,JSON.stringify(manifest,null,2)+'\n');
fs.writeFileSync(path.join(output,'source-scope.json'),JSON.stringify(scope,null,2)+'\n');
console.log(JSON.stringify({output,sourceSha256:receipt.inputSha256,nativeRepeat:repeat,styles:scope.styles.length/2,parityAccepted:false}));
