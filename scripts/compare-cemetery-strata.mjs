import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { decodeTile } from './lib/mvt.mjs';
import { attributeSignature, compareGeometries } from './lib/geometry-comparison.mjs';
import { validateLayers } from './lib/contract-validation.mjs';
import { generatedPath } from './lib/output-path.mjs';

const args=process.argv.slice(2),opt=(name,fallback)=>{const i=args.indexOf(name);return i<0?fallback:args[i+1];};
const reference=opt('--reference','test-data/tileserver-gl/data/RBT.mbtiles'),candidate=opt('--candidate');
if(!candidate)throw new Error('Usage: node scripts/compare-cemetery-strata.mjs --candidate FILE [--reference FILE] [--output FILE]');
const output=generatedPath(opt('--output','test-output/comparisons/data/global-cemetery-strata.json'));
const digest=bytes=>createHash('sha256').update(bytes).digest('hex'),contractBytes=fs.readFileSync('config/layer-contract.json'),contract=JSON.parse(contractBytes);
const layers=new Set(['cemetery_polygon','cemetery_label']),dbs={};
const report={parityAccepted:false,selection:'One candidate z13 tile per occupied 12x6 Web Mercator grid cell, chosen by minimum SHA-256(seed+coordinate); plus existing configured regional centres. Each location is compared at z9-13.',seed:'rbt-cemetery-strata-v1',sources:{},tools:{},cases:[],summary:{},limitations:[
  'Candidate-conditioned deterministic geographic sample; not a statistical estimate of whole-world parity. Missing candidate-only coverage elsewhere requires a reference-conditioned sample too.',
  'Only the two cemetery layers are decoded. Whole-archive schema/geometry QA is a separate required gate.',
  'Geometry matching ignores source identity, ring starts/direction and multipart order; nearby geometry is diagnostic only. See each geometry metric.',
  'Source dates differ. Attribute/rank, geometry and missing-feature differences require diagnosis; structural validity and filtered-input equality are not reference acceptance.'
]};
for(const file of ['scripts/compare-cemetery-strata.mjs','scripts/lib/mvt.mjs','scripts/lib/geometry-comparison.mjs','scripts/lib/contract-validation.mjs'])report.tools[file]=digest(fs.readFileSync(file));
report.contractSha256=digest(contractBytes);
try {
  for(const [side,file] of Object.entries({reference,candidate})) {
    dbs[side]=new DatabaseSync(file,{readOnly:true});dbs[side].exec('PRAGMA query_only=ON; PRAGMA cache_size=-2048');
    const stat=fs.statSync(file);report.sources[side]={archive:path.resolve(file),bytes:stat.size,mtimeMs:stat.mtimeMs};
  }
  const cells=new Map();let scanned=0,cases;
  const selectionFile=opt('--selection-from');
  if(selectionFile) {
    const bytes=fs.readFileSync(selectionFile),previous=JSON.parse(bytes);
    cases=previous.cases.filter(c=>c.xyz[0]===13).map(c=>({id:c.id,x:c.xyz[1],y:c.xyz[2]}));
    if(previous.seed!==report.seed || previous.status!=='diagnostic-complete' || !cases.length || cases.length>4096 || new Set(cases.map(c=>c.id)).size!==cases.length || cases.some(c=>!Number.isInteger(c.x)||!Number.isInteger(c.y)||c.x<0||c.x>=8192||c.y<0||c.y>=8192))throw new Error('Invalid frozen comparison selection');
    report.selectionSource={path:path.resolve(selectionFile),sha256:digest(bytes)};report.occupiedGridCells=previous.occupiedGridCells;
  } else {
  for(const row of dbs.candidate.prepare('SELECT tile_column x,tile_row t FROM tiles WHERE zoom_level=13 ORDER BY tile_column,tile_row').iterate()) {
    const y=8191-row.t,cell=Math.floor(row.x*12/8192)+','+Math.floor(y*6/8192),score=digest(report.seed+':13/'+row.x+'/'+y),previous=cells.get(cell);scanned++;
    if(!previous || score<previous.score)cells.set(cell,{id:'grid-'+cell,score,x:row.x,y});
  }
  cases=[...cells.values()].sort((a,b)=>a.id.localeCompare(b.id));
  for(const value of JSON.parse(fs.readFileSync('config/comparison-cases.json','utf8')).cases.filter(c=>c.center)) {
    const [lon,lat]=value.center,x=Math.floor((lon+180)/360*8192),y=Math.floor((1-Math.asinh(Math.tan(lat*Math.PI/180))/Math.PI)/2*8192);
    cases.push({id:value.id,x,y});
  }
  report.candidateZ13TilesScanned=scanned;report.occupiedGridCells=cells.size;
  }
  const queries=Object.fromEntries(Object.entries(dbs).map(([side,db])=>[side,db.prepare('SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?')]));
  for(const sample of cases)for(let z=9;z<=13;z++) {
    const x=Math.floor(sample.x/2**(13-z)),y=Math.floor(sample.y/2**(13-z)),testCase={id:sample.id,xyz:[z,x,y],sides:{},layers:[]},decoded={};
    for(const side of ['reference','candidate']) {
      const row=queries[side].get(z,x,2**z-1-y);decoded[side]=row?decodeTile(row.tile_data,{geometry:true,layerNames:layers}):[];
      testCase.sides[side]={tilePresent:!!row,schemaErrors:validateLayers(decoded[side],contract,z)};
    }
    for(const name of layers) {
      const a=decoded.reference.find(l=>l.name===name),b=decoded.candidate.find(l=>l.name===name),attributes=new Map();
      for(const [index,layer] of [a,b].entries())for(const feature of layer?.features??[]) {
        const key=attributeSignature(feature.properties,feature.propertyTypes),count=attributes.get(key)??[0,0];count[index]++;attributes.set(key,count);
      }
      const geometry=compareGeometries(a,b,{exampleLimit:4}),difference=[...attributes].filter(([,counts])=>counts[0]!==counts[1]);
      testCase.layers.push({name,reference:a?.features.length??0,candidate:b?.features.length??0,geometry,attributeSetDifferences:difference.length,attributeDifferenceExamples:difference.slice(0,4).map(([attrs,counts])=>({attributes:JSON.parse(attrs),reference:counts[0],candidate:counts[1]}))});
      const totals=report.summary[name]??={reference:0,candidate:0,equivalentPaths:0,equivalentPathsWithDifferentAttributes:0,unmatchedReference:0,unmatchedCandidate:0,tilesWithAttributeDifferences:0,equivalentPathAttributeDifferences:{},rankDifferences:{named:0,unnamed:0}};
      totals.reference+=a?.features.length??0;totals.candidate+=b?.features.length??0;
      for(const field of ['equivalentPaths','equivalentPathsWithDifferentAttributes','unmatchedReference','unmatchedCandidate'])totals[field]+=geometry[field];
      for(const [field,count] of Object.entries(geometry.equivalentPathAttributeDifferences))totals.equivalentPathAttributeDifferences[field]=(totals.equivalentPathAttributeDifferences[field]??0)+count;
      for(const field of ['named','unnamed'])totals.rankDifferences[field]+=geometry.rankDifferences[field];
      if(difference.length)totals.tilesWithAttributeDifferences++;
    }
    report.cases.push(testCase);
  }
  report.status=report.cases.some(c=>c.sides.candidate.schemaErrors.length)?'candidate-schema-fail':'diagnostic-complete';
  fs.mkdirSync(path.dirname(output),{recursive:true});fs.writeFileSync(output,JSON.stringify(report,null,2)+'\n');
  console.log(JSON.stringify({output,status:report.status,gridCells:report.occupiedGridCells,comparisons:report.cases.length,summary:report.summary}));
  if(report.status!=='diagnostic-complete')process.exitCode=1;
} finally {for(const db of Object.values(dbs))db.close();}
