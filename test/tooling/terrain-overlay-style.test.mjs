import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { addPeakDisplay } from '../../scripts/lib/terrain-overlay-style.mjs';

test('peak display retains all original layer contents/order and provides a font-independent point marker in every theme',()=>{
  for(const theme of ['TOPO','DARK','LIGHT','BROWN','GRAY']){
    const original=JSON.parse(fs.readFileSync(`test-data/tileserver-gl/styles/RBT-${theme}/style.json`,'utf8'));
    const copy=structuredClone(original),result=addPeakDisplay(copy);
    assert.deepEqual(result.layers.slice(0,original.layers.length),original.layers);
    const additions=result.layers.slice(original.layers.length);assert.equal(additions.length,2);
    assert.equal(additions[0].type,'circle');assert.equal(additions[1].type,'symbol');
    assert.ok(additions.every(l=>l.source==='RBT' && l['source-layer']==='peaks'));
    assert.throws(()=>addPeakDisplay(copy),/already/);
  }
});
