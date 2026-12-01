import {addSeaIce as previous} from './sea-ice-style-v3.mjs';

// These are the hemisphere-wide monthly extent extrema, not the month of
// furthest ice at every point on the all-month seasonal envelope.
export const extremaMonths={N:{minimum:9,maximum:3},S:{minimum:2,maximum:9}};

export function addSeaIce(style,options={}){
 const out=previous(style,options),month=options.month??null;
 const match=(hemisphere,m)=>['all',['==',['get','hemisphere'],hemisphere],['==',['get','months'],String(m).padStart(2,'0')]];
 const minimum=['any',...Object.entries(extremaMonths).map(([h,m])=>match(h,m.minimum))];
 const maximum=['any',...Object.entries(extremaMonths).map(([h,m])=>match(h,m.maximum))];
 const extrema=['any',minimum,maximum];
 const monthly=out.layers.filter(l=>l.id.startsWith('sea-ice--months--'));
 for(const l of monthly){
  l.minzoom=l.id.includes('--monthly')?6:4;
  if(l.type==='line')l.paint['line-width']=['interpolate',['linear'],['zoom'],4,0.65,9,0.85];
  if(l.id.includes('--monthly'))l.filter=['all',l.filter,['!',extrema]];
 }
 const label=monthly.find(l=>l.type==='symbol');
 const text=structuredClone(label.layout['text-field']);
 const extremaText=['case',minimum,['concat',text,' min'],text];
 if(month===null){
  const line=structuredClone(monthly.find(l=>l.type==='line'));
  const symbol=structuredClone(label);
  line.id='sea-ice--months--extrema';symbol.id=line.id+'--label';
  line.filter=structuredClone(extrema);symbol.filter=structuredClone(extrema);
  symbol.layout['text-field']=extremaText;
  // Keep the reference lines with the other lines, before any month labels.
  const firstLabel=out.layers.findIndex(l=>l.id.startsWith('sea-ice--months--')&&l.type==='symbol');
  out.layers.splice(firstLabel,0,line,symbol);
 }else{
  label.layout['text-field']=extremaText;
 }
 // Bathymetry can follow the ocean anchor in the base style. Keep all ice
 // fills, limits and labels above it without changing the base layer order.
 const isIce=layer=>layer.id.startsWith('sea-ice--');
 const isBathymetry=layer=>layer['source-layer']==='bathymetry_polygon';
 if(out.layers.findLastIndex(isBathymetry)>out.layers.findIndex(isIce)){
  const iceLayers=out.layers.filter(isIce);
  const baseLayers=out.layers.filter(layer=>!isIce(layer));
  baseLayers.splice(baseLayers.findLastIndex(isBathymetry)+1,0,...iceLayers);
  out.layers=baseLayers;
 }
 out.metadata['rbt:sea-ice']={...out.metadata['rbt:sea-ice'],displayVersion:6,
  extremaMonths:structuredClone(extremaMonths),extremaScope:'Hemisphere-wide monthly extent; not a local maximum or minimum date.',
  monthlyVisibility:'No lines below z4; Jan/Apr/Jul/Oct and hemisphere minimum/maximum months from z4; all months from z6; collision-aware labels.',
  legend:out.metadata['rbt:sea-ice'].legend+' Labels min identify the hemisphere-wide minimum month; other labels show the month only.'+(month===null?' The pale seasonal envelope is the union of all twelve months.':'')};
 return out;
}
