# Named real land-cover: original pipeline comparison and handover

23 October 2026. This extends the tiny duplicate-edge control to seven complete, named Stockholm relations, their member ways and nodes. The optional converter combination now matches **all 57 polygon and 40 label feature instances** in the original selected-layer bundle: exact attributes, IDs and canonical geometry in all **27 tiles**. Polygon sequence still differs in **five tiles**. This is a bounded, same-source development result; the options remain experimental and full basemap/global acceptance is open.

Read the [current checkpoint](current-checkpoint.md) and [original export operations](original-layer-export-operations.md) first. Earlier tiny-only results remain useful independent regressions. [Versioned evidence](evidence/real-landcover-native-20261023.json) identifies artifacts, source, controls and remaining gates.

## Work packages and acceptance

| ID | State | Junior developer task and verification |
|---|---|---|
| RLC-01 | Complete | Freeze complete real raw OSM graphs, including names, English name, holes and multipart forests. Check recursive references, provenance and exact source SHA. |
| RLC-02 | Complete for selected layers | Execute original mapping generation, Imposm import, unchanged land-cover SQL, OGR/Tippecanoe exports and original tile-join/metadata writer. Both layers must be nonempty; retain receipts and verify private database shutdown. |
| RLC-03 | Complete | Repeat with one/two workers. Require equal SQL rows/source cascades and all 27 compressed native tile blobs. Verify bundle conserves all per-layer geometry, fields, IDs and sequence. |
| RLC-04 | Complete on retained controls | Replace the mismatching source VW algorithm behind a new optional mode; retain 405 original PostGIS mathematical cases and 25 original real cascade steps. All 430 raw simplifications must match. |
| RLC-05 | Complete on retained controls | Use actual GEOS MakeValid only for invalid cascade results, in one bounded persistent worker. Verify native repaired results, request identity, cleanup and multi-input rejection. |
| RLC-06 | Complete on retained controls | Port protected tile crossings/integer DP and exact grid cleanup. Require all 450 independent original C++ kernel expectations and caller immutability. |
| RLC-07 | Complete geometrically | Generate both layers with the exact options below. Require every one of 97 native feature instances, no extra/missing tiles/features and complete archive QA. JTS union alone still misses one exact polygon; GEOS whole-group union matches all. |
| RLC-08 | Open | Preserve original uncut polygon serialization/ring starts and Hilbert index through source processing, clipping and coalescing. Resolve five remaining sequence differences without weakening the comparator. Include ties and multiple equal-attribute parts. |
| RLC-09 | Open | Extend matched-source cases to nested relations, near gaps, polar/dateline edges, adjacent same-class polygons and large/oversized geometries. Include full regional parent context and identical auxiliary sources. |
| RLC-10 | Open | Compare all five styles using the same served tiles/viewport and record collision/overdraw effects; current geometric success is not visual acceptance. |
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

`--polygon-grid=tippecanoe` and land-cover reduction now also retain integer world32 clipped intersections, protected tile-edge crossings and native integer DP behavior. Exact between-neighbour collinear vertices are removed after final grid rounding. The port retains the original BSD notice; the independent source VW implementation does not copy PostGIS code. Raw uncut polygon indexing now uses the original Hilbert curve; complete original serialization/ring-start parity remains RLC-08.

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

The last command currently **exits 1 because five polygon sequences differ**. It must still report all 97 matching features, zero missing/extra tiles, zero schema errors and all labels in order. Do not remove `--require-sequence` to declare acceptance. It canonicalizes ring start/direction and multipart order while retaining every vertex, field and ID; compressed candidate/native bytes need not match.

The sidecar must show zero processing failures, SDK geometry failures, diagnosed source losses and partial-ring omissions. Verify the recorded artifact SHA and native worker receipt, not just the existence of an MBTiles file. All new modes remain off by default; the broad Imposm assembly mode also remains unadopted.

## Durable tests and next implementation steps

`EffectiveAreaSimplifierTest` reads 430 native PostGIS expectations, checks immutability/SRID and verifies invalid native repairs through the bounded worker. `TippecanoePolygonSimplifierTest` reads 450 unchanged original C++ boundary/DP expectations plus grid-cleanup checks. `RealLandcoverExportTest` generates the real raw PBF and checks the complete native bundle's 97-feature multiset and full archive QA. It deliberately does not claim sequence equality. The existing tiny original-export tests remain separate.

Regenerate the C++ expectations using a fresh Linux directory:

```powershell
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/capture-polygon-simplification-oracle.py `
  --runtime /home/blackmoon/rbt-export-oracle-v1 `
  --output-directory /home/blackmoon/rbt-oracle/FRESH_POLYGON_KERNEL
```

The script verifies exact original source hashes and revision, compiles unchanged extracted functions with the original license, and records source/extraction/compiler/binary identities. Seed 90247 produces 450 independent cases over z4–12 and both windings. Compilation has a 60-second/two-GiB virtual-address limit; kernel execution has a 30-second timeout. Fixture refresh must be reviewed against native source identity and full real-tile controls.

For RLC-08, compare native SQL export rows and candidate emitted **uncut** world32 sequences before tile clipping. The original arbitrary index includes the repeated closing vertex, so geometrically identical polygons with different ring starts can get different Hilbert keys. Retain original path starts/order through union and emit, then test equal-key ties and shared tiny-area accumulation. A sort on final clipped centroids or attributes is not equivalent.

For RLC-09/11, keep current ordinary regional archives as immutable controls. Run default Stockholm/Tokyo with their recorded exact sources/bounds and require all 1,961 compressed tile blobs and 207,190 feature instances to remain identical. Add new native-context cases before selecting global flags. The live building experiment uses its own frozen artifact and 21 pins; do not replace them with the current profile. No new global land-cover run has been launched.
