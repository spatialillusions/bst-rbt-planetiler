import test from 'node:test';
import assert from 'node:assert/strict';
import { gzipSync } from 'node:zlib';
import { decodeTile, decodeValue, fields, packed, decodeGeometry } from '../../scripts/lib/mvt.mjs';

// Hand-encoded MVT v2: layer "test", extent 4096; point feature ID=1 at (10,20).
const pointTile = Buffer.from('1a160a047465737412090801180122030914282880207802', 'hex');
test('decodes known point geometry and layer extent', () => {
  const [layer] = decodeTile(pointTile, { geometry: true });
  assert.equal(layer.name, 'test'); assert.equal(layer.extent, 4096); assert.equal(layer.version, 2);
  assert.deepEqual(layer.features[0], { id: 1, type: 1, properties: {}, propertyTypes: {}, geometry: [[[10, 20]]] });
});
test('reads compressed tiles identically', () => assert.deepEqual(decodeTile(gzipSync(pointTile)), decodeTile(pointTile)));
test('focused comparisons decode only selected layers while full validation remains the default',()=>{
  assert.deepEqual(decodeTile(pointTile,{layerNames:new Set(['test'])}),decodeTile(pointTile));
  assert.deepEqual(decodeTile(gzipSync(pointTile),{geometry:true,layerNames:new Set(['other'])}),[]);
  const corruptFeature=Buffer.from(pointTile);corruptFeature[15]=0xff;
  assert.throws(()=>decodeTile(corruptFeature));
  assert.deepEqual(decodeTile(corruptFeature,{layerNames:new Set(['other'])}),[]);
});
test('preserves strings, boolean types, and signed values', () => {
  assert.deepEqual(decodeValue(Buffer.from('0a023031', 'hex')), { type: 'string', value: '01' });
  assert.deepEqual(decodeValue(Buffer.from('3801', 'hex')), { type: 'bool', value: true });
  assert.deepEqual(decodeValue(Buffer.from('3003', 'hex')), { type: 'sint', value: -2 });
  assert.deepEqual(decodeValue(Buffer.from('28ffffffffffffffff7f', 'hex')), { type: 'uint', value: '9223372036854775807' });
});
test('rejects corrupt/truncated payloads and invalid commands', () => {
  assert.throws(() => fields(Buffer.from('1aff', 'hex')), /Truncated/);
  assert.throws(() => fields(Buffer.from('1a08ff', 'hex')), /Truncated/);
  assert.throws(() => packed(Buffer.from('80', 'hex')), /Truncated/);
  assert.throws(() => decodeGeometry([10, 2, 2], 2), /before MoveTo/);
  assert.throws(() => decodeGeometry([9, 2], 1), /Truncated/);
});
