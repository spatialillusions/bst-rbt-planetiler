import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {DatabaseSync} from 'node:sqlite';
import {decodeTile} from './lib/mvt.mjs';
import {attributeSignature, geometrySignature} from './lib/geometry-comparison.mjs';
import {generatedPath} from './lib/output-path.mjs';

// A generated-output regression control. IDs/order are reported separately from
// every retained coordinate/typed attribute: source worker arrival can change
// the internal compact component IDs across otherwise identical OSM builds.
const args=process.argv.slice(2),opt=name=>args[args.indexOf(name)+1];
if(!args.includes('--reference')||!args.includes('--candidate')||!args.includes('--output'))throw new Error('Provide --reference FILE --candidate FILE --output test-output/NEW.json');
const output=generatedPath(opt('--output'));
if(fs.existsSync(output)||!output.endsWith('.json'))throw new Error('Use a fresh JSON output');
const hash=bytes=>createHash('sha256').update(bytes).digest('hex');
const report={status:'running',parityAccepted:false,scope:'Complete water_polygon coordinate/typed-attribute multiset control. IDs and sequence are separate diagnostics; other layers, visual/RBT parity and release acceptance are outside scope.',sources:{},tools:{},visitedCoordinates:0,waterTiles:0,referenceFeatures:0,candidateFeatures:0,matchedFeatures:0,extraReference:0,extraCandidate:0,sequenceChangedTiles:0,matchedFeaturesWithDifferentIds:0,examples:[]};
for(const file of ['scripts/compare-water-threading.mjs','scripts/lib/mvt.mjs','scripts/lib/geometry-comparison.mjs'])report.tools[file]=hash(fs.readFileSync(file));
report.nodeVersion=process.version;
const databases={};
try {
 for(const side of ['reference','candidate']) {
  const file=path.resolve(opt('--'+side)),stat=fs.statSync(file),buildBytes=fs.readFileSync(file+'.build.json'),build=JSON.parse(buildBytes);
  if(build.processingFailures!==0||!build.enabledLayers.includes('water_polygon'))throw new Error('Expected terminal successful water output: '+side);
  report.sources[side]={path:file,bytes:stat.size,mtimeMs:stat.mtimeMs,buildSha256:hash(buildBytes),sourceSha256:build.osmSourceSha256,profileSha256:build.profileArtifactSha256,water:build.deferredGeometry.water};
  databases[side]=new DatabaseSync(file,{readOnly:true});databases[side].exec('PRAGMA query_only=ON; PRAGMA cache_size=-4096');
 }
 if(report.sources.reference.sourceSha256!==report.sources.candidate.sourceSha256)throw new Error('Hold the OSM snapshot fixed when comparing worker changes');
 const queries=Object.fromEntries(Object.entries(databases).map(([side,db])=>[side,db.prepare('SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?')]));
 const a=databases.reference.prepare('SELECT zoom_level z,tile_column x,tile_row t FROM tiles ORDER BY zoom_level,tile_column,tile_row').iterate();
 const b=databases.candidate.prepare('SELECT zoom_level z,tile_column x,tile_row t FROM tiles ORDER BY zoom_level,tile_column,tile_row').iterate();
 const compare=(a,b)=>a.z-b.z||a.x-b.x||a.t-b.t;
 let left=a.next(),right=b.next();
 try {
  while(!left.done||!right.done) {
   const coordinate=left.done?right.value:right.done?left.value:compare(left.value,right.value)<=0?left.value:right.value;
   if(!left.done&&compare(left.value,coordinate)===0)left=a.next();
   if(!right.done&&compare(right.value,coordinate)===0)right=b.next();
   const {z,x,t}=coordinate,selected={};report.visitedCoordinates++;
   for(const side of ['reference','candidate']) {
    const data=queries[side].get(z,x,t)?.tile_data;
    selected[side]=data?decodeTile(data,{geometry:true,layerNames:new Set(['water_polygon'])}).find(layer=>layer.name==='water_polygon'):undefined;
   }
   if(!selected.reference?.features.length&&!selected.candidate?.features.length)continue;
   report.waterTiles++;
   const groups={},sequences={};
   for(const side of ['reference','candidate']) {
    const layer=selected[side],group=new Map(),sequence=[];
    for(const feature of layer?.features??[]) {
     const carrierTypes=JSON.stringify(Object.entries(feature.propertyTypes).sort(([a],[b])=>a.localeCompare(b)));
     const key=hash(layer.extent+'\n'+attributeSignature(feature.properties,feature.propertyTypes)+'\n'+carrierTypes+'\n'+geometrySignature(feature,layer.extent));
     const ids=group.get(key)??[];ids.push(String(feature.id));group.set(key,ids);sequence.push(key);
    }
    report[side+'Features']+=layer?.features.length??0;groups[side]=group;sequences[side]=sequence;
   }
   if(sequences.reference.length!==sequences.candidate.length||sequences.reference.some((value,i)=>value!==sequences.candidate[i]))report.sequenceChangedTiles++;
   let unmatchedReference=0,unmatchedCandidate=0;
   for(const key of new Set([...groups.reference.keys(),...groups.candidate.keys()])) {
    const r=groups.reference.get(key)??[],c=groups.candidate.get(key)??[],matched=Math.min(r.length,c.length);
    report.matchedFeatures+=matched;unmatchedReference+=r.length-matched;unmatchedCandidate+=c.length-matched;
    r.sort();c.sort();for(let i=0;i<matched;i++)if(r[i]!==c[i])report.matchedFeaturesWithDifferentIds++;
   }
   report.extraReference+=unmatchedReference;report.extraCandidate+=unmatchedCandidate;
   if((unmatchedReference||unmatchedCandidate)&&report.examples.length<30)report.examples.push({xyz:[z,x,2**z-t-1],unmatchedReference,unmatchedCandidate});
   if(report.visitedCoordinates%10000===0)console.log(JSON.stringify({coordinates:report.visitedCoordinates,waterTiles:report.waterTiles,extraReference:report.extraReference,extraCandidate:report.extraCandidate}));
  }
 } finally {a.return?.();b.return?.();}
 for(const source of Object.values(report.sources)) {
  const current=fs.statSync(source.path);
  if(current.size!==source.bytes||current.mtimeMs!==source.mtimeMs||hash(fs.readFileSync(source.path+'.build.json'))!==source.buildSha256)throw new Error('Compared output changed during scan');
 }
 report.status=report.extraReference===0&&report.extraCandidate===0?'exact-water-content-match':'water-content-differences';
 fs.mkdirSync(path.dirname(output),{recursive:true});fs.writeFileSync(output,JSON.stringify(report,null,2)+'\n');
 console.log(JSON.stringify({status:report.status,waterTiles:report.waterTiles,features:report.matchedFeatures,extraReference:report.extraReference,extraCandidate:report.extraCandidate,sequenceChangedTiles:report.sequenceChangedTiles}));
 if(report.status!=='exact-water-content-match')process.exitCode=1;
} finally {for(const db of Object.values(databases))db.close();}
