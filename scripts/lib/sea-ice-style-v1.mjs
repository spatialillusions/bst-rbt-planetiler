/** Apply only to cloned/derived styles. Never edit the supplied style tree. */
export function addSeaIce(style,{month=null}={}) {
  if(month!==null && (!Number.isInteger(month)||month<1||month>12))throw new Error('month must be 1..12');
  const copy=structuredClone(style);
  if(copy.layers.some(l=>l.id.startsWith('sea-ice--')))throw new Error('Sea ice already installed');
  const ocean=copy.layers.findIndex(l=>l.type==='fill'&&l['source-layer']==='ocean_polygon');
  if(ocean<0)throw new Error('Ocean fill insertion point missing');
  const source=copy.layers[ocean].source;
  const filter=(n,s)=>['any',['all',['==',['get','hemisphere'],'N'],['==',['get','month'],n]],['all',['==',['get','hemisphere'],'S'],['==',['get','month'],s]]];
  const summer=filter(month??9,month??2), winter=filter(month??3,month??9);
  const dark=copy.name==='RBT-DARK';
  const color=dark?'#b4c8d5':copy.name==='RBT-BROWN'?'#e6efef':'#f5ffff';
  const added=[];
  for(const [layer,min,max] of [['sea_ice_polygon_low',0,5],['sea_ice_polygon',5,24]]) {
    if(month===null)added.push({id:'sea-ice--seasonal--'+min,type:'fill',source,'source-layer':layer,minzoom:min,maxzoom:max,filter:winter,paint:{'fill-color':color,'fill-opacity':0.28,'fill-antialias':false}});
    added.push({id:'sea-ice--coverage--'+min,type:'fill',source,'source-layer':layer,minzoom:min,maxzoom:max,filter:summer,paint:{'fill-color':color,'fill-opacity':0.9,'fill-antialias':false}});
  }
  // Insert immediately above the ocean, before inland water and existing labels.
  copy.layers.splice(ocean+1,0,...added);
  // Draw only measured offshore edges. Polygon outlines would expose coastline/sector/tile seams.
  const symbol=copy.layers.findIndex(l=>l.type==='symbol');
  const limits={id:'sea-ice--limit',type:'line',source,'source-layer':'sea_ice_edge',filter:month===null?['any',summer,winter]:summer,paint:{'line-color':dark?'#d4a7d8':'#9b5798','line-width':0.9,'line-dasharray':[5,3],'line-opacity':0.8}};
  const monthName=['match',['get','month'],1,'Jan',2,'Feb',3,'Mar',4,'Apr',5,'May',6,'Jun',7,'Jul',8,'Aug',9,'Sep',10,'Oct',11,'Nov','Dec'];
  const label={id:'sea-ice--limit--label',type:'symbol',source,'source-layer':'sea_ice_edge',filter:limits.filter,minzoom:3,maxzoom:10,
    layout:{'symbol-placement':'line','symbol-spacing':500,'text-field':['concat',monthName,' typical ice limit (1981–2010)'],'text-font':['NotoSansItalic'],'text-size':10,'text-max-angle':35},
    paint:{'text-color':dark?'#d4a7d8':'#9b5798','text-halo-color':dark?'#292c34':'#fffdf6','text-halo-width':1}};
  copy.layers.splice(symbol<0?copy.layers.length:symbol,0,limits,label);
  copy.metadata??={};
  copy.metadata['rbt:sea-ice']={period:'1981-2010',thresholdPercent:15,mode:month===null?'summer-winter-reference':'monthly',month,coastalInference:true,liveConditions:false,legend:'Typical sea-ice limits, 1981–2010; 15% concentration threshold. Coastal classification inferred within the source land mask.'};
  return copy;
}
