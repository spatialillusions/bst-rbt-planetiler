# Named real land-cover: original pipeline comparison and handover

23 October, neighbourhood comparison verified: [new phased operations](neighborhood-landcover-native-operations.md) matches **all 1,312 original land-cover features and complete per-layer sequences in 29 tiles** with the explicit experimental combination. The two genuine native worker runs differ in one polygon sequence; regression requires one whole native execution, never mixed per-tile baselines. Adjacent coalescing, preserved uncut point keys/grid and GEOS hole ordering close the expanded sample differences. Checks pass **191 Java / 61 Python / 39 Node**; all **1,961 ordinary regional tile blobs / 207,190 features** remain unchanged. Twenty five-style pairs retain small texture differences (worst TOPO 532/262,144 threshold pixels); full context, visual acceptance, managed signatures, aggregate resources and global gates remain open. [Evidence](evidence/neighborhood-landcover-native-20261023.json).

23 October 2026, 17:33 UTC. This extends the tiny duplicate-edge control to seven complete, named Stockholm relations, their member ways and nodes. The optional GEOS converter combination now matches **all 57 polygon and 40 label feature instances**, including exact attributes, IDs, canonical geometry **and feature sequence in all 27 tiles** of the original selected-layer bundle. The five earlier ordering differences are resolved. Five-style controls identify smaller remaining differences from equivalent final geometry-command encoding. This is a bounded, same-source development result; the options remain experimental and full basemap/global acceptance is open.

Read the [current checkpoint](current-checkpoint.md) and [original export operations](original-layer-export-operations.md) first. Earlier tiny-only results remain useful independent regressions. [Initial real-case evidence](evidence/real-landcover-native-20261023.json) and [final import/order/visual evidence](evidence/polygon-import-sequence-20261023.json) identify artifacts, source, controls and remaining gates. The final artifact is SHA-256 `c976e16755396ba904137791ddf06ce1d9db51e9d19829799cb3a2bd6d37b884`; all **185 Java tests** pass.

## Work packages and acceptance

| ID | State | Junior developer task and verification |
|---|---|---|
| RLC-01 | Complete | Freeze complete real raw OSM graphs, including names, English name, holes and multipart forests. Check recursive references, provenance and exact source SHA. |
| RLC-02 | Complete for selected layers | Execute original mapping generation, Imposm import, unchanged land-cover SQL, OGR/Tippecanoe exports and original tile-join/metadata writer. Both layers must be nonempty; retain receipts and verify private database shutdown. |
| RLC-03 | Complete | Repeat with one/two workers. Require equal SQL rows/source cascades and all 27 compressed native tile blobs. Verify bundle conserves all per-layer geometry, fields, IDs and sequence. |
| RLC-04 | Complete on retained controls | Replace the mismatching source VW algorithm behind a new optional mode; retain 405 original PostGIS mathematical cases and 25 original real cascade steps. All 430 raw simplifications must match. |
| RLC-05 | Complete on retained controls | Use actual GEOS MakeValid only for invalid cascade results, in one bounded persistent worker. Verify native repaired results, request identity, cleanup and multi-input rejection. |
| RLC-06 | Complete on retained controls | Port protected tile crossings/integer DP and exact grid cleanup. Require all 450 independent original C++ kernel expectations and caller immutability. |
| RLC-07 | Complete geometrically | Both JTS and GEOS union combinations now match all 97 original feature instances. Full QA passes with no extra/missing tiles/features. Only the GEOS combination also matches every feature sequence. |
| RLC-08 | Complete for retained fixture | Port original integer winding, extreme-vertex ring rotation and uncut Hilbert indexing. Require all 203 independent original import cases and all 97 original feature sequences, without weakening the comparator. Keys are calculated once before rendering. |
| RLC-09 | Open | Extend matched-source cases to nested relations, near gaps, polar/dateline edges, adjacent same-class polygons, serializer ties/shared tiny-area accumulation and large/oversized geometries. Include full regional parent context and identical auxiliary sources. |
| RLC-10 | Open, first controls executed | All five styles are compared at two viewports and z13/z15. Address remaining final geometry-command/ring-order effects on textured fills; the current worst threshold difference is 539 of 262,144 pixels. Native repeat/causal controls and strict RGBA metrics are retained below. |
| RLC-11 | Open | Make an explicit default-adoption decision after broader controls. Forward every selected mode through managed-family arguments and signatures, pin source/worker/runtime identities and test rejection of signature drift. |
| RLC-12 | Open | Measure equivalent original/candidate wall time, aggregate memory, scratch and I/O, then run a fresh guarded global land-cover family. Resolve the 52 individual upstream-rejected source reviews and whole-family capacity before publication. |

## Frozen input

`config/abt-landcover-real-fixtures.json` selects `landcover-real-named`. Its raw fixture is `src/test/resources/fixtures/landcover-real-named.osm.pbf`: **12,445 bytes**, SHA-256 `54c547bb59ba70fae8eb57b7e7938452f6f388f7a51bad7c43f50206eb41965f`, **861 nodes, 15 ways, seven relations**, 876 way-node references and zero missing references. Tags/coordinates/roles are unchanged; tagged member ways remain eligible independent objects. The adjacent `.metadata.json` retains parent/extraction audits, roles/tags and OpenStreetMap/ODbL attribution.

The staging manifest deliberately retains the existing raw relation-assembly contract and its unresolved-oracle expectation. Actual SQL/export/bundle execution and results are asserted separately in the execution receipts and versioned evidence. Do not infer downstream acceptance from the staging contract's scope field.

| Relation | Name | Relevant coverage |
|---|---|---|
| 3389063 | Nytorps gärde | Meadow, inner hole, buffered tile crossings |
| 5487332 | Höglandsparken | Forest, two outer parts |
| 5925720 | Långsjöns naturreservat | Forest, inner hole, invalid lower-zoom simplification |
| 7005443 | Kyrkparken | Forest, mixed leaf attributes |
| 7681235 | Långsjöbranten | Forest, two outer parts |
| 7760872 | Kvarnbacken | Wood, deciduous cycle, inner hole |
| 19816124 | Pipers park | Wood, inner hole and English name `Piper's Park` |

Original Imposm imports **ten land-cover rows**: seven relations plus three tagged member ways. Original SQL emits **43 polygon rows and seven label rows**; clipping/buffering produces 57/40 rendered feature instances. Counts at these different stages must not be conflated. The isolated fixture does not supply surrounding regional context or auxiliary layers.

## Reproduce the native oracle

Use the previously verified WSL runtimes and a **fresh** case name. If provisioning another machine, follow the native import/export build instructions first; do not rewrite an existing runtime receipt after a dependency update.

```powershell
# If absent, stage into fresh Windows/Linux directories, then verify exact bytes.
python scripts/stage-abt-oracle.py --manifest config/abt-landcover-real-fixtures.json `
  --case landcover-real-named `
  --output-directory test-output/abt-oracle/staging/FRESH_REAL_STAGE
wsl -d Ubuntu --exec cp -a `
  /mnt/d/GitHub/bst-rbt-planetiler/test-output/abt-oracle/staging/FRESH_REAL_STAGE `
  /home/blackmoon/rbt-oracle/cases/FRESH_REAL_STAGE
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/stage-abt-oracle.py `
  --manifest /mnt/d/GitHub/bst-rbt-planetiler/config/abt-landcover-real-fixtures.json `
  --case landcover-real-named `
  --verify-staged /home/blackmoon/rbt-oracle/cases/FRESH_REAL_STAGE

# Already verified on this machine: landcover-real-named-lf-v2.
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-imposm-oracle.py `
  --runtime /home/blackmoon/rbt-oracle-reproduce-v1/runtime `
  --manifest /mnt/d/GitHub/bst-rbt-planetiler/config/abt-landcover-real-fixtures.json `
  --case landcover-real-named `
  --staged /home/blackmoon/rbt-oracle/cases/landcover-real-named-lf-v2 `
  --work-directory /home/blackmoon/rbt-oracle/runs/FRESH_REAL_CASE `
  --workers 2 --cartographic-sql landcover `
  --export-runtime /home/blackmoon/rbt-export-oracle-v1 `
  --bundle --capture-landcover-cascade
```

This executes unchanged original ABT selected-layer functions, including `Bundler`, `_load_metadata` and `export_bundled`. It does not execute the full orchestrator or auxiliary ingestion. The supervisor uses a private Unix socket/database, verifies source/tools/libraries before/after, enforces its existing tiny-case budgets and confirms the private cluster stopped. It does not stop the system PostgreSQL cluster or reconfigure WSL.

`--bundle` requires a verified export runtime, which itself requires actual land-cover SQL. `--capture-landcover-cascade` also requires SQL. Both missing-prerequisite controls reject before creating a private case. The read-only cascade component uses original preprocessed rows; it supplies unjoined source expectations alongside, rather than replacing, the actual original SQL/export result.

The original bundler conserves all selected per-layer feature sequences and removes its original build-only metadata fields. Its metadata/credits are loaded unchanged from the full original metadata source; that does not mean every credited source was ingested in this OSM-only case. One/two-worker runs have identical compressed tiles, SQL results and component cascades. Archive hashes differ because metadata includes the actual production timestamp; the only repeated bundle metadata difference is `production_date`.

## Converter changes and commands

`--landcover-simplifier=postgis` selects independently implemented two-dimensional effective-area ranking, run in projected metres through the complete source cascade. It preserves native minimum ring slots, monotonic effective areas, ties and collapsed-hole handling. Closed ways are normalized before the cascade, as Imposm does. `DeferredLandcover.addMetres` avoids repeated world/metre round trips. Valid geometry stays in Java; invalid results use the pinned worker's actual GEOS MakeValid. The existing default `jts` and optional JTS-equivalent `heap` modes are unchanged.

The MakeValid worker reuses the framed native union protocol with an explicit operation handshake: exactly one input, 64 MiB request/output cap, two-million-coordinate source cap, **2 GiB hard worker memory** and 120-second call timeout. Failed identity/budget/geometry checks reject, with no silent kernel fallback. Source repair and whole-group union can use separate workers; their limits are not an aggregate memory measurement. Both source-repair calls in this fixture finish cleanly, with approximately 13 MiB observed worker committed memory. Native PostGIS SQL has its original work-memory settings; no hard aggregate native-memory comparison is claimed.

`--polygon-grid=tippecanoe` and land-cover reduction now also retain integer world32 clipped intersections, protected tile-edge crossings and native integer DP behavior. Exact between-neighbour collinear vertices are removed after final grid rounding. The port retains the original BSD notice; the independent source VW implementation does not copy PostGIS code. `TippecanoePolygonImport` additionally reproduces the original integer winding and two-pass extreme-vertex ring rotation before the uncut Hilbert hash, including duplicated closure. The profile calculates the key once per emitted source feature instead of repeating a full-geometry traversal for each clipped tile. The same import preparation precedes rendering. Source SQL/cascade geometry is unchanged by this renderer preparation.

```powershell
$env:RBT_HEAP = '2g'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Measure-Rbt.ps1 `
  -RunId FRESH_REAL_CONVERTER `
  --layers=landcover_polygon,landcover_label `
  --osm-path=src/test/resources/fixtures/landcover-real-named.osm.pbf `
  --output=test-output/candidates/FRESH_REAL_CONVERTER.mbtiles `
  --bounds=world --minzoom=4 --maxzoom=13 --threads=4 `
  --tag-compatibility=upstream --multipolygon-segments=imposm `
  --landcover-simplifier=postgis --landcover-union=geos `
  --polygon-grid=tippecanoe --tiny-polygon-reduction=landcover

# Use the pinned toolchain via Use-Toolchain.ps1 first.
java -Xmx2g --enable-native-access=ALL-UNNAMED `
  -cp 'target/planetiler-rbt-0.1.0-SNAPSHOT.jar;.tools/planetiler/planetiler-d88cf89.jar' `
  org.releasablebasemaptiles.rbt.ValidateArchive `
  test-output/candidates/FRESH_REAL_CONVERTER.mbtiles test-output/FRESH_REAL_QA.json
node scripts/compare-generated-archives.mjs `
  --reference test-output/abt-oracle/real-landcover-controls-v1/original-landcover.mbtiles `
  --candidate test-output/candidates/FRESH_REAL_CONVERTER.mbtiles `
  --require-sequence --output test-output/FRESH_REAL_COMPARISON.json
```

The last command now **exits 0** for the complete GEOS combination and must report all 97 matching features and sequences, zero missing/extra tiles and zero schema errors. Keep `--require-sequence`. JTS union also matches every geometry/attribute but still exits 1 because two polygon tile sequences differ. The comparator canonicalizes ring start/direction and multipart order while retaining every vertex, field and ID; compressed candidate/native bytes need not match. This scope does not prove identical final geometry command streams or visual acceptance.

The sidecar must show zero processing failures, SDK geometry failures, diagnosed source losses and partial-ring omissions. Verify the recorded artifact SHA and native worker receipt, not just the existence of an MBTiles file. All new modes remain off by default; the broad Imposm assembly mode also remains unadopted.

## Durable tests and next implementation steps

`EffectiveAreaSimplifierTest` reads 430 native PostGIS expectations, checks immutability/SRID and verifies invalid native repairs through the bounded worker. `TippecanoePolygonSimplifierTest` reads 450 unchanged original C++ boundary/DP expectations plus grid-cleanup checks. `TippecanoePolygonImportTest` adds 203 original C++ import/unsigned-Hilbert expectations, including winding, ring-start permutations, holes, multipart input, symmetry, empty/collapsed rings and wrapped integer coordinates. `RealLandcoverExportTest` generates the real raw PBF and now checks the complete native bundle's **97-feature sequence per layer**, plus full archive QA. The existing tiny original-export tests remain separate. All 185 Java tests pass with zero skips.

Regenerate the C++ expectations using a fresh Linux directory:

```powershell
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/capture-polygon-simplification-oracle.py `
  --runtime /home/blackmoon/rbt-export-oracle-v1 `
  --output-directory /home/blackmoon/rbt-oracle/FRESH_POLYGON_KERNEL
```

The script verifies exact original source hashes and revision, compiles unchanged extracted functions with the original license, and records source/extraction/compiler/binary identities. Seed 90247 produces 450 independent cases over z4–12 and both windings. Compilation has a 60-second/two-GiB virtual-address limit; kernel execution has a 30-second timeout. Fixture refresh must be reviewed against native source identity and full real-tile controls.

Regenerate the separate import oracle in a fresh directory:

```powershell
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/capture-polygon-import-oracle.py `
  --runtime /home/blackmoon/rbt-export-oracle-v1 `
  --output-directory /home/blackmoon/rbt-oracle/FRESH_POLYGON_IMPORT
```

This verifies original `clip.cpp`, `geometry.hpp`, `projection.cpp` and `serial.cpp` source identities, extracts the unchanged winding/rotation/area/Hilbert functions, compiles with the retained BSD license and captures 203 cases with seed 14793. It retains the existing 60-second/two-GiB compile and 30-second execution bounds. The actual native compiler/source/binary identities are inside `tippecanoe-polygon-import.json.gz`; these expectations are not generated by Java.

For RLC-09, retain original **uncut** world32 sequences and native ring rotation before the serializer hash. The repeated closing vertex affects the hash. Continue testing equal-key ties and shared tiny-area accumulation on broader actual data. A sort on final clipped centroids or attributes is not equivalent.

## Five-style visual controls and remaining encoding work

The final comparison uses unchanged original expressions for `landcover_polygon`/`landcover_label` and original style layers without `source-layer`. Other vector families are filtered from both derived styles; supplied originals remain unchanged. Source/derived style hashes, every removed layer, archive identities, served center-tile bytes and viewport coverage are retained in `test-output/comparisons/real-native-landcover-sequence-v3/`. Two 512×512 viewports (Kyrkparken and Nytorps gärde) at style z13/z15 produce **20 original/candidate pairs**. Representative original/candidate/difference TOPO images were inspected.

The reusable `scripts/prepare-landcover-comparison.mjs` requires the actual successful original bundle execution receipt, verifies its archive digest/private-cluster shutdown, verifies successful candidate status and requires the exact same frozen raw input SHA. Mismatched source and native-archive negative controls reject before creating any comparison output. Current bounded limits are 16 MiB raw input, 512 MiB per selected-case archive and 8 MiB receipt. Use the original case's copied Windows-accessible `.mbtiles` and `execution.json`; their hashes must match the actual WSL run. A changed dependency/source needs a fresh oracle execution, not an edited successful receipt.

```powershell
. ./scripts/Use-Toolchain.ps1
node scripts/prepare-landcover-comparison.mjs `
  --native test-output/abt-oracle/real-landcover-final-v1/original-landcover.mbtiles `
  --native-execution test-output/abt-oracle/real-landcover-controls-v1/native-final-two-execution.json `
  --candidate test-output/candidates/real-postgis-geos-v5.mbtiles `
  --output test-output/comparisons/FRESH_VISUAL_DIRECTORY

try {
  ./scripts/Start-ComparisonServer.ps1 -Side reference -Port 8086 -Directory test-output/comparisons/FRESH_VISUAL_DIRECTORY
  ./scripts/Start-ComparisonServer.ps1 -Side candidate -Port 8087 -Directory test-output/comparisons/FRESH_VISUAL_DIRECTORY
  foreach ($rbtCase in @('kyrkparken','nytorps')) {
    foreach ($rbtZoom in @(13,15)) {
      node scripts/render-compare.mjs --cases config/landcover-native-comparison-cases.json `
        --case $rbtCase --zoom $rbtZoom `
        --manifest test-output/comparisons/FRESH_VISUAL_DIRECTORY/manifest.json `
        --reference-url http://127.0.0.1:8086 --candidate-url http://127.0.0.1:8087 `
        --output "test-output/comparisons/FRESH_VISUAL_DIRECTORY/$rbtCase-z$rbtZoom"
      if ($LASTEXITCODE) { throw 'Rendering/source verification failed' }
    }
  }
} finally {
  ./scripts/Stop-ComparisonServer.ps1 -Side candidate -Directory test-output/comparisons/FRESH_VISUAL_DIRECTORY
  ./scripts/Stop-ComparisonServer.ps1 -Side reference -Directory test-output/comparisons/FRESH_VISUAL_DIRECTORY
}
```

Use fresh output paths and ports without existing listeners. Add `--native-repeat` to the preparation command in a second fresh directory for independent native/native calibration. Its manifest explicitly identifies both archives as original output; no generated-candidate provenance is fabricated. The render reports always remain diagnostic; inspect `coverageComplete`, served-source checks, every style metric and representative images. `--require-identical` is reserved for an explicit threshold-repeat test, not a substitute for measuring strict RGBA differences or defining acceptance.

| Viewport / style zoom | TOPO changed pixels | DARK | LIGHT / BROWN / GRAY |
|---|---:|---:|---:|
| Kyrkparken / 13 | 0 | 0 | 0 / 0 / 0 |
| Kyrkparken / 15 | 6 | 2 | 0 / 0 / 0 |
| Nytorps gärde / 13 | 6 | 0 | 0 / 0 / 0 |
| Nytorps gärde / 15 | 539 | 14 | 0 / 0 / 0 |

These use the existing pixelmatch threshold 0.1 with antialias pixels excluded, not an adopted fidelity budget. The worst value is about **0.206%** of the viewport. Labels and silhouettes align in the inspected images; changes concentrate in textured fills. Strict RGBA equality is not established: up to 6,723 pixels differ at any channel value.

An independent two-server **native/native** control has zero threshold changes across all 20 pairs, but up to 24 strict RGBA pixels differ. A separately marked causal diagnostic substitutes only original geometry-command bytes into the candidate after proving every paired feature's geometry/attributes/ID/sequence equal. It removes all threshold changes in all 20 pairs; up to 202 strict RGBA pixels still differ. This supports equivalent final ring/command ordering as the outstanding visible cause. The substituted diagnostic is **not converter output** and is excluded from acceptance. Its first failed view-update attempt is retained separately; only completed `encoding-v2` is used as causal evidence.

Next RLC-10 implementation: compare unchanged original Wagyu cleanup/output ordering and closing commands with candidate post-grid/coalesced polygon streams. Add independent native expectations for textured, holed and clipped polygons; preserve every canonical feature/sequence regression. Evaluate a practical Java ordering port or bounded native cleanup only after measuring its tile-throughput/memory cost. Re-run identical-input visual and native-repeat controls; do not adopt a new encoding rule based only on these two viewports. All temporary 8086/8087 servers were identity-checked and stopped; existing unrelated preview servers remain separate.

For RLC-09/11, keep current ordinary regional archives as immutable controls. Run default Stockholm/Tokyo with their recorded exact sources/bounds and require all 1,961 compressed tile blobs and 207,190 feature instances to remain identical. Add new native-context cases before selecting global flags. The live building experiment uses its own frozen artifact and 21 pins; do not replace them with the current profile. No new global land-cover run has been launched.
