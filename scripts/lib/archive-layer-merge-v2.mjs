import { mergeArchives as mergeArchiveBase } from './archive-layer-merge.mjs';
import { extractLayerPayloads, mergeDisjointTiles } from './mvt-layer-merge-v2.mjs';

/** Reuse the common merge with the qualified empty-tile-aware wire codec. */
export function mergeArchives(plan, options={}) {
  return mergeArchiveBase(plan,{...options,extractLayers:extractLayerPayloads,mergeTiles:mergeDisjointTiles});
}
