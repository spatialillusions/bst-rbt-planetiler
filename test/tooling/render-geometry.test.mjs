import test from 'node:test';
import assert from 'node:assert/strict';
import { staticRequestZoom, viewportBounds, coversViewport,sourceViewportCoverage } from '../../scripts/lib/render-geometry.mjs';

test('static requests produce the specified MapLibre zoom for each image width', () => {
  assert.equal(staticRequestZoom(13,768), 14); assert.equal(staticRequestZoom(13,512), 13); assert.equal(staticRequestZoom(0,768), 1);
  assert.throws(() => staticRequestZoom(13,768,'another-version'));
});
test('coverage uses the native 512-pixel world and rejects outside-extract views', () => {
  const world = viewportBounds([0,0],512,512,0);
  assert.equal(world.west,-180); assert.equal(world.east,180); assert.ok(Math.abs(world.north-85.05112878)<1e-8);
  assert.equal(coversViewport([-180,-85.051129,180,85.051129],world),true);
  assert.equal(coversViewport([17.4,58.9,18.9,59.8],viewportBounds([18.0686,59.3293],768,768,9)),true);
  assert.equal(coversViewport([17.4,58.9,18.9,59.8],viewportBounds([18.0686,59.3293],768,768,8)),false);
});

test('broad assembly bounds cannot hide a missing active family viewport',()=>{
  const view={west:17.9,east:18.1,south:59.2,north:59.4};
  const source={bounds:[-180,-85,180,85],familyCoverage:[{layers:['building_polygon'],bounds:[10,54,25,70],minzoom:13,maxzoom:13},
    {layers:['landcover_polygon'],bounds:[11,55,18,60],minzoom:4,maxzoom:13}]};
  const result=sourceViewportCoverage(source,view,13);assert.equal(result.outerBoundsCovered,true);assert.equal(result.viewportCovered,false);
  assert.equal(result.families[1].viewportCovered,false);
  source.familyCoverage=[source.familyCoverage[0]];source.familyCoverage[0].bounds=[0,0,1,1];
  assert.equal(sourceViewportCoverage(source,view,12).viewportCovered,true);
  assert.equal(sourceViewportCoverage(source,view,13).viewportCovered,false);
});
