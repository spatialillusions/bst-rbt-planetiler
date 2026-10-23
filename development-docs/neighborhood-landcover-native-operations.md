# Neighbourhood land-cover: original ABT comparison and next phases

23 October 2026. The optional converter combination matches all **1,097 polygon and 215 label instances in 29 tiles**, including exact numeric attributes, canonical geometry and complete per-layer drawing order, against one complete original ABT execution. All **191 Java, 61 Python and 39 Node tests pass**. Ordinary Stockholm/Tokyo output retains all **1,961 compressed tile blobs and 207,190 features**. [Machine-readable evidence](evidence/neighborhood-landcover-native-20261023.json).

This extends the [seven-relation case](real-landcover-native-operations.md). It does not establish full regional union context, global output, byte-identical native encoding, accepted visual parity or a speed/hardware advantage. All experimental options remain explicit. The separate global building manager retains its original frozen artifact and 21 pins.

## Phase tracker

| ID | Status | Deliverable and verification |
|---|---|---|
| NLC-01 | [x] | Select complete raw neighbourhood graphs from the frozen local parent; preserve enclosing polygons, tagged members, dependencies and original coordinates/tags. Check every reference and source SHA. |
| NLC-02 | [x] | Execute original Imposm, unchanged ABT SQL, original OGR/Tippecanoe export and original bundler/metadata writer with one and two workers. Retain receipts and verify private database shutdown. |
| NLC-03 | [x] | Fix adjacent-only coalescing in the optional native land-cover path. Restore four incorrectly merged polygon instances. Ordinary grouping stays unchanged. |
| NLC-04 | [x] | Add optional original point grid and preserve the uncut point index before rendering. Verify rounding and coincident encoded points without reconstructing the sort key. |
| NLC-05 | [x] | Match GEOS polygon hole normalization; verify 101 actual GEOS cases, all 999 uncut sources and all their computed import keys. |
| NLC-06 | [x] | Require one whole original execution's sequence in the 1,312-feature regression. Preserve both genuine native variants; never choose a different baseline per tile. |
| NLC-07 | [x] | Complete no-loss/full-archive QA, 191/61/39 checks and byte-preserving ordinary regional controls. Validate the versioned source diagnostic independently against a frozen JAR. |
| NLC-08 | [~] | Twenty five-style pairs rendered, covered and measured; inspect residual patterned-fill differences. Visual acceptance remains open. |
| NLC-09 | [ ] | Add a bounded full-regional original execution tier and use the complete 13.6 MB parent on both sides. Prove aggregate resources and full union context before expanding input limits. |
| NLC-10 | [ ] | Exercise nested/near-gap/polar/large geometries and competing/tied labels. Preserve strict whole-execution comparisons and negative controls. |
| NLC-11 | [x] | [Managed options](managed-landcover-mode-operations.md) forward/pin every exposed pilot, verify receipt values, cache drift rejection and default preservation. Global default adoption stays open. |
| NLC-12 | [ ] | Measure equivalent complete workloads, adopt only accepted modes, review the 52 original rejected sources individually, then run a fresh guarded global family. |

`[x]` means verified within the stated scope; `[~]` means evidence exists but acceptance remains open. Update this table and add durable evidence in the same change as implementation.

## Frozen source and limits

The parent is `test-data/extracts/stockholm-landcover-v1.osm.pbf`, **13,636,782 bytes**, SHA-256 `fad7bc80d90fabbb4ff85c5f1309681f25f70a101314b9b42383e23de3b6a6cc`. It contains 1,534,022 nodes, 70,306 ways and 3,170 relations. Bounds for envelope selection are **18.02,59.28,18.115,59.31**.

The selector computes way/relation envelopes before selecting, so a polygon that encloses the rectangle is retained even when every vertex lies outside it. It selects **793 seed ways and 30 seed relations**, then original `osmium getid -r` supplies dependencies. The final unchanged raw graph contains **15,400 nodes, 836 ways, 30 relations, 17,024 way-node references and zero missing references**, including 39 inner members. This actual sample has no nested relations; a separate tooling test verifies recursive selection.

The frozen fixture is `src/test/resources/fixtures/landcover-stockholm-neighborhood.osm.pbf`, **162,628 bytes**, SHA-256 `fe8719598803987f8a607bf3fc035c7a89844a739762074c9607e502de5348ff`. Its adjacent metadata contains selection/dependency/source/ODbL details. The manifest is `config/abt-landcover-neighborhood-fixtures.json`, SHA-256 `429102693005e18b8cb5b936b94619ab1551713a954e513ec182fd07e5e024a0`.

Envelope selection deliberately overselects but does **not** compute a full regional/global union closure. Connected neighbours beyond this rectangle can alter a full-context dissolve. Identical small inputs on both sides prove that small-input comparison, not equivalence to the published planet snapshot.

```powershell
.tools/geo/python.exe scripts/select-landcover-oracle-neighborhood.py `
  --input test-data/extracts/stockholm-landcover-v1.osm.pbf `
  --expected-input-sha256 fad7bc80d90fabbb4ff85c5f1309681f25f70a101314b9b42383e23de3b6a6cc `
  --bounds 18.02,59.28,18.115,59.31 `
  --work-directory test-output/abt-oracle/FRESH_SELECTION
```

The selector enforces 600 seconds, 64 MiB parent, 256 KiB extract, 256 MiB work, 64 GiB free-space reserve and a **2 GiB per-process Windows job limit inherited by children**. Actual peak for an owned process was **1,501,601,792 bytes**; this includes native extraction and is **not aggregate process-tree memory**. Do not describe it as the selector's Python-only memory. The v1/v2 selection runs yielded identical PBF bytes; v2 additionally writes an initial receipt for failure durability. Two tooling tests cover enclosing polygons/recursive dependencies/tagged members and rejection of the wrong parent SHA.

## Run the actual original pipeline

Use the existing verified runtimes from [native SQL](native-landcover-sql-operations.md) and [original export](original-layer-export-operations.md). Stage a **fresh** case; do not replace an existing runtime or edit its receipt after changing dependencies.

```powershell
.tools/geo/python.exe scripts/stage-abt-oracle.py `
  --manifest config/abt-landcover-neighborhood-fixtures.json `
  --case landcover-stockholm-neighborhood `
  --output-directory test-output/abt-oracle/staging/FRESH_NEIGHBOURHOOD
wsl -d Ubuntu --exec cp -a `
  /mnt/d/GitHub/bst-rbt-planetiler/test-output/abt-oracle/staging/FRESH_NEIGHBOURHOOD `
  /home/blackmoon/rbt-oracle/cases/FRESH_NEIGHBOURHOOD
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/stage-abt-oracle.py `
  --manifest /mnt/d/GitHub/bst-rbt-planetiler/config/abt-landcover-neighborhood-fixtures.json `
  --case landcover-stockholm-neighborhood `
  --verify-staged /home/blackmoon/rbt-oracle/cases/FRESH_NEIGHBOURHOOD
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-imposm-oracle.py `
  --runtime /home/blackmoon/rbt-oracle-reproduce-v1/runtime `
  --manifest /mnt/d/GitHub/bst-rbt-planetiler/config/abt-landcover-neighborhood-fixtures.json `
  --case landcover-stockholm-neighborhood `
  --staged /home/blackmoon/rbt-oracle/cases/FRESH_NEIGHBOURHOOD `
  --work-directory /home/blackmoon/rbt-oracle/runs/FRESH_NEIGHBOURHOOD_TWO `
  --workers 2 --cartographic-sql landcover `
  --export-runtime /home/blackmoon/rbt-export-oracle-v1 `
  --bundle --capture-landcover-cascade
```

Repeat with one worker and a different fresh work directory. Existing successful Linux cases are `lc-neighborhood-two-v1` and `lc-neighborhood-one-v1`. Their retained Windows copies are `test-output/abt-oracle/neighborhood-native-{two,one}-v1`. Both execution receipts assert the selected original layers/bundle executed and `privateDatabaseStopped=true`. The complete orchestrator and auxiliary ingestion did not run. The original metadata includes unchanged full-source credits; those credits do not prove auxiliary ingestion in this OSM-only case.

Original revisions: ABT `7117cab284c90e975eacc3908c583587b3024748`, Imposm `3d25f252a2d7627e1a2600b281c46cc8ec183698`, Tippecanoe/tile-join `4f2621186acfec33b63ddf636f665623c0fef2dd` (2.82.0). These are pinned comparison versions, not a claim about latest upstream.

Native stages produce **671 imported land-cover rows, 524 preprocessed sources, 952 polygon SQL rows and 47 label SQL rows**. Export/clipping produces 1,097 polygons and 215 labels in 29 stored tiles: z7/8/9/10 each one, z11 three, z12 seven, z13 fifteen. Counts at different stages describe different objects.

The one-/two-worker native runs have identical canonical features and labels/sequences, but **28/29 compressed tiles** are identical and **one polygon tile sequence differs**. A repeated import/SQL execution can change ordering among equal serializer keys. Three same-zoom duplicate-key groups were observed; this is diagnostic evidence, not a blanket exemption. The regression stores both complete native executions and requires the candidate to match **one whole execution**. Do not weaken it to sorted feature sets or mix variants by tile. Bundle conservation was verified on the earlier seven-relation case; this expanded case verifies actual bundler execution and full bundled feature comparison, without claiming a new independent per-layer bundle-conservation audit.

## Converter implementation and reproduction

The final verified profile artifact is `b48cebec77285a7f47d089243a7ab6692cf0990b61e24838a797622740f3f51e`; the frozen copy is `test-output/abt-oracle/neighborhood-controls-v3/frozen-profile.jar`. SDK SHA is `356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e`. Rebuild through the existing Maven/toolchain instructions when changing Java or the SDK overlay. Never substitute a rebuilt profile into an existing run receipt.

```powershell
$env:RBT_HEAP = '2g'
$env:RBT_PROFILE_ARTIFACT = (Resolve-Path test-output/abt-oracle/neighborhood-controls-v3/frozen-profile.jar).Path
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Measure-Rbt.ps1 `
  -RunId FRESH_NEIGHBOURHOOD_CANDIDATE `
  --layers=landcover_polygon,landcover_label `
  --osm-path=src/test/resources/fixtures/landcover-stockholm-neighborhood.osm.pbf `
  --output=test-output/candidates/FRESH_NEIGHBOURHOOD.mbtiles `
  --bounds=world --minzoom=4 --maxzoom=13 --threads=4 `
  --tag-compatibility=upstream --multipolygon-segments=imposm `
  --landcover-simplifier=postgis --landcover-union=geos `
  --polygon-grid=tippecanoe --point-grid=tippecanoe `
  --tiny-polygon-reduction=landcover
.tools/node/node-v22.23.3-win-x64/node.exe scripts/compare-generated-archives.mjs `
  --reference test-output/abt-oracle/neighborhood-native-one-v1/original-landcover.mbtiles `
  --candidate test-output/candidates/FRESH_NEIGHBOURHOOD.mbtiles `
  --require-sequence --output test-output/FRESH_NEIGHBOURHOOD_COMPARISON.json
```

Unset the two environment variables afterwards. For a managed reproduction, wrap generation/QA in the existing owned-process supervisor: 600 seconds, 4 GiB work, 512 MiB output, 100 GiB reserve, four threads and 2 GiB Java heap were used here. The heap excludes native/worker/process memory; it is not an aggregate memory cap. Require successful build status, zero processing/SDK/source/partial losses and a full `ValidateArchive` pass before comparison. Keep failed output/receipts and use fresh paths on retry.

The optional fixes are:

1. `PolygonCoalescer`: original `--coalesce` without `--reorder` combines only consecutive equal rows. Globally regrouping equal attributes had merged four separated grass pairs. The native land-cover path now sorts uncut indices and combines adjacent equals; ordinary grouping is unchanged.
2. `TippecanoePointGrid` and SDK overlay: world32 import rounding followed by signed final-grid rounding fixes two buffered label instances. The original point bbox-centre index uses integer `min/2 + max/2`, losing its low bit even for a single point. Preserve that uncut key through rendering and remove it after sorting; rebuilding it from rounded tile coordinates changed three label tile sequences.
3. `ImposmPolygonNormalization`: normalize each polygon's rings, then sort holes by descending vertex count and descending normalized XY sequence. Retain multipart collection order. The earlier JTS hole order changed three uncut polygon indices. Native GEOS expectations verify exact ordered coordinates, not just normalized equality. See original [GEOS polygon normalization](https://raw.githubusercontent.com/libgeos/geos/3.14.1/src/geom/Polygon.cpp), [curve comparison](https://raw.githubusercontent.com/libgeos/geos/3.14.1/src/geom/SimpleCurve.cpp) and [JTS normalization](https://raw.githubusercontent.com/locationtech/jts/1.20.0/modules/core/src/main/java/org/locationtech/jts/geom/Polygon.java). The implementation uses JTS primitives; no GEOS source was copied.

The final GEOS candidate matches every feature/sequence against the one-worker native bundle. Against the two-worker bundle, all features still match but one polygon sequence differs. The JTS-union candidate matches **1,096/1,097 polygon instances** and all labels; it is not accepted as an interchangeable native control. Candidate/native compressed tile blobs are **0/29 identical**. Canonical comparison retains every vertex but ignores ring start, line direction and multipart order; it does not union or simplify features.

## Source diagnostics and numerical traps

`test/oracles/jts/CaptureLandcoverRenderSources.java` delegates to the actual profile, captures bounded uncut sources before rendering, verifies input/profile SHA before/after and requires a frozen JAR. `CompareLandcoverRenderSources.java` compares the native SQL rows against that capture. These are diagnostics, separate from the independent native MVT expectations.

Compile only the helper sources with an **empty `--source-path` and `-implicit:none`**. The SDK JAR contains Java source: an unrestricted javac invocation can silently recompile SDK classes into the helper directory and shadow the pinned runtime. Use a fresh helper classes directory first, frozen profile JAR second and pinned SDK third on the runtime classpath; verify the classes directory contains only the helpers. Use `-Xmx2g` and owned timeout/scratch guards.

The successful versioned-helper run is `test-output/abt-oracle/neighborhood-versioned-capture-v2`: **999/999 source geometries and computed import keys** match, and its output has all **29 compressed tile blobs identical** to the final candidate. Geometry comparison tolerance is 1e-12 in world coordinates; import-key equality is exact but is computed with the independently tested Java kernel, rather than read directly from a native producer index. Receipt and log pins are in the evidence. A first diagnostic attempt hit its 256 MiB work guard because Planetiler preallocates a ~683 MiB sort chunk. It was stopped and preserved; the fresh successful run used the established 4 GiB small-candidate work budget and prevented implicit SDK compilation.

PostgreSQL `real` area values require care: JSON text `928856.2` represents a stored float32 whose exact double lift is `928856.1875`. Decode `areaFloat32Hex` from the receipt using network-order IEEE-754 bits for exact source comparison. Do not round JSON decimals or loosen attribute tolerances to hide this diagnostic conversion error. MVT fixtures already capture actual exported numeric values independently.

Regenerate actual GEOS normalization expectations only with a fresh output:

```powershell
.tools/geo/python.exe scripts/capture-geos-normalization-oracle.py `
  --output test-output/abt-oracle/FRESH_GEOS_NORMALIZATION.json.gz
```

The retained fixture contains 101 actual `GEOSNormalize_r` results (one empty and 100 seeded valid multi-hole polygons), DLL/helper/toolchain pins, a 120-second limit and a 2 GiB per-process limit. It is not a translated Java oracle. Its SHA is `1b97ba4cd993cfffcd525a9960b0ac24919cc2285479020ce9e431300d625fd7`.

## Test and visual verification

Run the existing Maven test/package workflow after Java/SDK changes; the final log is `test-output/neighborhood-complete-sequence-build-v1.log` (**191 tests, zero failures/errors/skips**). The regression covers the prior 97-feature case and the complete 1,312-feature native variant contract. Independent component expectations include 430 original PostGIS, 450 original C++ simplification, 203 original C++ import and 101 actual GEOS normalization cases.

```powershell
.tools/geo/python.exe -m unittest discover -s test/tooling -p 'test_*.py'
.tools/node/node-v22.23.3-win-x64/node.exe --test test/tooling/*.test.mjs
```

Final full tooling results are 61 Python and 39 Node passes. Use discovery: direct `test.tooling` imports can collide with Python's standard-library `test` package. Default regression receipts in `test-output/abt-oracle/neighborhood-normalized-default-regression-v1` pin the final artifact and prove every Stockholm/Tokyo tile byte, feature sequence and archive SHA unchanged, with complete QA and zero losses.

Prepare the original five-style comparison with `scripts/prepare-landcover-comparison.mjs`, the one-worker execution receipt/bundle and final candidate. Copy `config/landcover-native-comparison-cases.json` as the generated cases file. Follow [real native visual operations](real-landcover-native-operations.md) to launch only owned servers on 8086/8087 and render Kyrkparken/Nytorps at style zooms 13/15, 512×512. Do not stop the unrelated terrain servers on 8083/8084/8085. Require viewport coverage, served centre tiles and nonblank original styles before interpreting pixel differences.

Actual results at `test-output/comparisons/neighborhood-native-v1`:

| View | TOPO changed pixels | DARK | LIGHT / BROWN / GRAY |
|---|---:|---:|---:|
| Kyrkparken z13 | 8 | 0 | 0 / 0 / 0 |
| Kyrkparken z15 | 10 | 4 | 0 / 0 / 0 |
| Nytorps z13 | 9 | 0 | 0 / 0 / 0 |
| Nytorps z15 | 532 | 17 | 0 / 0 / 0 |

The worst TOPO result is 532/262,144 pixels (~0.203%). This is the configured threshold metric, **not strict RGBA identity or an accepted tolerance**. Inspected Nytorps z15 reference/candidate/difference images align polygon/label placement and show residual texture differences. Prior native/native and diagnostic command-substitution controls implicate equivalent final ring/command encoding, but substitution is not converter output. NLC-08 stays open for broader views, seams, texture/command investigation and explicit acceptance. Both comparison servers stopped after rendering; retained terrain previews remain untouched.

## Next implementation tasks and stop conditions

For **NLC-09**, first add a separate regional resource tier; do not merely increase the 256 KiB SQL/capture limits. The full parent exceeds current 1,000-source/10,000-row diagnostic captures. Specify an aggregate cap covering private PostgreSQL workers, importer, exporters and native helpers; original SQL's `work_mem=2GB` and maintenance settings are not aggregate limits. Enforce owned process/cgroup identity, time, scratch, output, reserve and cleanup, with deliberate over-limit tests that stop only the private case. Stream bounded row hashes/counts instead of materializing unbounded JSON. Keep detailed captures optional and bounded. Use a fresh private cluster/case and compare the exact full parent on both sides; do not clip or replace its connected polygons. Require repeatability, full bundled QA and whole-archive geometry/sequence controls before claiming broader context.

For **NLC-10**, add independent original executions for nested multipolygons, near-gap/duplicate segments, polar precision, holes and large cells; test zoom thresholds, final point buffer edges and tied label priorities. An actual native ordering variant needs its own full execution receipt, input/tool pins and bounded regression expectation. No generic order waiver is permitted.

For **NLC-11**, [managed option forwarding/signatures](managed-landcover-mode-operations.md) are now verified, including seven explicit settings, helper/runtime pins, exact build-receipt checks, unchanged-cache reuse, changed-mode rejection and default preservation. Keep those controls when extending modes. This does not adopt a global default. Do not modify any of the live building job's 21 pinned files or replace its frozen artifact while it runs.

For **NLC-12**, first avoid hashing the complete ~14 GB source separately inside every source-error branch, then create individual evidence-backed reviews for the 52 sources rejected by actual upstream import. Keep the two accepted duplicate-edge fixes and all source-loss gates explicit. Benchmark complete equivalent source/union/export work with total elapsed time, disk, aggregate peak memory, all workers and cleanup. A tiny kernel or neighbourhood run is not a global speedup. The cancelled global land-cover job requires fresh work/output; its old partial archive cannot be resumed/adopted. Combine accepted global families and the separately authorized contours/peaks only after the existing family/terrain/full-basemap gates pass.

On any failure, preserve receipts/logs and determine whether the owned process is actually live before retrying. A saved PID/lock/progress file is an observation, never authority to terminate a process with a reused identity. Do not stop system PostgreSQL, WSL or Windows during the independent building run. Use [building recovery instructions](shared-java-building-recovery.md) for any future user-requested pause/restart.
