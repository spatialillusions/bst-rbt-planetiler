import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { decodeTile } from './lib/mvt.mjs';
import { generatedPath } from './lib/output-path.mjs';
import { validateLayers } from './lib/contract-validation.mjs';
import { compareGeometries } from './lib/geometry-comparison.mjs';

const argv = process.argv.slice(2);
const opt = (key, fallback) => { const i = argv.indexOf(key); return i < 0 ? fallback : argv[i + 1]; };
const candidate = opt('--candidate');
if (!candidate) throw new Error('Provide --candidate FILE');
const cases = JSON.parse(fs.readFileSync('config/comparison-cases.json', 'utf8'));
const selected = cases.cases.find(c => c.id === opt('--case', 'stockholm'));
if (!selected?.center) throw new Error('Unknown case');
const zoom = Number(opt('--zoom', 13));
const output = generatedPath(opt('--output', `test-output/comparisons/data/${selected.id}-z${zoom}.json`));
const contract = JSON.parse(fs.readFileSync('config/layer-contract.json', 'utf8'));
const n = 2 ** zoom, [lon, lat] = selected.center;
const x = Math.floor((lon + 180) / 360 * n), y = Math.floor((1 - Math.asinh(Math.tan(lat * Math.PI / 180)) / Math.PI) / 2 * n);
const report = { case: selected.id, xyz: [zoom, x, y], parityAccepted: false, sides: {}, layers: [] };
const decoded = {};
for (const [side, filename] of [['reference', opt('--reference', 'test-data/tileserver-gl/data/RBT.mbtiles')], ['candidate', candidate]]) {
  const db = new DatabaseSync(filename, { readOnly: true });
  try {
    const row = db.prepare('SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?').get(zoom, x, n - y - 1);
    decoded[side] = row ? decodeTile(row.tile_data, { geometry: true }).filter(l => !contract.excludedLayers.includes(l.name)) : [];
    report.sides[side] = { file: path.resolve(filename), tileBytes: row?.tile_data.length ?? 0, tilePresent: !!row, schemaErrors: validateLayers(decoded[side], contract, zoom) };
  } finally { db.close(); }
}
const signature = attrs => JSON.stringify(Object.fromEntries(Object.entries(attrs).sort(([a], [b]) => a.localeCompare(b))));
for (const id of [...new Set(Object.values(decoded).flat().map(l => l.name))].sort()) {
  const result = { id };
  for (const side of ['reference', 'candidate']) {
    const layer = decoded[side].find(l => l.name === id);
    const attrs = {}, names = {}, values = {};
    for (const feature of layer?.features ?? []) {
      const key = signature(feature.properties); attrs[key] = (attrs[key] ?? 0) + 1;
      if (feature.properties.name) names[feature.properties.name] = (names[feature.properties.name] ?? 0) + 1;
      for (const field of ['subclass', 'class', 'dps_type', 'lifecycle_type', 'z_level']) {
        const value = feature.properties[field];
        if (value != null) { const counts = values[field] ??= {}; counts[String(value)] = (counts[String(value)] ?? 0) + 1; }
      }
    }
    result[side] = { features: layer?.features.length ?? 0, extent: layer?.extent ?? null, uniqueAttributeSets: Object.keys(attrs).length, names, values };
    result[`${side}AttributeSets`] = attrs;
  }
  const allAttrs = new Set([...Object.keys(result.referenceAttributeSets), ...Object.keys(result.candidateAttributeSets)]);
  result.attributeSetDifferences = [...allAttrs].filter(key => result.referenceAttributeSets[key] !== result.candidateAttributeSets[key]).map(key => ({ attributes: JSON.parse(key), referenceCount: result.referenceAttributeSets[key] ?? 0, candidateCount: result.candidateAttributeSets[key] ?? 0 }));
  delete result.referenceAttributeSets; delete result.candidateAttributeSets;
  result.geometry = compareGeometries(decoded.reference.find(l => l.name === id), decoded.candidate.find(l => l.name === id));
  report.layers.push(result);
}
fs.mkdirSync(path.dirname(output), { recursive: true }); fs.writeFileSync(output, JSON.stringify(report, null, 2) + '\n');
console.log(JSON.stringify({ output, layers: report.layers.length, referenceSchemaErrors: report.sides.reference.schemaErrors.length, candidateSchemaErrors: report.sides.candidate.schemaErrors.length, missingCandidateLayers: report.layers.filter(l => !l.candidate.features).map(l => l.id) }));
if (report.sides.candidate.schemaErrors.length) process.exitCode = 1;
