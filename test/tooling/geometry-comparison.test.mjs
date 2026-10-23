import test from 'node:test';
import assert from 'node:assert/strict';
import { attributeSignature, compareGeometries } from '../../scripts/lib/geometry-comparison.mjs';
const feature=(geometry,properties={},type=2)=>({geometry,properties,type});
const layer=(features,extent=4096)=>({features,extent});
test('unsafe MVT integers compare exactly to numeric floats while genuine strings remain distinct',()=>{
  assert.equal(attributeSignature({area:'9248477632528384'},{area:'uint'}),attributeSignature({area:9248477632528384},{area:'double'}));
  assert.notEqual(attributeSignature({area:'9248477632528385'},{area:'uint'}),attributeSignature({area:9248477632528384},{area:'double'}));
  assert.notEqual(attributeSignature({area:'9248477632528384'},{area:'string'}),attributeSignature({area:9248477632528384},{area:'double'}));
  assert.notEqual(attributeSignature({area:'18446744073709551615'},{area:'uint'}),attributeSignature({area:18446744073709551615},{area:'double'}));
});
test('geometry comparison normalizes extent, ring start, orientation and attribute changes',()=>{
  const a=layer([feature([[[0,0],[10,0],[10,10],[0,0]]],{area:50},3)]);
  const b=layer([feature([[[40,40],[40,0],[0,0],[40,40]]],{area:51},3)],16384);
  const result=compareGeometries(a,b);
  assert.equal(result.equivalentPaths,1);assert.equal(result.equivalentPathsWithDifferentAttributes,1);assert.equal(result.distance.maximum,0);
  assert.deepEqual(result.equivalentPathAttributeDifferences,{area:1});
});
test('equivalent-path diagnostics count all rank differences and separate named from unnamed groups',()=>{
  const a=layer([feature([[[0,0]]],{rank:1},1),feature([[[10,10]]],{name:'Shared',rank:2},1)]);
  const b=layer([feature([[[0,0]]],{rank:3},1),feature([[[10,10]]],{name:'Shared',rank:4},1)]);
  const result=compareGeometries(a,b,{exampleLimit:1});
  assert.deepEqual(result.rankDifferences,{named:1,unnamed:1});assert.deepEqual(result.equivalentPathAttributeDifferences,{rank:2});assert.equal(result.examples.length,1);
});
test('geometry distances use segments and do not mistake resampling or reversal for shape displacement',()=>{
  const a=layer([feature([[[0,0],[10,0]]],{name:'river',length:10})]);
  const b=layer([feature([[[10,0],[5,0],[0,0]]],{name:'river',length:11})]);
  const result=compareGeometries(a,b);
  assert.equal(result.paired,1);assert.equal(result.equivalentPaths,0);assert.equal(result.distance.maximum,0);
  const shifted=compareGeometries(a,layer([feature([[[0,3],[10,3]]],{name:'river'})]));
  assert.equal(shifted.distance.maximum,3);
});

test('frequent rank differences cannot hide rare classification examples',()=>{
  const a=layer([feature([[[0,0]]],{rank:1,subclass:'cemetery'},1),feature([[[10,10]]],{rank:2,subclass:'cemetery'},1)]);
  const b=layer([feature([[[0,0]]],{rank:3,subclass:'cemetery'},1),feature([[[10,10]]],{rank:4,subclass:'grave_yard'},1)]);
  const result=compareGeometries(a,b,{exampleLimit:1});
  assert.equal(result.examples[0].referenceIndex,0);
  assert.equal(result.equivalentPathAttributeExamples.rank.length,1);
  const example=result.equivalentPathAttributeExamples.subclass[0];
  assert.equal(example.referenceIndex,1);assert.equal(example.candidateAttributes.subclass,'grave_yard');
  assert.deepEqual(example.referenceBounds,[10,10,10,10]);
  assert.deepEqual(result.equivalentPathAttributeDifferences,{rank:2,subclass:1});
});
test('geometry matching leaves ties, changed classifications, distant features and excessive pairs unmatched',()=>{
  const a=layer([feature([[[0,0],[10,0]]],{class:'road'})]);
  const tie=compareGeometries(a,layer([feature([[[0,1],[10,1]]],{class:'road'}),feature([[[0,-1],[10,-1]]],{class:'road'})]));
  assert.equal(tie.paired,0);assert.equal(tie.unmatchedCandidate,2);
  assert.equal(compareGeometries(a,layer([feature([[[0,0],[10,1]]],{class:'rail'})])).paired,0);
  assert.equal(compareGeometries(a,layer([feature([[[0,40],[10,40]]],{class:'road'})])).paired,0);
  const bounded=compareGeometries(a,layer([feature([[[0,1],[10,1]]],{class:'road'})]),{maximumPairVertices:3});
  assert.equal(bounded.skippedLargePairs,1);assert.equal(bounded.paired,0);
});
