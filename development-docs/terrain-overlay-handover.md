# External contours and peaks: implementation and recovery handover

**25 October scope update:** Terrain remains optional. Base conversion must run without a contour archive. The preferred first deployment path is a separate TileServer GL vector source with generated styles/config in a new output folder; optional single-archive final packaging remains EXT-05. Regional composition and existing peak previews are implemented controls, not a completed separate-source deployment. Follow EXT-06 below. Read-only metadata reinspection confirms the supplied archive still declares `contours` and `peaks` at z9–13 and has the recorded byte size; this reinspection did not repeat the full SHA or whole-source QA.

23 October 2026. The user supplied `D:\geodata\Contours\contours.mbtiles`, identified its generator as `D:\GitHub\bst-rbt-vectorvector`, and authorized changes in that repository when necessary. Contour generation stays in that project; importing its finished layers is now in scope here. The original 59-layer basemap contract remains separate. Work resumed after the successful Windows restart and WSL setup.

Final circle-marker controls now cover **30 reports / 150 style comparison pairs**: Mont Blanc, Everest and Kebnekaise at z9/11/13/15, and the actual generated Stockholm candidate at z11/13/15. Every report passes declared viewport coverage and served center-tile byte checks. [Final render evidence](evidence/terrain-final-render-controls-20261023.json) records report/PNG hashes and six visually inspected images. This completes these rendering controls; source/geometry quality, rank policy and global publication remain open.

## Source identity and precision

The entire supplied file was hashed, not just sampled: **52,708,900,864 bytes**, SHA-256 `059c0d2be95e55f448d18eda4d7baea75b912ea7f0ad9ee1e6336e5f20f4d3fb`. Receipt: `test-output/user-contour-source-sha-v1.json`; hashing took 135.156 seconds. A fingerprint does not establish whole-source structural or visual acceptance.

`config/terrain-overlay-contract.json` declares two external layers at z9–13: line `contours` (`ele`, `index`, `is_ice`) and point `peaks` (`name`, optional `name_en`, `ele`, `ele_source`, `class`, `rank`; class/rank required). Both use MVT v2, extent **4096**. The reference RBT also uses extent 4096 for contours at z13; its core layers use 16384 at z13 and 4096 below. These were inspected in the same reference mountain tiles. Extent is a per-Layer field in the [official MVT schema](https://raw.githubusercontent.com/mapbox/vector-tile-spec/master/2.1/vector_tile.proto); retain each layer's grid and geometry bytes.

Preserve source attribution: Mapterhorn and OpenStreetMap contributors, in addition to the base archive's credits. The composer combines the actual metadata attribution strings. Original archives/styles/sprites/fonts/terrain are never overwritten.

The generator checkout was clean at inspected commit `189b6d3bbe05c1b8a5ffd702c85ae1411ef16de9`. Its `docs/planet-completion-20261019.md` records a same-size completed planet, 4,096 shards / 23,455,012 tiles, full payload-copy verification, SQLite integrity and 1,060 pilot positions. Its frozen producer SHA is `a63912b42ac455699a0f958abf62a1a7ab337f3424999cbe2761156bcfe455f2`; current HEAD must not be described as that historical producer. The original frozen deployment/verification receipt has not been linked to our full-file SHA. Report that verification as historical producer evidence until the linkage is established.

Read the sibling's `AGENTS.md` before editing it: use its checked JDK-25 build helper, preserve uncommitted work, and use an isolated branch/worktree for migration. No generator files were changed during this investigation. Its docs identify native z12 planet DEM overzoom at z13 and known Greenland/lowland/source differences. Those are distinct from composition defects.

## Phases and acceptance gates

### EXT-01 — identify the external source

- [x] Read metadata/schema without writing the source; compute complete file SHA.
- [x] Inspect glacier and mountain samples, fields, scalar wire types and mixed extents.
- [x] Record generator repository, inspected revision and documented historical producer.
- [ ] Locate original completed-planet receipt/runtime/input manifests and establish byte-level linkage to this supplied file. Equal size alone is insufficient.
- [ ] Retain original DEM/OSM/ice versions and redistribution attribution in the eventual final product manifest.

### EXT-02 — validate source structure and coverage

- [x] Strictly validate every selected overlay tile in the four complete regional windows below.
- [x] Check allowed layers, MVT version/extent, required fields and exact scalar types, coordinate command grammar/buffer, contour interval/index divisor and binary ice, peak class/rank/elevation source.
- [ ] Run/verify whole-source structural QA and exact tile counts with bounded memory and progress receipts. Use the sibling's `tools/verify_contours.py` as an independent semantic reference; its Python dependencies and planet runtime need a preflight. Historical payload-copy verification is narrower than a new decoded structural scan.
- [ ] Independently inspect world-edge/polar/ocean coverage, seams, glacier boundaries and lowland/negative contours. A successful regional composer is not a source-quality waiver.

### EXT-03 — compose regional output without feature re-encoding

- [x] `scripts/compose-terrain-overlay.mjs` with `scripts/lib/terrain-overlay.mjs`: read-only indexed coordinate lookups; all coordinates intersecting requested bounds, including overlay-only tiles.
- [x] Preserve complete inner Layer payloads, uint64 IDs, attributes, feature order and each extent. Replace existing reference contours only in explicit `reference-control` mode. Candidate mode rejects existing external-layer ownership.
- [x] Verify coordinate-framed per-layer SHA/count conservation after SQLite storage, plus SQLite quick-check and output SHA. Publish a development receipt after success; retain a failed receipt/partial on error.
- [x] Require a successful candidate build manifest or explicitly label reference controls. Permit legitimately absent regional core metadata layers rather than inventing empty ones.
- [x] Enforce at most 20,000 coordinates, default 1 GiB output / 64 GiB free reserve / 20 minutes; source sidecar/drift checks; source/outputs remain separate. This is intentionally a bounded-window tool.
- [ ] Add publication-grade whole-source receipts and a streaming global merge path. Existing family publication tooling still excludes contours; do not bypass that gate or pretend a window covers the planet.

### EXT-04 — display and compare independently

- [x] `scripts/prepare-terrain-comparison.mjs` preserves original contour layers, five themes and licensed assets in derived directories only; verifies composed archive against its receipt SHA.
- [x] Optional rank-filtered peak labels show name and height in metres. Font-independent circle markers are implemented after the initial glyph-marker preview did not establish a visible point marker.
- [x] Initial Mont Blanc z13 contours-only comparison and separate peaks-on/off comparison rendered all five supplied styles with complete viewport coverage and served-tile byte checks.
- [x] Render the **final circle-marker styles**, visually inspect representative images and record final results. Initial v1 renders used the superseded glyph-marker style; final reports supersede those marker controls.
- [x] Repeat z9, z11, z13 and overzoom z15 for Mont Blanc, Everest and Kebnekaise; z11/13/15 for the actual Stockholm candidate. Use fixed centers in `config/terrain-comparison-cases.json` and region-covering bounds.
- [ ] Add boundary/lowland/negative-elevation cases and independent same-elevation geometry/seam comparisons.
- [ ] Inspect peak duplicates/collision density, unnamed/elevation-less peaks and volcanoes; calibrate rank limits without hiding important summits. Keep peaks off in contour parity comparisons.

Only TOPO and DARK contain contour display layers in the original supplied styles. LIGHT/BROWN/GRAY intentionally remain without contour display; their initial contour comparison had zero changed pixels at pixelmatch's threshold. Peaks are optional additions in all five. Mont Blanc's initial z13 contour-only view changed about **26.96% TOPO / 14.24% DARK** of pixels; this is diagnostic, not an acceptance threshold or a terrain-accuracy score. Feature-count differences can reflect splitting and do not measure positional error. Use same-elevation interior-clipped bidirectional length/distance comparisons, as in the sibling's tools, to diagnose shape differences.

The final controls preserve this mountain-theme behavior. Stockholm's reference comparison includes differences in our generated core, so LIGHT/BROWN/GRAY changes there are not attributable to contours. Peak isolation always uses the same composed archive on both sides. Stockholm z15 peak-on/off has zero changed pixels at the configured threshold but different PNG hashes; do not report exact RGBA identity. Inspected Mont Blanc views show dense summit labels; Everest retains multilingual source names, and Kebnekaise displays both summits. Ranking, name preference, duplicates and elevation policy need separate acceptance.

### EXT-05 — final assembly and publication

- [ ] After core global families and source acceptance are ready, extend global ownership/proof/QA tools with an explicit terrain extension contract and per-layer precision. Preserve the existing core defaults.
- [ ] Merge once, stream with resource guards, include overlay-only keys, prove every retained layer byte/count and scan the complete resulting archive. Do not concatenate archives or merge features within same-named layers blindly.
- [ ] Verify whole output with all five styles and default/off/on peak policy; preserve provenance, coverage and credits. A final archive may support 59 core layers + contours + peaks; actual regional metadata need only declare layers that occur.

### EXT-06 — optional separate-source deployment and derived styles

- [ ] Add an explicit, configurable external-overlay option to a versioned TileServer GL preparation workflow. With the option disabled, base conversion and preview preparation must succeed when `contours.mbtiles` is missing; do not read/hash the external archive. If explicitly enabled with a missing or invalid file, report that requested overlay failure clearly.
- [ ] Register the external archive as its own vector data source. Rebind existing contour display layers to that source while retaining `source-layer: contours`, their filters, paint and zoom rules. Add `source-layer: peaks` independently; do not read peak features from the core archive or duplicate an existing contour layer. Keep raster terrain configuration separate from this vector overlay.
- [ ] Write derived styles, TileServer GL config and required asset bindings into a fresh output directory distinct from the supplied style/config/data inputs. Support a basemap output located elsewhere through explicit paths. Reject output paths that would overwrite input styles or source archives.
- [ ] Reuse the proven peak circle markers as the initial preview; refine symbols and optional name/elevation labels using each theme's contour palette, suitable halos, rank/zoom limits and collision handling. DARK/TOPO retain their existing contour visibility. Define peak colors for LIGHT/BROWN/GRAY explicitly, since those themes currently have no contour paint layers. Keep contours and peaks independently switchable, and keep peaks off during contour parity comparisons.
- [ ] Test no overlay, contours only, peaks only and both layers. Missing optional terrain must not cause broken TileServer GL sources or requests. Preserve base tile/layer bytes, source attributes and attribution; verify that all served layers bind to the intended archive.
- [ ] Repeat fixed mountain views in all five themes at z9/11/13 and overzoom z15, using the existing Mont Blanc/Everest/Kebnekaise controls. Check label density, contrast, glacier/land colors and the complete served viewport. Compare separate-source and composed previews over the same base/overlay inputs to isolate binding/style differences.
- [ ] Record commands, source identities, derived-file hashes and render/coverage reports. No data conversion is needed merely to serve the separate archive; any CPU-heavy validation, copying or optional global composition must follow the bounded parallelism and RAM gates.

This path adds manageable style/configuration work and avoids rebuilding or copying the approximately 53-GB overlay for each basemap iteration. Whole-source validation, final packaging and geometry/style acceptance remain separate work. No actual style or server configuration is changed by this documentation update.

## Reproduce the implemented windows

Run from `D:\GitHub\bst-rbt-planetiler`. Node is `.tools/node/node-v22.23.3-win-x64/node.exe`; Python is `.tools/geo/python.exe`. Use fresh output paths. The existing fingerprint receipt is checked against the configured complete-source SHA and current source path/size/mtime, then selected tiles are validated. It is explicitly not rehashed on every window run and does not claim whole-source acceptance. If the source changes, compute a new full SHA, compare/update the source contract deliberately and create a new receipt; do not edit the old receipt to conceal drift.

```powershell
& .tools/node/node-v22.23.3-win-x64/node.exe --max-old-space-size=1536 scripts/compose-terrain-overlay.mjs `
  --base test-output/candidates/stockholm-mapping-order-control.mbtiles `
  --overlay D:/geodata/Contours/contours.mbtiles `
  --source-fingerprint test-output/user-contour-source-sha-v1.json `
  --bounds 17.85,59.20,18.35,59.45 `
  --output test-output/candidates/stockholm-terrain-overlay-NEW.mbtiles
```

For mountain controls use `--mode reference-control --base test-data/tileserver-gl/data/RBT.mbtiles --minzoom 9`; bounds: Mont Blanc `6.3,45.3,7.5,46.35`, Everest `86.3,27.4,87.6,28.6`, Kebnekaise `17.9,67.6,19.2,68.2`. These isolate external changes over **reference core layers**, not our generated mountain basemap.

Current strict-QA outputs and adjacent `.overlay.json` receipts:

| Archive under `test-output/candidates/` | Tiles | Selected overlay tiles | Purpose |
|---|---:|---:|---|
| `stockholm-terrain-overlay-v3.mbtiles` | 220 | 209 | Actual generated Stockholm core + external layers |
| `mont-blanc-terrain-reference-control-v2.mbtiles` | 1,397 | 1,397 | Reference core control |
| `everest-terrain-reference-control-v1.mbtiles` | 1,349 | 1,349 | Reference core control |
| `kebnekaise-terrain-reference-control-v1.mbtiles` | 1,546 | 1,542 | Reference core control; includes 231 overlay-only keys after removing old contours |

Stockholm output is 19,791,872 bytes, SHA `18c0b0c0285d70352b535fc6d023941d38116a9d427aaf063770064bd6272640`. It declares 51 existing regional core layers + the two external layers; eight core layers legitimately did not occur in the base metadata. This does not change the 59-layer supported contract or establish its global completion.

```powershell
& .tools/node/node-v22.23.3-win-x64/node.exe scripts/prepare-terrain-comparison.mjs `
  --candidate test-output/candidates/mont-blanc-terrain-reference-control-v2.mbtiles `
  --peaks off --output test-output/comparisons/terrain-contours-NEW
```

For peak isolation, pass the same composed archive as both `--reference` and `--candidate`, with `--peaks on`. Start the intended derived sides through `Start-ComparisonServer.ps1` on free ports, using process-scoped PowerShell execution policy if required. Render with `scripts/render-compare.mjs --cases config/terrain-comparison-cases.json --case mont-blanc --zoom 13 --manifest <prepared>/manifest.json --reference-url <URL> --candidate-url <URL> --output <fresh directory>`. Inspect PNGs, reports, coverage and server logs. Stop only servers whose recorded identity matches through `Stop-ComparisonServer.ps1`.

## Saved state at the restart request

All **39 Node tests pass** after the final code changes. Java was unchanged by this extension; no new Java/Python suite pass is claimed for this change. The original core contract and credits were not changed by this extension. No global composition was launched. The four strict regional composers are terminal; final circle-marker comparison directories `terrain-contours-mont-blanc-v2` / `terrain-peaks-mont-blanc-v2` are prepared but their candidate servers/renders are pending. Earlier v1 PNGs remain diagnostic evidence. The user then requested pausing and restarting Windows; complete WSL setup before resuming experiments or global jobs. See the restart checkpoint and building pin-reconciliation requirement.

## State after continuation

The restart completed and WSL now runs original Imposm controls. The final Mont Blanc servers were restarted on ports 8083 (original reference), 8084 (reference core plus external contours, peaks off) and 8085 (same composed archive, peaks on); verify their `server-run.json` process identities before use or stopping. Additional Everest/Kebnekaise/Stockholm servers used ports 8086/8087 and were stopped through the identity-checked helper after all renders completed. No global composition was launched. Historical paused evidence remains unchanged; the new final-render evidence supersedes its pending-render status only. Full-source proof linkage and global gates remain open.
