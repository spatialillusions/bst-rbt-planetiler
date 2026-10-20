import test from 'node:test';
import assert from 'node:assert/strict';
import { validateLayers } from '../../scripts/lib/contract-validation.mjs';

const contract = { excludedLayers: ['contours'], precision: { observedReferenceExtent: { '13': 16384 } }, layers: [{ id: 'road', minzoom: 4, maxzoom: 13, geometry: 'linestring', attributes: [{ name: 'name', type: 'string' }, { name: 'rank', type: 'int' }] }] };
test('contract validator detects wrong types, precision, geometry, and fields', () => {
  const valid = { name: 'road', extent: 16384, features: [{ type: 2, propertyTypes: { name: 'string', rank: 'sint' } }] };
  assert.deepEqual(validateLayers([valid], contract, 13), []);
  const errors = validateLayers([{ ...valid, extent: 4096, features: [{ type: 1, propertyTypes: { rank: 'string', unknown: 'bool' } }] }], contract, 13);
  assert.equal(errors.length, 4);
});
