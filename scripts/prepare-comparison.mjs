import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { generatedPath } from './lib/output-path.mjs';
import { DatabaseSync } from 'node:sqlite';
import { loadCandidateProvenance } from './lib/candidate-provenance.mjs';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const args = process.argv.slice(2);
const opt = (key, fallback) => { const i = args.indexOf(key); return i < 0 ? fallback : args[i + 1]; };
const candidate = opt('--candidate');
const rendererWorkers=Number(opt('--renderer-workers','2'));
if(!Number.isInteger(rendererWorkers)||rendererWorkers<1||rendererWorkers>4)throw new Error('Renderer workers per style must be 1..4');
let candidateStatus=null;
if (candidate) {
  candidateStatus=await loadCandidateProvenance(candidate);
}
const output = generatedPath(opt('--output', 'test-output/comparisons/current'));
const assets = path.join(root, 'test-data/tileserver-gl');
const cases = JSON.parse(fs.readFileSync(path.join(root, 'config/comparison-cases.json'), 'utf8'));
const original = JSON.parse(fs.readFileSync(path.join(assets, 'config/config.json'), 'utf8'));
const originalHash = (await import('node:crypto')).createHash('sha256').update(fs.readFileSync(path.join(assets, 'config/config.json'))).digest('hex');
const manifest = { formatVersion: 2, referenceConfigSha256: originalHash, excludedLayers: cases.excludedSourceLayers, sides: [], absentStyles: Object.keys(original.styles).filter(id => !fs.existsSync(path.join(assets, 'styles', id, 'style.json'))) };
for (const side of candidate ? ['reference', 'candidate'] : ['reference']) {
  const target = path.join(output, side);
  fs.mkdirSync(target, { recursive: true });
  const styles = {};
  for (const id of cases.styles) {
    const sourceDir = path.join(assets, 'styles', id);
    if (!fs.existsSync(path.join(sourceDir, 'style.json'))) throw new Error(`Required style missing: ${id}`);
    const targetDir = path.join(target, 'styles', id);
    fs.cpSync(sourceDir, targetDir, { recursive: true });
    const style = JSON.parse(fs.readFileSync(path.join(sourceDir, 'style.json'), 'utf8'));
    style.layers = style.layers.filter(layer => !cases.excludedSourceLayers.includes(layer['source-layer']));
    fs.writeFileSync(path.join(targetDir, 'style.json'), JSON.stringify(style, null, 2) + '\n');
    styles[id] = { style: `${id}/style.json`, serve_data: true, serve_rendered: true };
  }
  const config = {
    options: {
      paths: { root, fonts: path.join(assets, 'fonts'), styles: path.join(target, 'styles'), mbtiles: root },
      serveAllFonts: true, maxScaleFactor: 2,
      // Lower idle renderer pools on the development machine; same setting for both sides.
      minRendererPoolSizes: [0, 0], maxRendererPoolSizes: [rendererWorkers, 1],
    },
    data: {
      RBT: { mbtiles: side === 'reference' ? path.join(assets, 'data/RBT.mbtiles') : path.resolve(candidate) },
      TERRAIN: { mbtiles: path.join(assets, 'data/TERRAIN.mbtiles'), encoding: 'mapbox', tileSize: 256 },
    }, styles,
  };
  const configPath = path.join(target, 'config.json');
  fs.writeFileSync(configPath, JSON.stringify(config, null, 2) + '\n');
  const archive = config.data.RBT.mbtiles;
  const database = new DatabaseSync(archive, { readOnly: true });
  let metadata;
  try { metadata = Object.fromEntries(database.prepare('SELECT name,value FROM metadata').all().map(r => [r.name, r.value])); }
  finally { database.close(); }
  manifest.sides.push({ side, config: configPath, archive, archiveBytes: fs.statSync(archive).size,
    bounds: metadata.bounds?.split(',').map(Number), minzoom: Number(metadata.minzoom), maxzoom: Number(metadata.maxzoom),
    buildManifest: fs.existsSync(archive + '.build.json') ? archive + '.build.json' : null,
    ...(side==='candidate'?{provenanceReceipt:candidateStatus.receipt}:{}),
    ...(side==='candidate'&&candidateStatus.familyProfiles?{familyCoverage:candidateStatus.familyProfiles}:{}),
    ...(side==='candidate'?{candidateStatus}:{}) });
}
fs.writeFileSync(path.join(output, 'manifest.json'), JSON.stringify(manifest, null, 2) + '\n');
console.log(JSON.stringify(manifest));
