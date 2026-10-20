import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { decodeTile } from './lib/mvt.mjs';
import { generatedPath } from './lib/output-path.mjs';
import { validateLayers } from './lib/contract-validation.mjs';
import { attributeSignature, compareGeometries } from './lib/geometry-comparison.mjs';

const args=process.argv.slice(2);
const opt=(name,fallback)=>{const i=args.indexOf(name);return i<0?fallback:args[i+1];};
const candidate=opt('--candidate');
if(!candidate)throw new Error('Provide --candidate FILE');
const maxzoom=Number(opt('--maxzoom',3));
if(!Number.isInteger(maxzoom)||maxzoom<0||maxzoom>5)throw new Error('Low-zoom comparison supports maxzoom 0 through 5');
const output=generatedPath(opt('--output','test-output/comparisons/data/global-low-zooms.json'));
if(!output.endsWith('.json'))throw new Error('Comparison output must be a JSON report');
const hash=bytes=>createHash('sha256').update(bytes).digest('hex');
const contractBytes=fs.readFileSync('config/layer-contract.json'),contract=JSON.parse(contractBytes);
const report={formatVersion:1,parityAccepted:false,maxzoom,nodeVersion:process.version,contractSha256:hash(contractBytes),tools:{},sources:{},tiles:[],layers:{},missingTiles:{reference:0,candidate:0},schemaErrors:{reference:0,candidate:0},limitations:[
  'Every world XYZ tile from z0 to maxzoom is read; counts include features repeated in adjacent tiles.',
  'Geometry diagnostics are canonical paths and bounded nearest-neighbour associations, not source identity, topology or acceptance.',
  'Input archive size/mtime plus each inspected compressed tile SHA identify inspected bytes; the complete reference archive is not rehashed.'
]};
for(const file of ['scripts/compare-low-zooms.mjs','scripts/lib/mvt.mjs','scripts/lib/geometry-comparison.mjs','scripts/lib/contract-validation.mjs'])report.tools[file]=hash(fs.readFileSync(file));
const databases={};
try {
  for(const [side,file] of [['reference',opt('--reference','test-data/tileserver-gl/data/RBT.mbtiles')],['candidate',candidate]]) {
    const stat=fs.statSync(file);
    report.sources[side]={archive:path.resolve(file),bytes:stat.size,mtimeMs:stat.mtimeMs};
    databases[side]=new DatabaseSync(file,{readOnly:true});
  }
  const queries=Object.fromEntries(Object.entries(databases).map(([side,db])=>[side,db.prepare('SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?')]));
  for(let z=0;z<=maxzoom;z++)for(let x=0;x<2**z;x++)for(let y=0;y<2**z;y++) {
    const tile={xyz:[z,x,y],sides:{},layers:[]},decoded={};
    for(const side of ['reference','candidate']) {
      const bytes=queries[side].get(z,x,2**z-y-1)?.tile_data;
      if(!bytes)report.missingTiles[side]++;
      decoded[side]=bytes?decodeTile(bytes,{geometry:true}).filter(l=>!contract.excludedLayers.includes(l.name)):[];
      const errors=validateLayers(decoded[side],contract,z);
      report.schemaErrors[side]+=errors.length;
      tile.sides[side]={present:!!bytes,bytes:bytes?.length??0,sha256:bytes?hash(bytes):null,schemaErrors:errors};
    }
    for(const id of [...new Set(Object.values(decoded).flat().map(l=>l.name))].sort()) {
      const layers=Object.fromEntries(['reference','candidate'].map(side=>[side,decoded[side].find(l=>l.name===id)]));
      const difference=new Map(),result={id};
      for(const side of ['reference','candidate']) {
        result[side]=layers[side]?.features.length??0;
        for(const f of layers[side]?.features??[]) {
          const signature=attributeSignature(f.properties,f.propertyTypes);
          difference.set(signature,(difference.get(signature)??0)+(side==='reference'?1:-1));
        }
      }
      const changed=[...difference].filter(([,count])=>count!==0);
      result.attributeMultisetDifferences=changed.length;
      result.attributeExamples=changed.slice(0,5).map(([key,count])=>({attributes:JSON.parse(key),referenceMinusCandidate:count}));
      result.geometry=compareGeometries(layers.reference,layers.candidate,{exampleLimit:3});
      const summary=report.layers[id]??={reference:0,candidate:0,tileAttributeDifferences:0,equivalentPaths:0,sameAttributes:0,unmatchedReference:0,unmatchedCandidate:0};
      for(const key of ['reference','candidate'])summary[key]+=result[key];
      summary.tileAttributeDifferences+=changed.length;
      for(const key of ['equivalentPaths','sameAttributes','unmatchedReference','unmatchedCandidate'])summary[key]+=result.geometry[key];
      tile.layers.push(result);
    }
    report.tiles.push(tile);
  }
  // Reject evidence if an archive changed while its tiles were being inspected.
  for(const source of Object.values(report.sources)) {
    const stat=fs.statSync(source.archive);
    if(stat.size!==source.bytes||stat.mtimeMs!==source.mtimeMs)throw new Error('Archive changed during comparison: '+source.archive);
  }
} finally { for(const db of Object.values(databases))db.close(); }
report.completedUtc=new Date().toISOString();
fs.mkdirSync(path.dirname(output),{recursive:true});fs.writeFileSync(output,JSON.stringify(report,null,2)+'\n');
console.log(JSON.stringify({output,tiles:report.tiles.length,missingTiles:report.missingTiles,schemaErrors:report.schemaErrors,layers:report.layers}));
if(report.schemaErrors.candidate||report.missingTiles.candidate)process.exitCode=1;
