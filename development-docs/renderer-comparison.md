# Installed Node cartographic comparison renderer

Use installed Node24 with the repository's pinned TileServer GL 5.6.0 and MapLibre GL Native 6.4.1 dependencies. Its Windows addon is selected by Node ABI. The Node24 ABI is137.

## Setup and bounded qualification

From this repository in PowerShell.

```powershell
npm ci
npm rebuild @maplibre/maplibre-gl-native --foreground-scripts
npm run renderer:qualify -- --output D:/geodata/Temp/bst-rbt-planetiler/renderer-check --fonts D:/geodata/Planetiler/inputs/tileserver-gl/fonts
```

The explicit rebuild installs the matching official prebuilt addon for the installed Node. It uses the existing package version and keeps the engine version consistent across both rendered sides. A missing ABI137 addon was the cause of the earlier Node24 load failure. The repaired package fetched `node-v137-win32-x64-Release.tar.gz` from the MapLibre Native6.4.1 release. [Official release](https://github.com/maplibre/maplibre-native/releases/tag/node-v6.4.1)

Qualification invokes the normal comparison entrypoint with tiny real MVT archives, local glyphs and a sprite. It checks identical inputs, a changed point, a finite read-budget failure and missing glyph assets. It writes compact receipts and sample PNGs. Choose a fresh owned output directory for each run.

## Matched reference and candidate inputs

```powershell
npm run renderer:compare -- --spec D:/geodata/Temp/bst-rbt-planetiler/comparison/spec.json
```

The JSON spec has this shape. The reference and candidate are local read-only MBTiles outputs of the bounded upstream and Planetiler builds.

```json
{
  "reference": {"path": "D:/geodata/Temp/bst-rbt-planetiler/comparison/reference.mbtiles", "bytes": 12345, "sha256": "producer-recorded-output-sha256"},
  "candidate": {"path": "D:/geodata/Temp/bst-rbt-planetiler/comparison/candidate.mbtiles", "bytes": 12345, "sha256": "producer-recorded-output-sha256"},
  "styles": "D:/geodata/Temp/bst-rbt-planetiler/comparison/styles",
  "fonts": "D:/geodata/Planetiler/inputs/tileserver-gl/fonts",
  "themes": ["BROWN", "DARK", "GRAY", "LIGHT", "TOPO"],
  "views": [{"id": "stockholm-z11", "center": [18.0686, 59.3293], "zoom": 11, "width": 512, "height": 512, "bearing": 0, "pitch": 0}],
  "shared_sources": {},
  "output": "D:/geodata/Temp/bst-rbt-planetiler/comparison/rendered",
  "maximum_requests": 10000,
  "maximum_tile_bytes": 134217728,
  "maximum_tile_size_bytes": 16777216
}
```

Styles are read from `styles/RBT-THEME/style.json` and its adjacent sprites. Source ID `RBT` selects the reference or candidate archive. Set `style_source` when the selected upstream style uses a different source ID. Declare other style sources such as TERRAIN in `shared_sources` as identical MBTiles inputs for both sides. Use the same upstream-compatible styles, fonts and sprite assets for each pair.

The renderer overrides source URLs with its bounded local tile handler, reads TMS rows using requested XYZ coordinates and decodes gzip vector payloads. Glyph and sprite requests use supplied local assets. Unexpected request protocols fail. Requested assets are checksummed, input file identities are checked through completion, and the cumulative compressed tile-read budget is enforced. The caller binds the archives to their producer receipts. The renderer records supplied archive hashes and checks size/identity without rehashing whole archives.

Each pair produces reference, candidate and difference PNGs. `comparison.json` records views, changed-pixel diagnostics, missing tiles, requests, asset identities and renderer/Node/addon versions. Rendering failures write `comparison.failed.json` and a failing exit code. Both sides render serially in the same process and native engine. Pixelmatch uses threshold0.1 with antialiasing excluded. Review meaningful differences through feature properties, coverage and geometry, and record the result in the upgrade evidence.

## Qualification recorded on14November2026

Installed Node24.22.1 with ABI137 and native6.4.1 passed four actual rendering controls. Identical MVT inputs produced identical PNGs with zero changed pixels, the moved point produced changed pixels, and budget/missing-font cases returned errors. Actual local glyphs and sprite requests succeeded. This establishes renderer readiness for the regional ABT comparison. The actual upstream2.2 reference builds and their cartographic comparisons have their own pending run evidence.
