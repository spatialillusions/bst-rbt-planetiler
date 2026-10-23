import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { PNG } from 'pngjs';
import pixelmatch from 'pixelmatch';
import { generatedPath } from './lib/output-path.mjs';
import { staticRequestZoom, viewportBounds, coversViewport } from './lib/render-geometry.mjs';
import { DatabaseSync } from 'node:sqlite';
import { gunzipSync } from 'node:zlib';

const args = process.argv.slice(2);
const opt = (key, fallback) => { const i = args.indexOf(key); return i < 0 ? fallback : args[i + 1]; };
const casesPath=opt('--cases','config/comparison-cases.json'),casesBytes=fs.readFileSync(casesPath);
const config = JSON.parse(casesBytes.toString('utf8'));
const selectedCase = config.cases.find(c => c.id === opt('--case', 'stockholm'));
if (!selectedCase?.center) throw new Error('Unknown rendering case');
const zoom = Number(opt('--zoom', 13));
const styles = opt('--styles', config.styles.join(',')).split(',');
const root = generatedPath(opt('--output', `test-output/comparisons/renders/${selectedCase.id}-z${zoom}`));
const referenceUrl = opt('--reference-url', 'http://127.0.0.1:8080');
const candidateUrl = opt('--candidate-url', 'http://127.0.0.1:8081');
const { width, height } = config.viewport;
if(![width,height].every(value=>Number.isInteger(value) && value>=64 && value<=4096))throw new Error('Viewport dimensions must be integers between 64 and 4096');
if (config.viewport.bearing !== 0 || config.viewport.pitch !== 0) throw new Error('Viewport coverage currently requires zero bearing and pitch');
const rendererVersion = JSON.parse(fs.readFileSync('node_modules/tileserver-gl/package.json', 'utf8')).version;
const requestZoom = staticRequestZoom(zoom, width, rendererVersion);
const prepared = JSON.parse(fs.readFileSync(opt('--manifest', 'test-output/comparisons/current/manifest.json'), 'utf8'));
if (prepared.formatVersion !== 2) throw new Error('Run prepare-comparison.mjs to refresh archive provenance');
const viewBounds = viewportBounds(selectedCase.center, width, height, zoom);
const report = { formatVersion: 2, case: selectedCase.id, zoom, zoomConvention: 'MapLibre style zoom', staticRequestZoom: requestZoom, rendererVersion,
  casesPath:path.resolve(casesPath),casesSha256:createHash('sha256').update(casesBytes).digest('hex'),settings: config.viewport, center: selectedCase.center, viewBounds, excludedLayers: config.excludedSourceLayers, budgetStatus: config.budgets.status, parityAccepted: false, sourceChecks: [], results: [] };
const repeatability = args.includes('--require-identical') && referenceUrl === candidateUrl;
for (const [side, base] of [['reference', referenceUrl], ['candidate', candidateUrl]]) {
  const source = prepared.sides.find(s => s.side === (repeatability ? 'reference' : side));
  if (!source) throw new Error(`No prepared ${side} archive`);
  const z = Math.min(source.maxzoom, Math.floor(zoom)), n = 2 ** z;
  const [lon, lat] = selectedCase.center;
  const x = Math.floor((lon + 180) / 360 * n), y = Math.floor((1 - Math.asinh(Math.tan(lat * Math.PI / 180)) / Math.PI) / 2 * n);
  const database = new DatabaseSync(source.archive, { readOnly: true });
  let local;
  try { local = database.prepare('SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?').get(z,x,n-y-1)?.tile_data; }
  finally { database.close(); }
  const remote = await fetch(`${base}/data/RBT/${z}/${x}/${y}.pbf`, { signal: AbortSignal.timeout(30000) });
  const normalize = bytes => bytes[0] === 0x1f && bytes[1] === 0x8b ? gunzipSync(bytes) : bytes;
  let tileSha256 = null;
  if (local) {
    if (!remote.ok) throw new Error(`${side} did not serve the expected center tile: ${remote.status}`);
    const body = normalize(Buffer.from(await remote.arrayBuffer()));
    if (!Buffer.from(normalize(local)).equals(body)) throw new Error(`${side} server is serving different tile bytes; restart it with the prepared configuration`);
    tileSha256 = createHash('sha256').update(body).digest('hex');
  } else if (![204,404].includes(remote.status)) throw new Error(`${side} served an unexpected center tile`);
  report.sourceChecks.push({ side, archive: source.archive, centerTile: [z,x,y], tileSha256, viewportCovered: coversViewport(source.bounds, viewBounds), sourceBounds: source.bounds });
}
report.coverageComplete = report.sourceChecks.every(s => s.viewportCovered);
for (const style of styles) {
  const dir = path.join(root, style); fs.mkdirSync(dir, { recursive: true });
  const endpoint = `/styles/${encodeURIComponent(style)}/static/${selectedCase.center.join(',')},${requestZoom}/${width}x${height}.png`;
  const buffers = await Promise.all([referenceUrl, candidateUrl].map(async base => {
    const response = await fetch(base + endpoint, { signal: AbortSignal.timeout(60000) });
    if (!response.ok || !response.headers.get('content-type')?.includes('image/png')) throw new Error(`Failed render: ${base + endpoint} ${response.status}`);
    return Buffer.from(await response.arrayBuffer());
  }));
  const [reference, candidate] = buffers.map(b => PNG.sync.read(b));
  for (const png of [reference, candidate]) {
    if (png.width !== width || png.height !== height) throw new Error('Unexpected render dimensions');
    let varying = false;
    for (let i = 4; i < png.data.length; i += 4) if (png.data[i] !== png.data[0] || png.data[i + 1] !== png.data[1] || png.data[i + 2] !== png.data[2]) { varying = true; break; }
    if (!varying) throw new Error('Uniform/blank render');
  }
  const difference = new PNG({ width, height });
  const changedPixels = pixelmatch(reference.data, candidate.data, difference.data, width, height, { threshold: 0.1, includeAA: false });
  const overlay = new PNG({ width, height });
  for (let i = 0; i < overlay.data.length; i++) overlay.data[i] = i % 4 === 3 ? 255 : Math.round((reference.data[i] + candidate.data[i]) / 2);
  fs.writeFileSync(path.join(dir, 'reference.png'), buffers[0]); fs.writeFileSync(path.join(dir, 'candidate.png'), buffers[1]);
  fs.writeFileSync(path.join(dir, 'difference.png'), PNG.sync.write(difference)); fs.writeFileSync(path.join(dir, 'overlay.png'), PNG.sync.write(overlay));
  const result = { style, changedPixels, pixels: width * height, changedFraction: changedPixels / (width * height), referenceSha256: createHash('sha256').update(buffers[0]).digest('hex'), candidateSha256: createHash('sha256').update(buffers[1]).digest('hex') };
  fs.writeFileSync(path.join(dir, 'result.json'), JSON.stringify(result, null, 2) + '\n'); report.results.push(result);
}
if (args.includes('--require-identical') && report.results.some(r => r.changedPixels !== 0)) throw new Error('Repeatability comparison is not identical');
fs.writeFileSync(path.join(root, 'report.json'), JSON.stringify(report, null, 2) + '\n');
console.log(JSON.stringify(report));
