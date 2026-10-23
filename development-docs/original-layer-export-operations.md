# Original per-layer export and polygon renderer controls

23 October, neighbourhood comparison verified: [new phased operations](neighborhood-landcover-native-operations.md) matches **all 1,312 original land-cover features and complete per-layer sequences in 29 tiles** with the explicit experimental combination. The two genuine native worker runs differ in one polygon sequence; regression requires one whole native execution, never mixed per-tile baselines. Adjacent coalescing, preserved uncut point keys/grid and GEOS hole ordering close the expanded sample differences. Checks pass **191 Java / 61 Python / 39 Node**; all **1,961 ordinary regional tile blobs / 207,190 features** remain unchanged. Twenty five-style pairs retain small texture differences (worst TOPO 532/262,144 threshold pixels); full context, visual acceptance, managed signatures, aggregate resources and global gates remain open. [Evidence](evidence/neighborhood-landcover-native-20261023.json).

**Final 23 October import/order update:** [RLC-08 and visual controls](real-landcover-native-operations.md) now match **all 97 real native feature instances and per-layer sequence in all 27 tiles** with the complete optional GEOS combination. Original integer winding/extreme-vertex ring rotation and once-per-emitted-feature import indexing are independently covered by 203 original C++ cases. The Java suite passes 185 tests; all default regional tile bytes remain unchanged. Five-style controls retain smaller final geometry-command effects on textured fills, so full EXP-09/10 and global acceptance remain open. [Evidence](evidence/polygon-import-sequence-20261023.json).

**Later 23 October update:** [named real native operations](real-landcover-native-operations.md) extends EXP-07/08 to seven complete actual relations, named labels, holes, multipart geometry and original selected-layer bundling/metadata. All **97 rendered native feature instances / 27 tiles** now match geometrically with the full optional combination; five polygon sequences remain different. Native one/two-worker compressed tiles and bundle conservation pass. Final suite: **183 Java / 59 Python / 39 Node**, including 880 independent native component expectations. Default regional tile bytes remain unchanged. The tiny-only results below remain historical independent evidence; complete EXP-07/08 context coverage and EXP-09/10 adoption/resource gates stay open.

23 October 2026. The first bounded case now runs through original ABT mapping generation, original Imposm import, unchanged schema/land-cover SQL, original OGR FlatGeobuf export and the original per-layer Tippecanoe exporter. The focused Planetiler pilot matches every decoded feature in all **five original tiles**, including IDs, exact attribute values, canonical paths and feature sequence. This is a tiny polygon-layer oracle; broader layers, named labels, regional context, bundling and global parity remain open.

## Phases and status

- [x] EXP-01: build the complete pinned Tippecanoe/tile-join/decode binaries, run original native unit tests and verify GDAL's PostgreSQL/FlatGeobuf support. Retain compiler/packages, binary hashes and all linked-library identities.
- [x] EXP-02: execute original `TileLayer.from_file`, `export_layer` and `RunReporter` against the exact frozen raw PBF and original SQL views in a fresh private case. Preserve generated commands and original staged-file publication behavior.
- [x] EXP-03: repeat the native import/SQL/export with one/two workers. All five compressed native tile blobs are identical. Both private databases stop successfully.
- [x] EXP-04: reject tool/library drift, missing SQL prerequisites and invalid layer selection before creating a private case/database. Recheck import-only and SQL-only compatibility independently.
- [x] EXP-05: retain native exported paths as an independent fixture. Add default-off polygon grid and land-cover reduction pilots with native maximum-zoom and complete tiny-archive regressions. All **176 Java tests pass**.
- [x] EXP-06: compare off/grid/combined builds from the same frozen artifact; require full archive QA. Preserve ordinary Stockholm/Tokyo outputs byte for byte, including feature sequence.
- [ ] EXP-07: named same-tile features, holes, multipart geometry, boundary crossings and both nonempty original layers are verified on the real fixture. Nested/near-gap/large cases and regional parent context remain open in RLC-08/09.
- [ ] EXP-08: original selected-layer tile-join bundling, metadata/source credits and one/two-worker conservation are verified. Matched regional auxiliary-source manifests and other families remain open.
- [ ] EXP-09: validate polygon ordering/accumulation/coalescing, projection boundaries, negative coordinates, dateline/poles and large geometries against broader native output. Make an explicit adoption decision; bind all selected options to managed-family signatures/proofs before a fresh global family run.
- [ ] EXP-10: measure original and candidate end-to-end time, aggregate process memory and I/O on equivalent controlled inputs/resources. Tiny execution times do not establish planet speed or hardware savings.

## Native tools and source identity

`config/abt-export-tools.json` pins felt/tippecanoe commit `4f2621186acfec33b63ddf636f665623c0fef2dd`, version **v2.82.0**. This is the same source revision already used by the independent C++ tiny-polygon kernel oracle. The original ABT setup defaults to a moving Tippecanoe branch; the exact executable that produced supplied `RBT.mbtiles` remains unidentified. This controlled native build must not be described as that historical producer.

The installed Linux GDAL is **3.12.2**, satisfying ABT's >=3.9.2 requirement. Its resolved package versions and executable/library hashes are recorded; a future package update requires a fresh runtime identity, rather than overriding a failed pin. The complete original C++ unit suite passes **10,946 assertions / 19 cases**. Java's 176-test suite includes independent native path expectations, world32/final-grid signed rounding, caller immutability, invalid-coordinate rejection and layer/zoom gating. Earlier development failures remain in their original logs; only final successful artifacts are used below.

Build reproducibly by source/recorded dependencies into a fresh Linux ext4 directory, without installing these executables globally:

```powershell
# If absent, install only the required Linux packages first.
wsl -d Ubuntu -u root --exec env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends gdal-bin libsqlite3-dev
wsl -d Ubuntu --exec bash /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/build-export-oracle.sh `
  /mnt/d/GitHub/bst-rbt-planetiler /home/blackmoon/rbt-export-oracle-NEW
```

The builder checks the existing kernel source revision, fresh/ext4 destination, 20 GiB free reserve and original tracked-source cleanliness. Compilation uses two jobs, a 4 GiB virtual-address limit per compiler process and a 20-minute timeout; native unit tests have a two-minute timeout. These settings are not an aggregate measured native-RAM guarantee. Debug/build paths and dependency/compiler changes may change executable hashes; compare newly recorded identities and generated tile output rather than assuming cross-directory binary identity.

## Execute the complete tiny polygon-layer case

```powershell
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-imposm-oracle.py `
  --runtime /home/blackmoon/rbt-oracle-reproduce-v1/runtime `
  --staged /home/blackmoon/rbt-oracle/cases/landcover-duplicate-edges-v1 `
  --work-directory /home/blackmoon/rbt-oracle/runs/FRESH_EXPORT_CASE `
  --workers 2 --cartographic-sql landcover `
  --export-runtime /home/blackmoon/rbt-export-oracle-NEW `
  --export-layers landcover_polygon
```

The adapter `scripts/wsl/export-landcover-oracle.py` calls the unchanged original per-layer exporter in an owned child process. It does not replace SQL, tool flags, attributes, geometry or partial-file behavior. It selects explicit definitions from the original checkout. The unnamed fixture has no label rows, so this command deliberately selects only its nonempty polygon layer; EXP-07 must cover both layers with named source data. The entire ABT orchestrator and tile-join are not executed by this command.

The original `PGConfig` URI builder receives a percent-encoded private Unix-socket host; libpq parsing verifies it resolves to the intended socket. Its keyword `conn_str` is not used with that encoded host. Supervisory SQL uses explicit private connection arguments. The original export functions inherit that socket and the pinned runtime PATH; Tippecanoe gets the selected worker count through `TIPPECANOE_MAX_THREADS`. No system PostgreSQL cluster or WSL setting is changed.

The supervising runner retains its 256 KiB SQL-case input cap, ten-minute wall-clock limit, 2 GiB whole-case work cap, 10 GiB free reserve and private-cluster cleanup checks. It validates executable and linked-library hashes before/after execution, original export definitions and source cleanliness, and rejects an absent/mismatched export prerequisite before database creation. The successful output includes `export/execution.json`, original `export/summary.json`, original logs, `.fgb` and `.mbtiles` plus the enclosing source/import/SQL receipt.

## Renderer findings and exact controls

The first comparison found two independent differences after matching raw import and SQL geometry:

1. Original Tippecanoe quantizes projected coordinates to integer world32 coordinates before clipping/final tile rounding. Its signed half ties round away from zero. Our previous path rounded continuous coordinates directly with JTS's different negative-half behavior. This changed a few maximum-zoom vertices by one MVT unit.
2. One lower-zoom buffered sliver survived our ordinary path while the original tiny-polygon accumulator removed it. This produced an extra candidate tile even though all original source rows were present.

`--polygon-grid=tippecanoe` enables `TippecanoePolygonGrid`: a copied world32 source grid followed by signed final tile rounding before JTS repair. Default remains `planetiler`. It changes polygon rendering only, preserving source geometry used for SQL-equivalent area/simplification logic. `--tiny-polygon-reduction=landcover` uses the existing independently tested reduction kernel at z4–12; it requires the Tippecanoe grid. z13 retains maximum detail. The shared renderer still has its historical `CemeteryTinyPolygons` class name; the old cemetery mode remains separately gated. Land-cover reduction runs before simplification/final grid and coalescing.

| Same-artifact tiny control | Candidate features | Exact matching original features | Extra original / candidate | Result |
|---|---:|---:|---:|---|
| Ordinary grid, reduction off | 6 | 3 / 5 | 2 / 3 | Diagnostic mismatch |
| Tippecanoe grid, reduction off | 6 | 5 / 5 | 0 / 1 | Grid fixed; buffered sliver remains |
| Tippecanoe grid + land-cover reduction | 5 | 5 / 5 | 0 / 0 | Complete decoded-feature/sequence equality |

All candidates and the original five-tile archive pass full Java archive QA with zero schema/geometry errors. Every candidate has zero processing/SDK/source/partial-ring losses. The combined archive has no missing/extra tiles. **Compressed blobs are not byte-identical to the native exporter**: encoding dictionary order, compression and equivalent ring starts can differ. The comparator retains every vertex but canonicalizes ring start/direction and multipart order; it does not simplify, union or forgive missing paths. This proves this exact fixture's decoded equivalence, not global parity or arbitrary rendering collision equivalence.

Default Stockholm/Tokyo controls preserve all **1,843 / 118 compressed tile blobs**, **178,387 / 28,803 features** and sequence against the preceding focused baseline. This establishes that new pilots remain gated; it is not a regional original-pipeline comparison or an adoption decision. Source ordering for the original Hilbert serializer, shared tiny-area accumulation, complex coalescing and topology repair still need EXP-07/09.

The frozen tested Java artifact is SHA-256 `48bf8d127910a49a0f1c558b91b65aae4728402fc877bd840e2aac37e3854670`. Evidence hashes are recorded in `test-output/abt-oracle/original-export-controls-v1/` and [versioned evidence](evidence/original-layer-export-20261023.json). Reproduce each mode with fresh outputs, the unchanged raw PBF and `--tag-compatibility=upstream --multipolygon-segments=imposm-duplicates`, z4–13. Run `ValidateArchive` on both sides and `scripts/compare-generated-archives.mjs --require-sequence` over every tile. For regression-only regional controls, use their recorded exact PBFs/bounds and require every compressed blob to remain identical.

The global building manager keeps its separate original frozen profile and resource settings. No new global land-cover run was launched. Before a fresh attempt, complete the existing source/geometry/context/capacity acceptance work and use fresh work/output paths.
