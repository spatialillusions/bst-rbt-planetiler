import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { decodeTile } from './lib/mvt.mjs';
import { generatedPath } from './lib/output-path.mjs';
import { validateLayers } from './lib/contract-validation.mjs';
import { attributeSignature, geometrySignature } from './lib/geometry-comparison.mjs';

const args=process.argv.slice(2),opt=(name,fallback)=>{const i=args.indexOf(name);return i<0?fallback:args[i+1];};
const names={reference:opt('--reference'),candidate:opt('--candidate')};
if(!names.reference||!names.candidate)throw new Error('Provide --reference FILE --candidate FILE');
const output=generatedPath(opt('--output','test-output/comparisons/data/generated-archive-control.json'));
if(!output.endsWith('.json'))throw new Error('Control report must be JSON');
const hash=data=>createHash('sha256').update(data).digest('hex');
const bytes=fs.readFileSync('config/layer-contract.json'),contract=JSON.parse(bytes);
const report={formatVersion:1,parityAccepted:false,canonicalEquivalent:false,contractSha256:hash(bytes),nodeVersion:process.version,sources:{},tools:{},tiles:0,byteIdenticalTiles:0,missingTiles:{reference:0,candidate:0},schemaErrors:{reference:0,candidate:0},layers:{},examples:[],limitations:[
  'Control for generated archives: compares every present tile, feature ID, exact numeric attributes and canonical geometry, retaining every vertex.',
  'Canonical geometry ignores line direction, polygon ring start and multipart order; it does not union, simplify or reconcile split/merged features.',
  'Feature sequence changes are counted separately because rendering collisions can depend on ordering. Archive metadata/compression equality is not required.',
  'A passing control establishes equality to the selected archive under these rules, not equivalence to RBT or release acceptance.'
]};
const databases={};
function* presentCoordinates() {
  const a=databases.reference.prepare('SELECT zoom_level z,tile_column x,tile_row t FROM tiles ORDER BY zoom_level,tile_column,tile_row').iterate();
  const b=databases.candidate.prepare('SELECT zoom_level z,tile_column x,tile_row t FROM tiles ORDER BY zoom_level,tile_column,tile_row').iterate();
  const compare=(a,b)=>a.z-b.z||a.x-b.x||a.t-b.t;
  let left=a.next(),right=b.next();
  try {
    while(!left.done||!right.done) {
      if(left.done){yield right.value;right=b.next();}
      else if(right.done){yield left.value;left=a.next();}
      else {
        const order=compare(left.value,right.value);yield order<=0?left.value:right.value;
        if(order<=0)left=a.next();if(order>=0)right=b.next();
      }
    }
  } finally {a.return?.();b.return?.();}
}
for(const file of ['scripts/compare-generated-archives.mjs','scripts/lib/mvt.mjs','scripts/lib/geometry-comparison.mjs','scripts/lib/contract-validation.mjs'])report.tools[file]=hash(fs.readFileSync(file));
try {
  for(const [side,name] of Object.entries(names)) {
    const stat=fs.statSync(name);report.sources[side]={archive:path.resolve(name),bytes:stat.size,mtimeMs:stat.mtimeMs};
    databases[side]=new DatabaseSync(name,{readOnly:true});
  }
  const queries=Object.fromEntries(Object.entries(databases).map(([side,db])=>[side,db.prepare('SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?')]));
  for(const {z,x,t} of presentCoordinates()) {
    report.tiles++;const decoded={},tileBytes={},xyz=[z,x,2**z-t-1];
    for(const side of ['reference','candidate'])tileBytes[side]=queries[side].get(z,x,t)?.tile_data;
    const identical=tileBytes.reference&&tileBytes.candidate&&Buffer.from(tileBytes.reference).equals(Buffer.from(tileBytes.candidate));
    let referenceErrors;
    for(const side of ['reference','candidate']) {
      const data=tileBytes[side];
      if(!data)report.missingTiles[side]++;
      decoded[side]=identical&&side==='candidate'?decoded.reference:data?decodeTile(data,{geometry:true}).filter(l=>!contract.excludedLayers.includes(l.name)):[];
      const errors=identical&&side==='candidate'?referenceErrors:validateLayers(decoded[side],contract,z);report.schemaErrors[side]+=errors.length;
      if(side==='reference')referenceErrors=errors;
      if(errors.length && report.examples.length<30)report.examples.push({xyz,side,schemaErrors:errors.slice(0,3)});
    }
    if(identical) {
      report.byteIdenticalTiles++;
      // Schema still runs above, even for identical corrupt tiles. Byte identity
      // itself proves every path/attribute/order; avoid hashing millions of
      // redundant canonical vertices in same-input controls.
      for(const layer of decoded.reference) {
        const summary=report.layers[layer.name]??={reference:0,candidate:0,equivalentFeatures:0,extraReference:0,extraCandidate:0,tilesWithSequenceChanges:0};
        summary.reference+=layer.features.length;summary.candidate+=layer.features.length;summary.equivalentFeatures+=layer.features.length;
      }
      if(report.tiles%1000===0)console.log(JSON.stringify({progress:{tiles:report.tiles}}));
      continue;
    }
    for(const id of [...new Set(Object.values(decoded).flat().map(l=>l.name))].sort()) {
      const difference=new Map(),sequences={},summary=report.layers[id]??={reference:0,candidate:0,equivalentFeatures:0,extraReference:0,extraCandidate:0,tilesWithSequenceChanges:0};
      for(const side of ['reference','candidate']) {
        const layer=decoded[side].find(l=>l.name===id),signatures=[];
        for(const feature of layer?.features??[]) {
          const key=hash(String(feature.id)+'\n'+attributeSignature(feature.properties,feature.propertyTypes)+'\n'+geometrySignature(feature,layer.extent));
          signatures.push(key);const counts=difference.get(key)??[0,0];counts[side==='reference'?0:1]++;difference.set(key,counts);
        }
        summary[side]+=signatures.length;sequences[side]=hash(signatures.join(''));
      }
      if(sequences.reference!==sequences.candidate)summary.tilesWithSequenceChanges++;
      let left=0,right=0;
      for(const [a,b] of difference.values()){summary.equivalentFeatures+=Math.min(a,b);left+=Math.max(0,a-b);right+=Math.max(0,b-a);}
      summary.extraReference+=left;summary.extraCandidate+=right;
      if((left||right) && report.examples.length<30)report.examples.push({xyz,layer:id,extraReference:left,extraCandidate:right,referenceTileSha256:tileBytes.reference?hash(tileBytes.reference):null,candidateTileSha256:tileBytes.candidate?hash(tileBytes.candidate):null});
    }
    if(report.tiles%1000===0)console.log(JSON.stringify({progress:{tiles:report.tiles}}));
  }
  for(const source of Object.values(report.sources)) {
    const stat=fs.statSync(source.archive);if(stat.size!==source.bytes||stat.mtimeMs!==source.mtimeMs)throw new Error('Archive changed during control: '+source.archive);
  }
} finally { for(const db of Object.values(databases))db.close(); }
report.canonicalEquivalent=report.tiles>0&&!Object.values(report.missingTiles).some(Boolean)&&!Object.values(report.schemaErrors).some(Boolean)&&!Object.values(report.layers).some(l=>l.extraReference||l.extraCandidate);
report.featureSequenceEquivalent=report.canonicalEquivalent&&!Object.values(report.layers).some(l=>l.tilesWithSequenceChanges);
report.completedUtc=new Date().toISOString();fs.mkdirSync(path.dirname(output),{recursive:true});fs.writeFileSync(output,JSON.stringify(report,null,2)+'\n');
console.log(JSON.stringify({output,tiles:report.tiles,canonicalEquivalent:report.canonicalEquivalent,featureSequenceEquivalent:report.featureSequenceEquivalent,byteIdenticalTiles:report.byteIdenticalTiles}));
if(!report.canonicalEquivalent||args.includes('--require-sequence')&&!report.featureSequenceEquivalent)process.exitCode=1;
