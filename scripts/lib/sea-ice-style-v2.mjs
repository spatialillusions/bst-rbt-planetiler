import {addSeaIce as legacy} from './sea-ice-style-v1.mjs';
/** Compact monthly schema, independently served SEAICE source; originals are cloned. */
export function addSeaIce(style,{month=null,url='mbtiles://{SEAICE}'}={}) {
 const out=legacy(style,{month});
 if(out.sources.SEAICE)throw new Error('SEAICE source already exists');
 out.sources.SEAICE={type:'vector',url,attribution:"Sea ice derived from <a href='https://doi.org/10.7265/a98x-0f50'>NSIDC Sea Ice Index v4</a>; coastlines © OpenStreetMap contributors and Natural Earth."};
 const adapt=value=>{
  if(!Array.isArray(value))return value;
  if(value[0]==='=='&&JSON.stringify(value[1])==='["get","month"]')return ['in',String(value[2]).padStart(2,'0'),['get','months']];
  return value.map(adapt);
 };
 for(const l of out.layers.filter(l=>l.id.startsWith('sea-ice--'))){
  l.source='SEAICE';l.filter=adapt(l.filter);
  if(l.type==='symbol'){
   const referenceMonth=['case',['==',['get','hemisphere'],'N'],['case',['in','09',['get','months']],'Sep','Mar'],['case',['in','02',['get','months']],'Feb','Sep']];
   const monthNames=['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'];
   l.layout['text-field']=['concat',month===null?referenceMonth:monthNames[month-1],' typical ice limit (1981–2010)'];
  }
 }
 // Some supplied contour symbols precede the ocean. Keep limit lines above
 // the ice/ocean fills even when the first symbol is earlier in the style.
 const limits=out.layers.filter(l=>l.id==='sea-ice--limit'||l.id==='sea-ice--limit--label');
 out.layers=out.layers.filter(l=>!limits.includes(l));
 const insertion=out.layers.findLastIndex(l=>l.id.startsWith('sea-ice--')&&l.type==='fill')+1;
 out.layers.splice(insertion,0,...limits);
 out.metadata['rbt:sea-ice'].schema='compact-month-membership-v1';
 out.metadata['rbt:sea-ice'].source='SEAICE';
 return out;
}
