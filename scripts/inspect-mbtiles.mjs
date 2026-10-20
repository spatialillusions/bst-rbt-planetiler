import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { decodeTile } from './lib/mvt.mjs';
import { generatedPath } from './lib/output-path.mjs';

const argv = process.argv.slice(2);
function option(key, fallback) { const i = argv.indexOf(key); return i < 0 ? fallback : argv[i + 1]; }
const filename = option('--mbtiles');
if (!filename) throw new Error('Usage: node scripts/inspect-mbtiles.mjs --mbtiles FILE [--cases config/comparison-cases.json] [--output FILE]');
const db = new DatabaseSync(filename, { readOnly: true });
try {
  const metadata = Object.fromEntries(db.prepare('select name,value from metadata').all().map(r => [r.name, r.name === 'json' ? JSON.parse(r.value) : r.value]));
  const cases = JSON.parse(fs.readFileSync(option('--cases', 'config/comparison-cases.json'), 'utf8'));
  const query = db.prepare('select tile_data from tiles where zoom_level=? and tile_column=? and tile_row=?');
  const samples = [];
  for (const testCase of cases.cases.filter(c => c.center)) {
    for (const z of testCase.zooms) {
      const [lon, lat] = testCase.center;
      const n = 2 ** z;
      const x = Math.max(0, Math.min(n - 1, Math.floor((lon + 180) / 360 * n)));
      const y = Math.max(0, Math.min(n - 1, Math.floor((1 - Math.asinh(Math.tan(Math.max(-85.05112878, Math.min(85.05112878, lat)) * Math.PI / 180)) / Math.PI) / 2 * n)));
      const row = query.get(z, x, n - 1 - y);
      const layers = row ? decodeTile(row.tile_data).map(layer => {
        const types = {}, geometryCounts = {}, subclasses = {};
        for (const feature of layer.features) {
          geometryCounts[feature.type] = (geometryCounts[feature.type] ?? 0) + 1;
          for (const [key, type] of Object.entries(feature.propertyTypes)) (types[key] ??= new Set()).add(type);
          if (feature.properties.subclass) subclasses[feature.properties.subclass] = (subclasses[feature.properties.subclass] ?? 0) + 1;
        }
        return {
          id: layer.name, extent: layer.extent, version: layer.version, features: layer.features.length,
          geometryCounts, fieldWireTypes: Object.fromEntries(Object.entries(types).sort().map(([k, v]) => [k, [...v].sort()])), subclasses,
          examples: layer.features.slice(0, 2),
        };
      }) : [];
      samples.push({ case: testCase.id, z, x, y, tmsY: n - 1 - y, bytes: row?.tile_data.length ?? 0, layers });
    }
  }
  const result = { formatVersion: 1, input: path.resolve(filename), bytes: fs.statSync(filename).size, metadata, samples };
  const output = option('--output') ? generatedPath(option('--output')) : undefined;
  if (output) { fs.mkdirSync(path.dirname(output), { recursive: true }); fs.writeFileSync(output, JSON.stringify(result, null, 2) + '\n'); }
  const extentByZoom = {};
  for (const sample of samples) for (const layer of sample.layers.filter(l => l.id !== 'contours')) (extentByZoom[sample.z] ??= new Set()).add(layer.extent);
  console.log(JSON.stringify({ input: filename, layers: metadata.json?.vector_layers?.length, samples: samples.length, extentByZoom: Object.fromEntries(Object.entries(extentByZoom).map(([z, values]) => [z, [...values]])), output }));
} finally { db.close(); }
