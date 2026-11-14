import {addSeaIce as previous} from './sea-ice-style-v2.mjs';

// Pre-composite an opaque thematic fill against its ocean colour. This keeps
// buffered coastline fragments from accumulating opacity along overlap strips.
function blend(value,ice,alpha){
 if(Array.isArray(value)){
  if(value[0]!=='interpolate'||JSON.stringify(value[2])!=='["zoom"]')throw new Error('Unsupported ocean colour expression');
  return value.map((v,i)=>i>=4&&i%2===0?blend(v,ice,alpha):structuredClone(v));
 }
 const parse=v=>{
  if(/^#[0-9a-f]{6}$/i.test(v))return [1,3,5].map(i=>parseInt(v.slice(i,i+2),16));
  const m=v.match(/^rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)(?:\s*,\s*1)?\s*\)$/);
  if(!m)throw new Error('Unsupported opaque ocean colour '+v);return m.slice(1,4).map(Number);
 };
 const base=parse(value),top=parse(ice);return 'rgb('+base.map((v,i)=>Math.round(v*(1-alpha)+top[i]*alpha)).join(',')+')';
}

export function addSeaIce(style,{month=null,url='mbtiles://{SEAICE}',edgeUrl='mbtiles://{SEAICEEDGE}',period='1981-2010'}={}){
 if(!/^\d{4}-\d{4}$/.test(period))throw new Error('Invalid sea-ice period');
 const out=previous(style,{month,url}),ocean=style.layers.find(l=>l.type==='fill'&&l['source-layer']==='ocean_polygon');
 out.layers=out.layers.filter(l=>!['sea-ice--limit','sea-ice--limit--label'].includes(l.id));
 for(const l of out.layers.filter(l=>l.id.startsWith('sea-ice--')&&l.type==='fill')){
  if(month===null&&l.id.startsWith('sea-ice--seasonal--'))l.filter=['in',['get','hemisphere'],['literal',['N','S']]];
  const alpha=l.paint['fill-opacity'];
  l.paint['fill-color']=blend(ocean.paint['fill-color'],l.paint['fill-color'],alpha===0.9&&month===null?0.928:alpha);
  l.paint['fill-opacity']=1;
  l.paint['fill-antialias']=true;
 }
 const displayPeriod=period.replace('-',String.fromCharCode(8211));
 out.sources.SEAICE.attribution+=` Typical sea ice, ${displayPeriod}; 15% concentration threshold; coastal classification inferred.`;
 out.sources.SEAICEEDGE={type:'vector',url:edgeUrl,attribution:out.sources.SEAICE.attribution};
 const dark=style.name==='RBT-DARK',color=dark?'#bdcdd5':'#536c7b';
 const names=['Jan','Feb','Mar','Apr','May','Jun','Jul','Aug','Sep','Oct','Nov','Dec'];
 const quarters=['01','04','07','10'],others=['02','03','05','06','08','09','11','12'];
 const groups=month===null?[['quarterly',5,quarters],['monthly',7,others]]:[['selected',5,[String(month).padStart(2,'0')]]];
 const added=[];
 for(const [id,min,months] of groups){
  const filter=['in',['get','months'],['literal',months]];
  added.push({id:'sea-ice--months--'+id,type:'line',source:'SEAICEEDGE','source-layer':'sea_ice_edge',minzoom:min,filter,
   layout:{'line-cap':'round','line-join':'round'},paint:{'line-color':color,'line-width':['interpolate',['linear'],['zoom'],5,0.65,9,0.85],'line-opacity':0.62}});
  added.push({id:'sea-ice--months--'+id+'--label',type:'symbol',source:'SEAICEEDGE','source-layer':'sea_ice_edge',minzoom:min,filter,
   layout:{'symbol-placement':'line','symbol-spacing':420,'text-field':['match',['get','months'],...names.flatMap((n,i)=>[String(i+1).padStart(2,'0'),n]),''],'text-font':['NotoSansItalic'],'text-size':11,'text-max-angle':25,'text-padding':12,'text-allow-overlap':false,'text-ignore-placement':false,'symbol-avoid-edges':true},
   paint:{'text-color':color,'text-opacity':0.9,'text-halo-color':dark?'#303c49':'#f5fbfc','text-halo-width':1.4}});
 }
 // All month lines precede their labels, while original layer order is preserved.
 const at=out.layers.findLastIndex(l=>l.id.startsWith('sea-ice--')&&l.type==='fill')+1;
 out.layers.splice(at,0,...added.filter(l=>l.type==='line'),...added.filter(l=>l.type==='symbol'));
 out.metadata['rbt:sea-ice']={...out.metadata['rbt:sea-ice'],period,legend:`Typical sea-ice limits, ${displayPeriod}; 15% concentration threshold. Coastal classification inferred within the source land mask.`,displayVersion:4,seasonalEnvelope:month===null?'union of all twelve monthly extents':'not shown in selected-month mode',displayedLimits:'derived from identical smoothed fill envelopes; no independent official minimum outline',monthlyVisibility:'No lines below z5; Jan/Apr/Jul/Oct at z5–6; remaining months from z7; collision-aware labels.',overlapSafeOpaqueFills:true};
 return out;
}
