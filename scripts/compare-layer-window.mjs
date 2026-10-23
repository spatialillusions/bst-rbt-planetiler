import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {DatabaseSync} from 'node:sqlite';
import {decodeTile} from './lib/mvt.mjs';
import {compareGeometries} from './lib/geometry-comparison.mjs';
import {validateLayers} from './lib/contract-validation.mjs';
import {generatedPath} from './lib/output-path.mjs';

const args=process.argv.slice(2),opt=(key,fallback)=>{const i=args.indexOf(key);return i<0?fallback:args[i+1];};
const files={reference:opt('--reference','test-data/tileserver-gl/data/RBT.mbtiles'),baseline:opt('--baseline'),candidate:opt('--candidate')};
if(!files.baseline||!files.candidate)throw new Error('Provide --baseline FILE --candidate FILE');
const bounds=opt('--bounds','17.4,58.9,18.9,59.8').split(',').map(Number),minzoom=Number(opt('--minzoom',9)),maxzoom=Number(opt('--maxzoom',13));
if(bounds.length!==4||bounds.some(v=>!Number.isFinite(v))||bounds[0]<-180||bounds[2]>180||bounds[0]>=bounds[2]||bounds[1]<-85.051129||bounds[3]>85.051129||bounds[1]>=bounds[3]||!Number.isInteger(minzoom)||!Number.isInteger(maxzoom)||minzoom<0||maxzoom>13||minzoom>maxzoom)throw new Error('Invalid bounded comparison window');
const names=new Set(opt('--layers','cemetery_polygon').split(',')),contractBytes=fs.readFileSync('config/layer-contract.json'),contract=JSON.parse(contractBytes),hash=bytes=>createHash('sha256').update(bytes).digest('hex');
if(!names.size||[...names].some(id=>!contract.layers.some(l=>l.id===id)))throw new Error('Unknown comparison layer');
const output=generatedPath(opt('--output','test-output/comparisons/data/layer-window.json'));
if(fs.existsSync(output))throw new Error('Choose a fresh comparison report');
const tileX=(lon,z)=>Math.max(0,Math.min(2**z-1,Math.floor((lon+180)/360*2**z)));
const tileY=(lat,z)=>Math.max(0,Math.min(2**z-1,Math.floor((1-Math.asinh(Math.tan(lat*Math.PI/180))/Math.PI)/2*2**z)));
const windows=Array.from({length:maxzoom-minzoom+1},(_,i)=>{const z=minzoom+i;return {z,left:tileX(bounds[0],z),right:tileX(bounds[2],z),top:tileY(bounds[3],z),bottom:tileY(bounds[1],z)};});
if(windows.reduce((n,w)=>n+(w.right-w.left+1)*(w.bottom-w.top+1),0)>20000)throw new Error('Comparison window exceeds 20,000 coordinates');
const builds={};for(const side of ['baseline','candidate']){
 const bytes=fs.readFileSync(files[side]+'.build.json');builds[side]=JSON.parse(bytes);
 if(builds[side].status!=='partial-development'||builds[side].processingFailures!==0||builds[side].sdkGeometryFailureCount!==0)throw new Error(`${side} lacks a successful development build`);
}
for(const key of ['osmSourceSha256','profileArtifactSha256','tagCompatibility','nodeCoordinates'])if(!builds.baseline[key]||builds.baseline[key]!==builds.candidate[key])throw new Error(`Baseline/candidate ${key} differs; isolate input/artifact changes first`);
const report={formatVersion:1,status:'running',parityAccepted:false,bounds,layers:[...names],minzoom,maxzoom,
 selection:'Every XYZ tile intersecting the fixed geographic window, including reference-only and candidate-empty coordinates; no candidate-conditioned selection.',
 contractSha256:hash(contractBytes),sources:{},tools:{},levels:[],examples:[],limitations:[
  'Complete bounded-window diagnostic, not a whole-planet parity estimate. Boundary tiles include their complete tile/buffer contents.',
  'Reference source snapshot/global context can differ. Matching paths or nearby geometry do not prove source identity.',
  'Canonical path matching retains every vertex and ignores ring starts/direction/multipart order; proximity pairs are diagnostics only.',
  'Whole-archive validation and visual acceptance remain separate. Final-zoom byte comparison covers the declared window, with archive coverage counts reported separately.'
]};
for(const file of ['scripts/compare-layer-window.mjs','scripts/lib/mvt.mjs','scripts/lib/geometry-comparison.mjs','scripts/lib/contract-validation.mjs'])report.tools[file]=hash(fs.readFileSync(file));
const databases={};
function accumulate(summary,reference,candidate){
 const result=compareGeometries(reference,candidate,{exampleLimit:3});
 for(const key of ['paired','equivalentPaths','sameAttributes','equivalentPathsWithDifferentAttributes','unmatchedReference','unmatchedCandidate','skippedLargePairs'])summary[key]=(summary[key]??0)+result[key];
 summary.referenceFeatures+=(reference?.features.length??0);summary.candidateFeatures+=(candidate?.features.length??0);
 for(const [key,value] of Object.entries(result.equivalentPathAttributeDifferences))summary.attributeDifferences[key]=(summary.attributeDifferences[key]??0)+value;
 return result;
}
try{
 for(const [side,file] of Object.entries(files)){
  databases[side]=new DatabaseSync(file,{readOnly:true});databases[side].exec('PRAGMA query_only=ON; PRAGMA cache_size=-2048');
  const stat=fs.statSync(file);report.sources[side]={archive:path.resolve(file),bytes:stat.size,mtimeMs:stat.mtimeMs};
  if(builds[side])Object.assign(report.sources[side],{buildSha256:hash(fs.readFileSync(file+'.build.json')),sourceSha256:builds[side].osmSourceSha256,profileArtifactSha256:builds[side].profileArtifactSha256,tinyPolygonReduction:builds[side].tinyPolygonReduction});
 }
 const queries=Object.fromEntries(Object.entries(databases).map(([side,db])=>[side,db.prepare('SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?')]));
 for(const window of windows){
  const level={zoom:window.z,coordinates:0,occupiedCoordinates:0,referenceOnlyCoordinates:0,baselineOnlyCoordinates:0,candidateOnlyCoordinates:0,schemaErrors:{reference:0,baseline:0,candidate:0},archiveTiles:{},visitedArchiveTiles:{reference:0,baseline:0,candidate:0},finalZoomBytes:{common:0,identical:0,missingBaseline:0,missingCandidate:0},layers:{}};
  for(const [side,db] of Object.entries(databases))if(side!=='reference')level.archiveTiles[side]=db.prepare('SELECT count(*) n FROM tiles WHERE zoom_level=?').get(window.z).n;
  for(let x=window.left;x<=window.right;x++)for(let y=window.top;y<=window.bottom;y++){
   level.coordinates++;const decoded={},payloads={},present={};
   for(const side of Object.keys(files)){
    const data=queries[side].get(window.z,x,2**window.z-1-y)?.tile_data;payloads[side]=data;
    if(data)level.visitedArchiveTiles[side]++;
    decoded[side]=data?decodeTile(data,{geometry:true,layerNames:names}):[];present[side]=decoded[side].some(l=>l.features.length);
    level.schemaErrors[side]+=validateLayers(decoded[side],contract,window.z).length;
   }
   if(present.reference||present.baseline||present.candidate)level.occupiedCoordinates++;
   if(present.reference&&!present.baseline&&!present.candidate)level.referenceOnlyCoordinates++;
   if(present.baseline&&!present.reference)level.baselineOnlyCoordinates++;
   if(present.candidate&&!present.reference)level.candidateOnlyCoordinates++;
   if(window.z===maxzoom){
    const b=payloads.baseline,c=payloads.candidate;if(b&&c){level.finalZoomBytes.common++;if(Buffer.from(b).equals(Buffer.from(c)))level.finalZoomBytes.identical++;}
    else if(b)level.finalZoomBytes.missingCandidate++;else if(c)level.finalZoomBytes.missingBaseline++;
   }
   if(!present.reference&&!present.baseline&&!present.candidate)continue;
   for(const name of names){
    const reference=decoded.reference.find(l=>l.name===name),summary=level.layers[name]??={baseline:{referenceFeatures:0,candidateFeatures:0,attributeDifferences:{}},candidate:{referenceFeatures:0,candidateFeatures:0,attributeDifferences:{}}};
    for(const side of ['baseline','candidate']){
     const result=accumulate(summary[side],reference,decoded[side].find(l=>l.name===name));
     if(report.examples.length<30&&(result.unmatchedReference||result.unmatchedCandidate))report.examples.push({xyz:[window.z,x,y],layer:name,side,unmatchedReference:result.unmatchedReference,unmatchedCandidate:result.unmatchedCandidate,examples:result.examples});
    }
   }
  }
  report.levels.push(level);console.log(JSON.stringify({zoom:window.z,coordinates:level.coordinates,occupied:level.occupiedCoordinates,layers:level.layers}));
 }
 for(const [side,file] of Object.entries(files)){const stat=fs.statSync(file),initial=report.sources[side];if(stat.size!==initial.bytes||stat.mtimeMs!==initial.mtimeMs)throw new Error('Comparison archive changed during the scan');}
 report.finalZoomPreserved=report.levels.at(-1).finalZoomBytes;
 report.finalZoomPreserved.equivalent=report.finalZoomPreserved.common===report.finalZoomPreserved.identical&&!report.finalZoomPreserved.missingBaseline&&!report.finalZoomPreserved.missingCandidate;
 report.status='diagnostic-complete';fs.mkdirSync(path.dirname(output),{recursive:true});fs.writeFileSync(output,JSON.stringify(report,null,2)+'\n');
 if(report.levels.some(l=>Object.values(l.schemaErrors).some(n=>n)))process.exitCode=1;
 console.log(JSON.stringify({output,finalZoomPreserved:report.finalZoomPreserved}));
}finally{for(const database of Object.values(databases))database.close();}
