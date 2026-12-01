import {test} from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';
import {validateStyleMin,createExpression} from '@maplibre/maplibre-gl-style-spec';
import {addSeaIce,extremaMonths} from '../../scripts/lib/sea-ice-style-v4.mjs';
import {addSeaIce as previous} from '../../scripts/lib/sea-ice-style-v3.mjs';
const input=name=>JSON.parse(fs.readFileSync(`test-data/tileserver-gl/styles/RBT-${name}/style.json`));
const evaluate=(expression,hemisphere,month,z=6)=>{
 const e=createExpression(expression);assert.equal(e.result,'success');
 return e.value.evaluate({zoom:z},{properties:{hemisphere,months:String(month).padStart(2,'0')}});
};
for(const name of ['TOPO','DARK','LIGHT','BROWN','GRAY'])test(name+' lower zooms show extrema independently in each hemisphere without duplicate lines',()=>{
 const original=input(name),snapshot=JSON.stringify(original);
 for(const month of [null,...Array.from({length:12},(_,i)=>i+1)]){
  const style=addSeaIce(original,{month,period:'2021-2025'});
  assert.equal(JSON.stringify(original),snapshot);assert.deepEqual(validateStyleMin(style).map(e=>e.message),[]);
  const isIce=l=>l.id.startsWith('sea-ice--');
  const coverFills=l=>isIce(l)&&l.type==='fill';
  const preceding=previous(original,{month,period:'2021-2025'});
  assert.deepEqual(style.layers.filter(l=>!isIce(l)),original.layers);
  assert.deepEqual(style.layers.filter(coverFills),preceding.layers.filter(coverFills));
  if(!original.layers.some(l=>l['source-layer']==='bathymetry_polygon')){
   assert.deepEqual(style.layers.filter(l=>!l.id.startsWith('sea-ice--months--')),preceding.layers.filter(l=>!l.id.startsWith('sea-ice--months--')));
  }
  const lines=style.layers.filter(l=>l.source==='SEAICEEDGE'&&l.type==='line');
  const labels=style.layers.filter(l=>l.source==='SEAICEEDGE'&&l.type==='symbol');
  assert(Math.max(...lines.map(l=>style.layers.indexOf(l)))<Math.min(...labels.map(l=>style.layers.indexOf(l))));
  for(const h of ['N','S'])for(let m=1;m<=12;m++)for(const z of [3,4,5,6,7]){
   const visible=lines.filter(l=>l.minzoom<=z&&evaluate(l.filter,h,m,z)).length;
   const early=[1,4,7,10,extremaMonths[h].minimum,extremaMonths[h].maximum].includes(m);
   const expected=z<4?0:month!==null?Number(month===m):Number(z>=6||early);
   assert.equal(visible,expected,`${name}, selected=${month}, ${h}/${m}, z${z}`);
   const matching=labels.filter(l=>l.minzoom<=z&&evaluate(l.filter,h,m,z));assert.equal(matching.length,expected);
   if(expected){
    const text=evaluate(matching[0].layout['text-field'],h,m,z);
    assert.equal(text.endsWith(' min'),m===extremaMonths[h].minimum);
    assert.equal(text.endsWith(' max'),false);
   }
  }
 }
});
test('seasonal envelope keeps its all-month meaning when extrema months are labeled',()=>{
 const style=addSeaIce(input('TOPO'),{period:'2021-2025'});
 assert.equal(style.metadata['rbt:sea-ice'].displayVersion,6);
 assert.deepEqual(style.metadata['rbt:sea-ice'].extremaMonths,{N:{minimum:9,maximum:3},S:{minimum:2,maximum:9}});
 assert.match(style.metadata['rbt:sea-ice'].seasonalEnvelope,/twelve/);
 assert.match(style.metadata['rbt:sea-ice'].extremaScope,/not a local/);
});
test('ice fills, edges and labels stay above the bathymetry fill and blur',()=>{
 const original=input('TOPO');
 const ocean=original.layers.findIndex(l=>l['source-layer']==='ocean_polygon');
 original.layers=original.layers.filter(l=>l['source-layer']!=='bathymetry_polygon');
 const depth=[
  {id:'fixture-depth-fill',type:'fill',source:original.layers[ocean].source,'source-layer':'bathymetry_polygon'},
  {id:'fixture-depth-blur',type:'line',source:original.layers[ocean].source,'source-layer':'bathymetry_polygon'},
 ];
 original.layers.splice(ocean+1,0,...depth);
 for(const month of [null,1,7]){
  const style=addSeaIce(original,{month,period:'2021-2025'});
  const isIce=l=>l.id.startsWith('sea-ice--');
  const lastDepth=style.layers.findLastIndex(l=>l['source-layer']==='bathymetry_polygon');
  assert.equal(style.layers.findIndex(isIce),lastDepth+1);
  assert(style.layers.filter(isIce).every(l=>style.layers.indexOf(l)>lastDepth));
  assert.deepEqual(style.layers.filter(l=>!isIce(l)),original.layers);
  assert.deepEqual(validateStyleMin(style).map(e=>e.message),[]);
 }
});
