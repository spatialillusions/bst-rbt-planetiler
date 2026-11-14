import { gzipSync, gunzipSync } from 'node:zlib';

const DEFAULT_MAX_BYTES=128*1024*1024;
const view=value=>Buffer.isBuffer(value)?value:value instanceof Uint8Array?Buffer.from(value.buffer,value.byteOffset,value.byteLength):(()=>{throw new TypeError('Tile must be bytes');})();

function cursor(bytes) {
  let position=0;
  function unsigned() {
    let value=0;
    for(let i=0;i<10;i++) {
      if(position>=bytes.length)throw new Error('Truncated protobuf varint');
      const b=bytes[position++];
      if(i===9 && b>1)throw new Error('Protobuf varint exceeds uint64');
      value+=(b&127)*2**(i*7);
      if(!(b&128)) {if(!Number.isSafeInteger(value))throw new Error('Container integer exceeds safe range');return value;}
    }
    throw new Error('Invalid protobuf varint');
  }
  function skipVarint() {
    for(let i=0;i<10;i++) {
      if(position>=bytes.length)throw new Error('Truncated protobuf varint');
      const b=bytes[position++];if(i===9 && b>1)throw new Error('Protobuf varint exceeds uint64');if(!(b&128))return;
    }
    throw new Error('Invalid protobuf varint');
  }
  function take(size) {
    if(!Number.isSafeInteger(size) || size<0 || size>bytes.length-position)throw new Error('Truncated protobuf payload');
    const result=bytes.subarray(position,position+size);position+=size;return result;
  }
  function key() {
    const value=unsigned();if(value<8 || value>0xffffffff)throw new Error('Invalid protobuf field key');
    return {field:Math.floor(value/8),wire:value%8};
  }
  function skip(wire) {
    if(wire===0)skipVarint();else if(wire===1)take(8);else if(wire===5)take(4);else if(wire===2)take(unsigned());else throw new Error('Unsupported protobuf wire type');
  }
  return {unsigned,take,key,skip,done:()=>position===bytes.length};
}

function layerInfo(payload) {
  const data=cursor(payload);let name,version,extent,features=0;
  while(!data.done()) {
    const {field,wire}=data.key();
    if(field===1) {
      if(wire!==2 || name!==undefined)throw new Error('Invalid/duplicate MVT layer name');
      name=data.take(data.unsigned()).toString('utf8');
    }else if(field===5 || field===15) {
      if(wire!==0)throw new Error('Invalid MVT layer scalar wire type');
      if(field===5) {if(extent!==undefined)throw new Error('Duplicate MVT extent');extent=data.unsigned();}
      else {if(version!==undefined)throw new Error('Duplicate MVT version');version=data.unsigned();}
    }else {
      if(field===2) {if(wire!==2)throw new Error('Invalid MVT feature wire type');features++;}
      // Skip feature messages whole. Their uint64 IDs, geometry command stream,
      // attribute dictionaries and scalar wire types remain byte-for-byte intact.
      data.skip(wire);
    }
  }
  if(!name || version!==2 || extent===undefined)throw new Error('Incomplete/unsupported MVT layer header');
  return {name,version,extent,features,payload};
}

export function extractLayerPayloads(input,{zoom,allowedLayers,extentByLayer={},maxBytes=DEFAULT_MAX_BYTES}={}) {
  if(!Number.isInteger(zoom) || zoom<0 || zoom>13 || !Number.isSafeInteger(maxBytes) || maxBytes<1)throw new Error('Invalid tile zoom/byte budget');
  if(!extentByLayer || Array.isArray(extentByLayer) || Object.values(extentByLayer).some(n=>!Number.isSafeInteger(n) || n<1 || n>65536))throw new Error('Invalid per-layer extent policy');
  const compressed=view(input);if(compressed.length>maxBytes)throw new Error('Compressed tile exceeds byte budget');
  const bytes=compressed[0]===0x1f && compressed[1]===0x8b?gunzipSync(compressed,{maxOutputLength:maxBytes}):compressed;
  if(bytes.length>maxBytes)throw new Error('Tile exceeds byte budget');
  const data=cursor(bytes),result=[],names=new Set(),expectedExtent=zoom===13?16384:4096;
  while(!data.done()) {
    const {field,wire}=data.key();if(field!==3 || wire!==2)throw new Error('Unsupported top-level MVT field');
    const layer=layerInfo(data.take(data.unsigned()));
    if(names.has(layer.name))throw new Error('Duplicate layer within source tile: '+layer.name);
    if(allowedLayers && !allowedLayers.has(layer.name))throw new Error('Undeclared/excluded source layer: '+layer.name);
    if(layer.extent!==(Object.hasOwn(extentByLayer,layer.name)?extentByLayer[layer.name]:expectedExtent))throw new Error('Source extent differs from RBT precision: '+layer.name);
    names.add(layer.name);result.push(layer);
  }
  // A zero-byte Tile has zero repeated Layer fields. Nonempty malformed or
  // unsupported containers still fail in the strict parser above.
  return result;
}

function varint(value) {
  const bytes=[];do {const rest=value%128;value=Math.floor(value/128);bytes.push(rest+(value?128:0));}while(value);
  return Buffer.from(bytes);
}

/** Select whole Layer messages without decoding/re-encoding their features. */
export function selectTileLayers(input,keep,options) {
  const layers=extractLayerPayloads(input,options),selected=layers.filter(layer=>keep.has(layer.name));
  if(!selected.length)return null;
  if(selected.length===layers.length)return view(input);
  return gzipSync(Buffer.concat(selected.flatMap(layer=>[Buffer.from([26]),varint(layer.payload.length),layer.payload])),{level:6});
}

/** Only disjoint layers can use this path. This never merges features within a layer. */
export function mergeDisjointTiles(inputs,options) {
  if(!inputs.length)throw new Error('Provide at least one source tile');
  const layers=[],names=new Set();let bytes=0;
  for(const input of inputs)for(const layer of extractLayerPayloads(input,options)) {
    if(names.has(layer.name))throw new Error('Layer overlaps multiple sources; feature merging is required: '+layer.name);
    names.add(layer.name);layers.push(layer);bytes+=layer.payload.length+1+varint(layer.payload.length).length;
  }
  if(bytes>(options.maxBytes??DEFAULT_MAX_BYTES))throw new Error('Combined tile exceeds byte budget');
  layers.sort((a,b)=>a.name<b.name?-1:a.name>b.name?1:0);
  const tileData=inputs.length===1?view(inputs[0]):gzipSync(Buffer.concat(layers.flatMap(layer=>[Buffer.from([26]),varint(layer.payload.length),layer.payload])),{level:6});
  if(tileData.length>(options.maxBytes??DEFAULT_MAX_BYTES))throw new Error('Compressed combined tile exceeds byte budget');
  return {tileData,layers:layers.map(({name,version,extent,features})=>({name,version,extent,features})),copiedUnchanged:inputs.length===1};
}
