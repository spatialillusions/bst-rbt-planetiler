import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createHash } from 'node:crypto';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const readJson = p => JSON.parse(fs.readFileSync(p, 'utf8').replace(/^\uFEFF/, ''));

export function createContract(schemaRoot = path.join(root, 'vendor/rbt-schema')) {
  const provenance = readJson(path.join(root, 'vendor/rbt-schema-provenance.json'));
  const sqlFiles = fs.readdirSync(path.join(schemaRoot, 'carto_sql')).filter(f => f.endsWith('.sql'));
  const definitions = new Map();
  for (const file of sqlFiles) {
    const sql = fs.readFileSync(path.join(schemaRoot, 'carto_sql', file), 'utf8');
    for (const match of sql.matchAll(/CREATE\s+MATERIALIZED\s+VIEW\s+export\.(\w+)/gi)) definitions.set(match[1], file);
  }
  const layers = fs.readdirSync(path.join(schemaRoot, 'export')).filter(f => f.endsWith('.json')).map(file => {
    const config = readJson(path.join(schemaRoot, 'export', file));
    if (!definitions.has(config.layer_id)) throw new Error(`No SQL definition for ${config.layer_id}`);
    return {
      id: config.layer_id,
      geometry: config.geometry_type,
      minzoom: config.tippecanoe_options.minimum_zoom,
      maxzoom: config.tippecanoe_options.maximum_zoom,
      attributes: config.attributes.map(({ name, type, description }) => ({ name, type, description })),
      zoomFilter: config.tippecanoe_options.filter?.['*'] ?? null,
      tileFlags: config.tippecanoe_options.additional_flags ?? '',
      upstream: { export: `export/${file}`, sql: `carto_sql/${definitions.get(config.layer_id)}` },
    };
  });
  layers.push({
    id: 'building_polygon', geometry: 'polygon', minzoom: 11, maxzoom: 13,
    attributes: [
      { name: 'area', type: 'int' }, { name: 'subtype', type: 'string' }, { name: 'class', type: 'string' },
      { name: 'has_parts', type: 'bool' }, { name: 'height', type: 'int' },
    ],
    sourceEligibility: { minimumGroundAreaM2: 1 },
    zoomFilter: ['any', ['all', ['>=', '$zoom', 11], ['>=', 'area', 40000]], ['all', ['>=', '$zoom', 12], ['>=', 'area', 6400]], ['>=', '$zoom', 13]],
    upstream: { prepare: 'scripts/overture/shard.sh', tile: 'scripts/overture/tile.sh' },
  });
  layers.sort((a, b) => a.id.localeCompare(b.id));
  if (layers.length !== 63 || new Set(layers.map(l => l.id)).size !== 63) throw new Error('Expected 63 unique non-contour layers');
  return {
    formatVersion: 2, schemaVersion: "2.1.0", abtVersion: "2.2.0", upstreamCommit: provenance.commit, excludedLayers: ['contours'],
    tileFormat: 'mvt', archive: 'mbtiles', projection: 'EPSG:3857', minzoom: 0, maxzoom: 13,
    precision: { observedReferenceExtent: Object.fromEntries(Array.from({ length: 14 }, (_, z) => [String(z), z === 13 ? 16384 : 4096])), sampleCount: 51 },
    layers,
  };
}

export function verifyVendoredSchema() {
  const provenance = readJson(path.join(root, 'vendor/rbt-schema-provenance.json'));
  for (const file of provenance.files) {
    const actual = createHash('sha256').update(fs.readFileSync(path.join(root, 'vendor/rbt-schema', file.path))).digest('hex');
    if (actual !== file.sha256) throw new Error(`Vendored source checksum mismatch: ${file.path}`);
  }
  return provenance.files.length;
}

export function createRunwaySurfaces() {
  const sql = fs.readFileSync(path.join(root, 'vendor/rbt-schema/carto_sql/021_aeroway.sql'), 'utf8');
  const catalogSection = sql.slice(0, sql.indexOf('-- aeroway.aerodrome_polygon'));
  const patterns = [], exact = [], seen = new Set();
  for (const match of catalogSection.matchAll(/\(\s*'((?:''|[^'])*)'\s*,\s*'((?:''|[^'])*)'(?:\s*,\s*(TRUE|FALSE))?\s*\)/g)) {
    const original = match[1].replaceAll("''", "'"), code = match[2].replaceAll("''", "'");
    if (seen.has(original)) continue;
    seen.add(original); (match[3] === 'TRUE' ? patterns : exact).push({ original, code });
  }
  if (patterns.length !== 3 || exact.length < 200) throw new Error('Runway surface SQL extraction failed');
  return { upstreamCommit: readJson(path.join(root, 'vendor/rbt-schema-provenance.json')).commit,
    sqlSha256: createHash('sha256').update(fs.readFileSync(path.join(root, 'vendor/rbt-schema/carto_sql/021_aeroway.sql'))).digest('hex'), patterns, exact };
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const count = verifyVendoredSchema();
  const contract = createContract();
  const target = path.join(root, 'config/layer-contract.json');
  const generated = JSON.stringify(contract, null, 2) + '\n';
  if (process.argv.includes('--check')) {
    if (fs.readFileSync(target, 'utf8') !== generated) throw new Error('Layer contract is stale; regenerate and review');
  } else fs.writeFileSync(target, generated);
  const surfaceTarget = path.join(root, 'config/runway-surfaces.json');
  const surfaces = JSON.stringify(createRunwaySurfaces(), null, 2) + '\n';
  if (process.argv.includes('--check')) {
    if (fs.readFileSync(surfaceTarget, 'utf8') !== surfaces) throw new Error('Runway surface catalog is stale');
  } else fs.writeFileSync(surfaceTarget, surfaces);
  console.log(JSON.stringify({ verifiedSourceFiles: count, layers: contract.layers.length, target }));
}
