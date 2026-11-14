import fs from 'node:fs';
import {gunzipSync} from 'node:zlib';
import test from 'node:test';
import assert from 'node:assert/strict';
import { gzipSync } from 'node:zlib';
import { decodeTile } from '../../scripts/lib/mvt.mjs';
import { extractLayerPayloads, mergeDisjointTiles, selectTileLayers } from '../../scripts/lib/mvt-layer-merge-v2.mjs';

const v=value=>{let n=BigInt(value),a=[];do{const b=Number(n&127n);n>>=7n;a.push(b|(n?128:0));}while(n);return Buffer.from(a);};
const scalar=(id,n)=>Buffer.concat([v(id*8),v(n)]);
const message=(id,bytes)=>Buffer.concat([v(id*8+2),v(bytes.length),bytes]);
function tile(name,extent=4096) {
  const feature=Buffer.concat([scalar(1,9007199254740993n),message(2,Buffer.from([0,0])),scalar(3,1),message(4,Buffer.from([9,20,40]))]);
  const layer=Buffer.concat([message(1,Buffer.from(name)),message(2,feature),message(3,Buffer.from('code')),message(4,message(1,Buffer.from('01'))),scalar(5,extent),scalar(15,2)]);
  return message(3,layer);
}
test('combines disjoint layer containers while preserving every inner payload byte',()=>{
  const a=gzipSync(tile('a')),b=tile('b'),combined=mergeDisjointTiles([a,b],{zoom:12});
  const originals=[...extractLayerPayloads(a,{zoom:12}),...extractLayerPayloads(b,{zoom:12})];
  for(const layer of extractLayerPayloads(combined.tileData,{zoom:12}))assert.deepEqual(layer.payload,originals.find(x=>x.name===layer.name).payload);
  const decoded=decodeTile(combined.tileData,{geometry:true});
  assert.equal(decoded.length,2);assert.equal(decoded[0].features[0].id,'9007199254740993');
  assert.deepEqual(decoded[0].features[0].properties,{code:'01'});assert.deepEqual(decoded[0].features[0].geometry,[[[10,20]]]);
  assert.equal(combined.copiedUnchanged,false);
});
test('passes a single compressed source tile through unchanged',()=>{
  const input=gzipSync(tile('a'));const merged=mergeDisjointTiles([input],{zoom:0});
  assert.deepEqual(merged.tileData,input);assert.equal(merged.copiedUnchanged,true);
});
test('rejects same-name layers within a source and between sources',()=>{
  assert.throws(()=>mergeDisjointTiles([tile('a'),tile('a')],{zoom:0}),/overlaps multiple/);
  assert.throws(()=>extractLayerPayloads(Buffer.concat([tile('a'),tile('a')]),{zoom:0}),/Duplicate layer/);
});
test('requires declared layers and the correct high-zoom extent',()=>{
  assert.throws(()=>extractLayerPayloads(tile('contours'),{zoom:0,allowedLayers:new Set(['a'])}),/excluded/);
  assert.throws(()=>extractLayerPayloads(tile('a'),{zoom:13}),/precision/);
  assert.equal(extractLayerPayloads(tile('a',16384),{zoom:13})[0].extent,16384);
});
test('rejects truncated containers and bounds decompression and combined payload size',()=>{
  assert.throws(()=>extractLayerPayloads(Buffer.from([26,128]),{zoom:0}),/Truncated/);
  assert.throws(()=>extractLayerPayloads(Buffer.from([8,1]),{zoom:0}),/top-level/);
  assert.throws(()=>extractLayerPayloads(gzipSync(Buffer.alloc(10000)),{zoom:0,maxBytes:1000}));
  const a=tile('a'),b=tile('b');assert.throws(()=>mergeDisjointTiles([a,b],{zoom:0,maxBytes:a.length+1}),/Combined/);
});

test('preserves mixed core/terrain extents and uint64 IDs at z13 with an explicit policy',()=>{
  const options={zoom:13,extentByLayer:{contours:4096,peaks:4096}};
  const inputs=[tile('buildings',16384),tile('contours'),tile('peaks')];
  const merged=mergeDisjointTiles(inputs,options);
  assert.deepEqual(merged.layers.map(l=>[l.name,l.extent]),[['buildings',16384],['contours',4096],['peaks',4096]]);
  for(const input of inputs){const [original]=extractLayerPayloads(input,options);assert.deepEqual(extractLayerPayloads(merged.tileData,options).find(l=>l.name===original.name).payload,original.payload);}
  assert.throws(()=>extractLayerPayloads(merged.tileData,{zoom:13}),/precision/);
  assert.throws(()=>extractLayerPayloads(tile('buildings'),options),/precision/);
  assert.throws(()=>extractLayerPayloads(tile('peaks'),{zoom:13,extentByLayer:{peaks:0}}),/policy/);
});

test('can remove reference contours without changing any retained layer payload',()=>{
  const options={zoom:13,extentByLayer:{contours:4096}};
  const input=Buffer.concat([tile('a',16384),tile('contours')]);
  const filtered=selectTileLayers(input,new Set(['a']),options);
  assert.deepEqual(extractLayerPayloads(filtered,options)[0].payload,extractLayerPayloads(input,options)[0].payload);
  assert.equal(selectTileLayers(input,new Set(['missing']),options),null);
  assert.deepEqual(selectTileLayers(input,new Set(['a','contours']),options),input);
});

const originalEmpty=fs.readFileSync(new URL('../fixtures/europe-source-empty-tile-20261029.pbf.gz',import.meta.url));
test('exact original SDK empty Tile is accepted without changing nonempty layer bytes',()=>{
 assert.equal(gunzipSync(originalEmpty).length,0);assert.deepEqual(extractLayerPayloads(originalEmpty,{zoom:12}),[]);
 assert.deepEqual(mergeDisjointTiles([originalEmpty],{zoom:12}).tileData,originalEmpty);
 const a=tile('a'),out=mergeDisjointTiles([originalEmpty,a],{zoom:12});assert.deepEqual(extractLayerPayloads(out.tileData,{zoom:12})[0].payload,extractLayerPayloads(a,{zoom:12})[0].payload);
 const empty=mergeDisjointTiles([originalEmpty,Buffer.alloc(0)],{zoom:12});assert.equal(gunzipSync(empty.tileData).length,0);assert.deepEqual(empty.layers,[]);
 assert.equal(selectTileLayers(originalEmpty,new Set(['a']),{zoom:12}),null);
});
test('empty support keeps malformed or unsupported nonempty containers rejected',()=>{
 for(const bad of [Buffer.from([0]),Buffer.from([8,1]),Buffer.from([26]),Buffer.from([26,0]),Buffer.from([31,139]),gzipSync(Buffer.from([0]))])assert.throws(()=>extractLayerPayloads(bad,{zoom:12}));
 assert.throws(()=>mergeDisjointTiles([],{zoom:12}),/at least/);
});
