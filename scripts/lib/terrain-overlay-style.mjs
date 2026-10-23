/** Additions to derived styles only; retain the original contour filters/order. */
export function addPeakDisplay(style) {
  if(style.layers.some(l=>l.id.startsWith('external-peaks--')))throw new Error('Peak display is already installed');
  const dark=style.name==='RBT-DARK',color=dark?'#e5c6c8':'#743e45',halo=dark?'#292c34':'#fffdf6';
  const filter=['<=',['get','rank'],['step',['zoom'],1,10,3,11,7,12,15,13,30,14,50]];
  const name=['case',['!=',['coalesce',['get','name'],''],''],['get','name'],['!=',['coalesce',['get','name_en'],''],''],['get','name_en'],''];
  const height=['case',['has','ele'],['concat',['to-string',['get','ele']],' m'],''];
  const layout={'text-font':['NotoSansBold'],'text-size':['interpolate',['linear'],['zoom'],9,10,13,12],
    'symbol-sort-key':['get','rank'],'text-allow-overlap':false,'text-ignore-placement':false,'text-padding':3,'text-max-width':16};
  style.layers.push({id:'external-peaks--marker',type:'circle',source:'RBT','source-layer':'peaks',minzoom:9,filter,
    paint:{'circle-radius':3,'circle-color':color,'circle-stroke-color':halo,'circle-stroke-width':1.3}});
  style.layers.push({id:'external-peaks--label',type:'symbol',source:'RBT','source-layer':'peaks',minzoom:9,filter,
    layout:{...layout,'text-field':['concat',name,['case',['all',['!=',name,''],['has','ele']],'\n',''],height],
      'text-anchor':'top','text-offset':[0,0.9],'text-optional':true},
    paint:{'text-color':color,'text-halo-color':halo,'text-halo-width':1.3}});
  style.metadata??={};style.metadata['rbt:external-peaks']={optional:true,rankFiltered:true,elevationUnit:'metres',sourceLayer:'peaks'};
  return style;
}
