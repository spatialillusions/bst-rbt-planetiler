// Pinned TileServer GL 5.6.0 respondImage() uses width===512 ? z : z-1,
// including static images. Expose MapLibre style zooms to the comparison cases.
export function staticRequestZoom(styleZoom, width, version = '5.6.0') {
  if (version !== '5.6.0') throw new Error('Reverify TileServer GL zoom convention before changing renderer version');
  if (!Number.isFinite(styleZoom) || styleZoom < 0) throw new Error('Invalid style zoom');
  return styleZoom + (width === 512 ? 0 : 1);
}

export function viewportBounds([longitude, latitude], width, height, styleZoom) {
  const world = 512 * 2 ** styleZoom;
  const centerY = (1 - Math.asinh(Math.tan(latitude * Math.PI / 180)) / Math.PI) / 2;
  const inverse = y => Math.atan(Math.sinh(Math.PI * (1 - 2 * Math.max(0, Math.min(1, y))))) * 180 / Math.PI;
  return { west: longitude - width / (2 * world) * 360, east: longitude + width / (2 * world) * 360,
    south: inverse(centerY + height / (2 * world)), north: inverse(centerY - height / (2 * world)) };
}

export function coversViewport(sourceBounds, view) {
  if (!sourceBounds?.length || sourceBounds.length !== 4) return false;
  const [west, south, east, north] = sourceBounds;
  const longitudeCovered = west <= -180 && east >= 180 || view.west >= west && view.east <= east;
  return longitudeCovered && view.south >= south && view.north <= north;
}

export function sourceViewportCoverage(source,view,tileZoom) {
  const outerBoundsCovered=coversViewport(source.bounds,view);
  const families=(source.familyCoverage??[]).map(family=>{
    const active=tileZoom>=family.minzoom&&tileZoom<=family.maxzoom;
    return {layers:family.layers,bounds:family.bounds,minzoom:family.minzoom,maxzoom:family.maxzoom,
      activeAtTileZoom:active,viewportCovered:!active||coversViewport(family.bounds,view)};
  });
  return {outerBoundsCovered,viewportCovered:outerBoundsCovered&&families.every(family=>family.viewportCovered),families};
}
