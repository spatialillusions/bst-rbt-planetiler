import { extractLayerPayloads, mergeDisjointTiles } from './mvt-layer-merge.mjs';

export function run({inputs,zoom,owners,maximumTileBytes,verify=false}) {
  let bytes=0;const layers=[];
  for(const input of inputs) {
    const current=extractLayerPayloads(input.bytes,{zoom,allowedLayers:new Set(input.layers),maxBytes:maximumTileBytes});
    for(const layer of current){bytes+=layer.payload.length;if(bytes>maximumTileBytes)throw new Error('Combined layer payloads exceed tile budget');layers.push(layer);}
  }
  const tileData=verify?null:mergeDisjointTiles(inputs.map(input=>input.bytes),{zoom,allowedLayers:new Set(owners),maxBytes:maximumTileBytes}).tileData;
  return {value:{layers,tileData,copiedUnchanged:inputs.length===1},outputBytes:bytes+(tileData?.length??0)};
}
