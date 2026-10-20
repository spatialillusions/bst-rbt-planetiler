import fs from 'node:fs';
import path from 'node:path';
import { createHash } from 'node:crypto';
import { PNG } from 'pngjs';
import pixelmatch from 'pixelmatch';
import { generatedPath } from './lib/output-path.mjs';

const args = process.argv.slice(2);
const opt = (key, fallback) => { const i = args.indexOf(key); return i < 0 ? fallback : args[i + 1]; };
const config = JSON.parse(fs.readFileSync('config/comparison-cases.json', 'utf8'));
const selectedCase = config.cases.find(c => c.id === opt('--case', 'stockholm'));
if (!selectedCase?.center) throw new Error('Unknown rendering case');
const zoom = Number(opt('--zoom', 13));
const styles = opt('--styles', config.styles.join(',')).split(',');
const root = generatedPath(opt('--output', `test-output/comparisons/renders/${selectedCase.id}-z${zoom}`));
const referenceUrl = opt('--reference-url', 'http://127.0.0.1:8080');
const candidateUrl = opt('--candidate-url', 'http://127.0.0.1:8081');
const { width, height } = config.viewport;
const report = { case: selectedCase.id, zoom, settings: config.viewport, center: selectedCase.center, excludedLayers: config.excludedSourceLayers, budgetStatus: config.budgets.status, parityAccepted: false, results: [] };
for (const style of styles) {
  const dir = path.join(root, style); fs.mkdirSync(dir, { recursive: true });
  const endpoint = `/styles/${encodeURIComponent(style)}/static/${selectedCase.center.join(',')},${zoom}/${width}x${height}.png`;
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
