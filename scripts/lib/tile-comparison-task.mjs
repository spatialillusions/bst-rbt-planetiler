import { createHash } from 'node:crypto';
import fs from 'node:fs';
import { gunzipSync } from 'node:zlib';
import { decodeTile } from './mvt.mjs';
import { validateLayers } from './contract-validation.mjs';
import { attributeSignature, geometrySignature } from './geometry-comparison.mjs';

const contract=JSON.parse(fs.readFileSync(new URL('../../config/layer-contract.json',import.meta.url),'utf8'));
const hash=bytes=>createHash('sha256').update(bytes).digest('hex');
function decode(data,maximumBytes) {
  if(!data)return [];
  data=Buffer.from(data);if(data.length>maximumBytes)throw new Error('Compressed comparison tile exceeds byte budget');
  const raw=data[0]===31&&data[1]===139?gunzipSync(data,{maxOutputLength:maximumBytes}):data;
  return decodeTile(raw,{geometry:true}).filter(layer=>!contract.excludedLayers.includes(layer.name));
}
export function run({z,x,t,reference,candidate,maximumTileBytes=128*1024*1024}) {
  const report={tiles:1,byteIdenticalTiles:0,missingTiles:{reference:reference?0:1,candidate:candidate?0:1},schemaErrors:{reference:0,candidate:0},layers:{},examples:[]};
  const xyz=[z,x,2**z-t-1],identical=reference&&candidate&&Buffer.from(reference).equals(Buffer.from(candidate));
  const decoded={reference:decode(reference,maximumTileBytes)};decoded.candidate=identical?decoded.reference:decode(candidate,maximumTileBytes);
  for(const side of ['reference','candidate']) {
    const errors=validateLayers(decoded[side],contract,z);report.schemaErrors[side]=errors.length;
    if(errors.length&&report.examples.length<30)report.examples.push({xyz,side,schemaErrors:errors.slice(0,3)});
  }
  if(identical){
    report.byteIdenticalTiles=1;
    for(const layer of decoded.reference)report.layers[layer.name]={reference:layer.features.length,candidate:layer.features.length,equivalentFeatures:layer.features.length,extraReference:0,extraCandidate:0,tilesWithSequenceChanges:0};
  }else for(const name of [...new Set(Object.values(decoded).flat().map(layer=>layer.name))].sort()) {
    const difference=new Map(),sequences={},summary={reference:0,candidate:0,equivalentFeatures:0,extraReference:0,extraCandidate:0,tilesWithSequenceChanges:0};
    for(const side of ['reference','candidate']){
      const layer=decoded[side].find(layer=>layer.name===name),signatures=[];
      for(const feature of layer?.features??[]){
        // Numeric values alone are insufficient: preserve int/uint/sint/float/double carriers.
        const carriers=JSON.stringify(Object.entries(feature.propertyTypes).sort(([a],[b])=>a.localeCompare(b)));
        const key=hash(String(feature.id)+'\n'+attributeSignature(feature.properties,feature.propertyTypes)+'\n'+carriers+'\n'+geometrySignature(feature,layer.extent));
        signatures.push(key);const counts=difference.get(key)??[0,0];counts[side==='reference'?0:1]++;difference.set(key,counts);
      }
      summary[side]=signatures.length;sequences[side]=hash(signatures.join(''));
    }
    summary.tilesWithSequenceChanges=sequences.reference===sequences.candidate?0:1;
    for(const [left,right] of difference.values()){summary.equivalentFeatures+=Math.min(left,right);summary.extraReference+=Math.max(0,left-right);summary.extraCandidate+=Math.max(0,right-left);}
    report.layers[name]=summary;
    if((summary.extraReference||summary.extraCandidate)&&report.examples.length<30)report.examples.push({xyz,layer:name,extraReference:summary.extraReference,extraCandidate:summary.extraCandidate,referenceTileSha256:reference?hash(reference):null,candidateTileSha256:candidate?hash(candidate):null});
  }
  return {value:report,outputBytes:Buffer.byteLength(JSON.stringify(report))};
}
