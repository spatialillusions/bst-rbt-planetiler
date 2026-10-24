# Real ABT reference runs under WSL and upstream regression tracking

US-specific original comparisons follow the [US source regression and large-area verification plan](us-regression-and-large-area-verification.md). Its source inventories do not represent completed original/candidate tile comparisons.

**Later 23 October implementation:** [WSL/original Imposm operations](wsl-imposm-oracle-operations.md) records a working Ubuntu WSL2 runtime, Linux staged-byte verification, pristine pinned native builds and actual original ABT-generated normal Imposm/PostGIS import. The two duplicate-edge cases are valid upstream polygons, now covered by an independently expected Java pilot. All 54 complete raw source failures were checked: 52 reject upstream and two retain. This closes initial Linux readiness/import substeps, not the complete auxiliary/SQL/export/Tippecanoe or newer-upstream gates. Earlier live-job/no-distro paragraphs below are historical.

Added 23 October 2026 following the user's WSL installation update. This supplements **P2-05, P8-01/P8-04/P8-05 and P9-02/P9-06** in the [implementation plan](implementation-plan.md). The existing Planetiler/global jobs continue independently. This document plans an executable reference harness; no Linux ABT pipeline run is claimed yet.

## Purpose and current readiness

Run the actual ABT import, PostgreSQL/PostGIS SQL, export and Tippecanoe stages on the **same frozen PBF and auxiliary records** as Planetiler. This gives independent expected results for geometry, classification, ranks and zoom eligibility without conflating converter defects with the supplied RBT archive's older source data. Keep the supplied production archive and five styles as an additional comparison target.

On this machine `wsl.exe --list --quiet` currently lists no distributions. `wsl.exe --status` reports WSL2 as the default but unable to start with the current virtualization/platform state. The user reports that installation requires a restart; recheck after that restart before diagnosing remaining prerequisites. No reboot, distro installation or host reconfiguration was performed for this plan. Native Windows generation remains usable while this dependency is pending.

The researched ABT checkout and `git ls-remote ... HEAD` both identify **`7117cab284c90e975eacc3908c583587b3024748`** on 23 October. This is also the vendored schema revision. No newer revision was found in this check. A future discovery must resolve a branch/tag to an immutable commit before any build; a moving `main` or `latest` string is not an output identity.

## Two independent comparison tracks

| Track | Fixed inputs | Compared outputs | Question answered |
|---|---|---|---|
| Converter regression | One fixture manifest and a locked ABT revision/toolchain | Real ABT versus our converter | Does our implementation reproduce the selected target? |
| Upstream change detection | The same fixture manifest | Locked ABT versus newly fetched ABT, then our converter versus each | What changed upstream, and what must we port? |
| Supplied production reference | Existing original RBT and its styles | Candidate versus supplied RBT | How close is the user-visible result, including unresolved source-date differences? |

Keep old and new upstream worktrees, environments, databases, artifacts and reports separately. Do not automatically overwrite golden outputs, vendored rules, source catalogs, layer contracts or a running job's pins. Adoption is a concrete implementation change with before/after evidence. A detector can identify an upstream change without accepting it.

The target includes **both `abtv2-tools` and `rbt-schema`**, plus actual Imposm/GEOS/Tippecanoe versions. We already found a defect caused by the orchestrator's YAML key sorting, so schema SQL alone is an incomplete oracle identity.

## Phase A — WSL and reproducible toolchain

Owner: next implementing developer. Exit evidence: a runnable, versioned Linux environment and a tiny real PostGIS/Imposm/Tippecanoe smoke run.

- [ ] **ORACLE-01:** After the eventual restart, run `wsl.exe --status` and `wsl.exe --list --verbose`; launch the selected distro and record its name, WSL version, kernel and `/etc/os-release`. A successful installation command alone is not readiness evidence.
- [ ] Select a distribution compatible with the chosen upstream revision. The inspected ABT setup documentation targets Ubuntu 26.04; verify available distributions and the pinned setup requirements at installation time rather than assuming the default Ubuntu release is suitable.
- [ ] Keep PostgreSQL data, Imposm cache and Linux temporary files in the distro's Linux filesystem, with its backing storage on the spacious D: volume. Use the Windows repository for source/artifact interchange; copy only required fixture files and verify their hashes inside WSL. Do not duplicate the entire planet or Overture corpus for small tests.
- [ ] Provision a dedicated oracle environment/database. Review the pinned setup script's filesystem, database, kernel and service changes before selecting the relevant setup steps; do not point its production defaults at unrelated databases or run the production planet/upload orchestrator.
- [ ] Lock actual package/binary identities: PostgreSQL, `postgis_full_version()` including GEOS/PROJ, Imposm commit, GDAL/PROJ, Python/environment packages, DuckDB spatial extension, Tippecanoe and `tile-join` commits/binary hashes. Upstream setup defaults include mutable build refs; replace those with recorded immutable refs for reproducible tests.
- [ ] Run upstream's Python/schema tests as an environment smoke check, then the real tools. Upstream's ordinary test suites use mocked boundaries and do **not** establish that a live PostGIS pipeline works.
- [ ] Start with a proposed WSL budget of 24 GiB/eight processors and a small fixture, recalculated against active Windows jobs. Limit SQL group concurrency, dissolve workers and tool thread pools too; a VM limit alone does not bound per-worker SQL allocations. Inspect actual settings in every session and record memory/scratch peaks.

At the inspected revision `carto -n 1` serializes SQL groups but does not by itself change every script's internal dissolve defaults. The SQL reads `abt.dissolve_shards` and `abt.parallel_workers_per_gather`; configure and verify these on the dedicated test database before starting new sessions. Inspect embedded `work_mem` settings and dblink connections as well. Resource tuning must preserve results; compare one-worker/repeated runs before relying on that property.

## Phase B — A shared input and context contract

Initial implementation: [frozen input staging](abt-oracle-input-staging.md) supplies a checksum-bound manifest, a standard-library staging/verifier command and six offline drift/failure controls. The complete raw duplicate-edge fixture is staged for the first Imposm assembly case. This establishes shared bytes only: actual Linux verification/execution, auxiliary inputs, larger context cases and full mapping/SQL/export fixtures remain required before ORACLE-02 closes.

Exit evidence: one manifest identifies precisely what both programs consumed, including database import coverage.

- [ ] **ORACLE-02:** Implement a fixture manifest/validator and a preparation command. Store small reusable synthetic fixtures in Git and large extracted artifacts outside Git. Record every input's SHA-256, bytes, source snapshot, extraction command, complete relation/member checks, processing bounds, comparison bounds and retained geometry/context scope.
- [ ] Both pipelines consume the **identical PBF bytes**. Begin with tiny synthetic fixtures, then a small whole-parent geographic extract. Do not independently download two regional extracts or make two different crops and call them matched-source tests.
- [ ] Freeze every relevant auxiliary input, including non-OSM coastlines/ice/ocean, Natural Earth, NGA, USGS, OurAirports, FieldMaps/LSIB and installation data. Record import layer, CRS, field types, null handling and source-row counts. Reuse cached snapshots; a test run must not refresh live URLs silently.
- [ ] Bridge file packaging only where ABT requires it, and retain the adapter/config diff and hashes. In particular, our recovered global NGA REST data is not the same snapshot/coverage as the original incomplete ZIPs. Prepare equivalent importer input from the same frozen records and verify imported counts/values independently. Reusing our converter's normalization code to calculate both expected and actual values could hide its defects.
- [ ] For buildings, select the same Overture release and complete original geometries for both tools, including source halos. Use a small, schema-preserving Parquet fixture plus the actual upstream `shard.sh` and `tile.sh`; do not substitute clipped polygon areas or prepared attributes calculated by our implementation.
- [ ] Declare target ABT revision and Planetiler compatibility mode per case. The converter's current `reference-2026-09` tag policy intentionally targets the older supplied archive; a current-ABT oracle needs the corresponding `upstream` policy. Keep these cases separate and report deliberate policy differences explicitly.

**Context is part of the input.** Same regional PBF bytes let us compare two regional algorithms; they do not make regional cemetery ranks equal planet ranks. Preserve full name partitions, connected water and forest unions, and outside-view matching dependencies for the behavior being tested. Use complete synthetic groups or the same larger parent context, then compare a smaller interior window. Record clipped/limited-context auxiliary tests separately; they cannot certify globally complete enrichment.

Proposed manifest sections: `caseId`, `targetAbtCommit`, `upstreamToolchainLock`, `planetilerArtifactSha256`, `compatibilityMode`, `inputs[]`, `processingBounds`, `comparisonBounds`, `contextScope`, `layers`, `zooms`, `rendererAssets`, `resourceBudget`, `expectedChecks`. Output receipts reference the manifest SHA, exact commands, stage exit/error summaries, artifact hashes and actual tool versions. Credentials are not part of published receipts.

## Phase C — Execute actual ABT stages and retain intermediate truth

The [global land-cover audit](landcover-simplification-and-source-audit.md) now supplies a complete raw PBF fixture for relations 21369761/21409253, whose duplicated edges make the original Imposm ring-joining/MakeValid result important. Native libosmium and the current SDK reject them, but no expected Imposm result or waiver is assumed. Use this frozen raw fixture in the real assembler/import smoke tests; retain source/member IDs, original rings and actual output/errors. The optional heap VW controls separately prove equality to our pinned JTS path, not to PostGIS's simplifier.

Exit evidence: complete stage receipts and output generated by the original algorithms, with no unexplained omissions.

- [ ] **ORACLE-03:** Add `scripts/Run-AbtOracle.ps1` as the Windows entry point and an isolated Linux runner under `scripts/oracle/`. These are planned files, not existing commands. Select a distro and a fresh run/database explicitly; validate readiness and the fixture manifest before launching.
- [ ] Stage the PBF and auxiliary files into the pinned ABT runner's expected layout, preserving hashes. At `7117cab...`, using the existing `planet` identifier resolves locally and expects `WORK/osm/pbf/planet-latest.osm.pbf`; it need not download a planet. For an oracle fixture this is a filename alias only: receipts must declare the true regional/synthetic scope. Verify the selected revision's path resolution before using this mechanism with a newer version.
- [ ] Stage all required auxiliary files or dedicated fixture configs before import. Invoke `import`, `carto`, `export`, then `bundler` with explicit schema/work/database choices. Do not call the download stage in a frozen-input run. Constrain exports to Web Mercator and the case's zooms/layers; contours and Esri packaging remain outside this goal.
- [ ] Use the actual combined YAML emitted by ABT and actual Imposm import. Capture mapping bytes and imported-row IDs/tags/geometry for targeted fixtures. This tests filtering and classification before SQL, rather than assuming our mapping model is the oracle.
- [ ] Execute the original SQL and actual Tippecanoe export options. Retain selected intermediate/export rows with full numeric precision and geometry WKB/CRS: source/ground areas, thresholds, forest cascade/group membership, water connectivity/caps, cemetery rank partitions/containment and label anchors.
- [ ] Add the real Overture tiling stage and combine its layer payloads as upstream does. If a fixture adapter changes file locations or restricts the export list, record its exact patch and prove it does not rewrite classification, SQL predicates, geometry processing or encoder options. Distinguish a targeted family oracle from a complete all-layer pipeline run.
- [ ] Inspect every stage summary as well as exit codes. Reject missing expected sources, partial imports, SQL/export failures, unreviewed geometry losses, unexpected empty output and stale cached products. Failed runs retain evidence and do not publish a successful baseline.

The pinned upstream CLI stage pattern is:

```text
python abt-tools.py import  -w WORK -s SCHEMA -d all -p env -k planet -n 2
python abt-tools.py carto   -w WORK -s SCHEMA -p env -n 1
python abt-tools.py export  -w WORK -s SCHEMA -p env -n 2 -z 13
python abt-tools.py bundler -w WORK -s SCHEMA -p env
```

This is a **stage template**, not a ready-to-run setup command: WSL, database, all staged fixture files, export restrictions, Overture handling and actual supported flags must be validated first. The original walkthrough's `download -d all` and country-specific auxiliary clipping are intentionally not part of a shared frozen-input run.

## Phase D — Compare and turn differences into regression fixtures

An independently compiled original C++ tiny-polygon **function oracle** now exists: [operations, pins and controls](tiny-polygon-reduction-operations.md). Its 280 kernel cases and default-off cemetery renderer pilot are useful precursors, but do not execute ABT import, complete Tippecanoe clipping/ordering or maxzoom flags. ORACLE-03/04 must add actual CLI fixtures for raw ring starts/orientation, serializer index/ties and per-tile accumulator survivor attributes. Use the localized z9/280/151 cemetery cluster and the fixed global sample's increased unmatched-reference count as explicit regression targets. Preserve the original raw source geometries/context; converter-prepared geometries alone cannot certify independent import behavior.

- [ ] **ORACLE-04:** Run Planetiler from the same manifest and compare complete small outputs through the existing read-only MVT tools. Extend the comparator where needed rather than making a second incompatible reporting system.
- [ ] Validate both archives before comparison. Check layer names, extents, scalar/wire types, missing/null attributes, values, zoom transitions, geometry/topology, labels, seams and order. Different SQLite layout, gzip bytes or arbitrary generated IDs alone must not be treated as a semantic failure; retain feature sequence as a separate rendering-sensitive metric.
- [ ] Require exact expected classifications/ranks/threshold outcomes on synthetic fixtures. For numerical/geometry differences, state units, quantization and a justified case-specific tolerance before enabling a pass. Do not normalize away precision loss, holes, missing features or wrong merge membership.
- [ ] Render matched views with all five supplied contour-free styles, identical fonts/sprites/terrain and renderer version, verified served bytes and complete viewport coverage. Keep structural/data failures separate from calibrated pixel budgets.
- [ ] Prioritize fixtures for tiny-polygon signed-area accumulation and holes/order; land-cover union/repair/VW cascade and cross-cell seams; connected water replacements; geography buffers at zone/polar/dateline boundaries; same-name/null-name ranks; mixed mapping keys and tag retention; dense Tokyo polygon repair; and Overture near-threshold areas/rounding.
- [ ] Record each difference as converter defect, upstream change, dependency change, declared compatibility/context difference, or unresolved. Fix a demonstrated converter defect and add an independently expected regression before rerunning the full related cases. A structurally valid archive is not an accepted reference match.

## Phase E — Fetch and evaluate later upstream revisions

- [ ] **ORACLE-05:** Implement an explicit upstream-discovery command: resolve the remote default branch to a commit, fetch into a separate ignored mirror/worktree, record retrieval/commit identities, and inventory diffs in runner code, mappings/base includes, auxiliary import configs, SQL, export flags, styles/metadata and setup/tool versions. No automatic vendor replacement.
- [ ] **ORACLE-06:** With fixtures frozen, run old ABT versus new ABT, then the converter against the selected target. Hold dependencies constant when supported; use a separate comparison when upstream requires new dependency versions. Report toolchain drift rather than attributing it all to SQL/code changes.
- [ ] Save reports by upstream commit, fixture-manifest SHA, toolchain lock and converter artifact SHA. A failed newer-upstream run is a compatibility finding, not a reason to discard its failure or update the golden baseline.
- [ ] After a measured new behavior is understood, implement the port, update the relevant layer register/contract/source preparation deliberately, regenerate exact source/rule pins where needed, and rerun old/new controls and visual checks. Change the accepted target in a separate documented adoption commit. Retain earlier baselines for older output contracts.
- [ ] **ORACLE-07:** Add a manual CI/workflow entry first. Later, add a scheduled upstream check only when the harness has a suitable runner, caches and resource limits; discovery can be cheap while real PostGIS runs use an explicitly bounded integration job. Ordinary PR tests use cached tiny fixtures and do not fetch the planet or current live auxiliary datasets.

## Acceptance and handover evidence

Concrete first land-cover oracle cases now exist in [kernel evidence](evidence/landcover-cell-kernel-control-20261023.json) and [land-cover operations](landcover-family-operations.md). Six complete converter-prepared z13 cell groups expose millimetre union-tree differences; one changes polygon-part count. The forced converter optimization stays default off. These captures can isolate numerical kernels, but actual same-input pipeline tests must independently import the original PBF through ABT/Imposm. Do not use the converter's repaired/cascaded WKB as both pipelines' source truth. First version the replay/capture tools and bounded fixtures with the oracle harness; current raw captures and diagnostic helpers are retained locally under ignored `test-output`, with their hashes recorded in the evidence manifest.

The optional [whole-group native worker](native-landcover-union-operations.md) now reproduces all six independent GEOS output WKBs. Add a **singleton/disjoint fast-path oracle** as well: direct GEOS 3.14.1 can retain unsnapped coordinates with grid-size argument 0.001, whereas our existing JTS path adds a precision reduction. Compare actual PostGIS intermediate coordinates and cross-cell near-gap decisions before treating the API's stated precision contract as an observed implementation guarantee. Keep actual dependency versions and input order in this case's identity. Native kernel equality is not independent source-import/cascade equality.

- [ ] WSL readiness and pinned native toolchain proven on this machine.
- [ ] One tiny **real** ABT/Planetiler same-input case passes, including stage/intermediate receipts.
- [ ] A deliberate injected schema/attribute/geometry difference is detected; a failed pipeline cannot publish a passing report.
- [ ] Repeated runs and worker-count changes have measured semantic/order behavior.
- [ ] The fixture suite exercises all required non-contour layers across cases; sparse single cases do not have to contain all 59 layers.
- [ ] At least one reference-complete real regional case passes the stated comparisons or has individually diagnosed failures.
- [ ] Old/new ABT detection demonstrated with two fixed revisions and frozen inputs; accepted baselines remain untouched by detection.
- [ ] Resource reports include preparation, import/SQL, export and bundling, child/native/mapped memory and disk, not only the Planetiler JVM heap. WSL/Windows cross-runtime comparisons identify their environments and avoid unsupported hardware-speed claims.

Upstream references inspected for this plan: [ABT walkthrough at the pinned revision](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/docs/walkthroughs/norway.md), [prerequisites](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/docs/install/prerequisites.md), [test-suite scope](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/docs/project/testing.md), [OSM path/mapping implementation](https://github.com/ReleasableBasemapTiles/abt/blob/7117cab284c90e975eacc3908c583587b3024748/abtv2-tools/abt/osm_data_model.py), and [Microsoft WSL installation/readiness documentation](https://learn.microsoft.com/en-us/windows/wsl/install). Recheck the selected new revision before applying these implementation details to future upstream versions.
