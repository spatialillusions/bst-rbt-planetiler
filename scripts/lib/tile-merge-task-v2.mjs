import { extractLayerPayloads, mergeDisjointTiles } from './mvt-layer-merge-v2.mjs';

export function run({inputs,zoom,owners,maximumTileBytes,verify=false,tileAddress}) {
  let bytes=0,emptyInputs=0;const layers=[];
  for(const input of inputs) {
    let current;try{current=extractLayerPayloads(input.bytes,{zoom,allowedLayers:new Set(input.layers),maxBytes:maximumTileBytes});}
    catch(error){throw new Error('Source '+(input.archive??'<fixture>')+' tile '+JSON.stringify(tileAddress)+': '+error.message);}
    if(!current.length)emptyInputs++;
    for(const layer of current){bytes+=layer.payload.length;if(bytes>maximumTileBytes)throw new Error('Combined layer payloads exceed tile budget');layers.push(layer);}
  }
  const tileData=verify?null:mergeDisjointTiles(inputs.map(input=>input.bytes),{zoom,allowedLayers:new Set(owners),maxBytes:maximumTileBytes}).tileData;
  return {value:{layers,tileData,copiedUnchanged:inputs.length===1,emptyInputs,emptyOutput:layers.length===0},outputBytes:bytes+(tileData?.length??0)};
}
