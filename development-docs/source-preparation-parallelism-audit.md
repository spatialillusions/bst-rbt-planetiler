# Source preparation parallelism audit

24 October 2026. This is the open PT-06 handover. Geometry, rendering and full archive QA now have bounded parallel implementations; preparation still needs stage-level measurements and the controls below before planet admission.

## Established facts

The installed Osmium is 1.19.1 with libosmium 2.23.1. Its [thread-pool implementation](https://github.com/osmcode/libosmium/blob/v2.23.1/include/osmium/thread/pool.hpp) uses `OSMIUM_POOL_THREADS`, defaults to hardware concurrency minus two, and clamps the result to 1–32. That is a codec/parser pool, not evidence that every command loop is parallel. The [tags-filter implementation](https://github.com/osmcode/osmium-tool/blob/v1.19.1/src/command_tags_filter.cpp) traverses objects and reference sets in caller loops. The current preparation controllers do not explicitly pin the pool environment; historical effective worker counts were not recorded.

Existing completed LC preparation receipts provide useful scale observations:

| Selection | Published PBF bytes | Whole preparation elapsed |
| --- | ---: | ---: |
| Global LC | 14,710,727,881 | 2,856.825s, about 47m37s |
| Sweden LC | 847,747,060 | 88.608s |

These are `completedUtc - startedUtc` from `test-data/extracts/{global,sweden}-landcover-v1.osm.pbf.source.json`. They cover the entire preparation, including checks, and do not isolate CPU, disk or individual loops. They demonstrate completion on real inputs, not acceptable parallel scaling of every stage.

## Implementation tasks

- [ ] **SP-01 — Measure and freeze execution settings.** Add a versioned preparation controller; preserve existing source builders and published manifests. Record explicit codec workers, concurrent jobs, runtime/tool/helper hashes, process-tree CPU seconds, elapsed time, scratch and peak aggregate commit per stage. Include hashing, selection, reference checking and context validation separately. Run on the existing Sweden parent first. A command with a worker setting is not by itself a passing result.
- [ ] **SP-02 — Parallel source selection and context checking.** Identify the actual dominant loops in `prepare-base-osm.py`, `prepare-independent-osm.py`, `prepare-country-osm.py`, `complete-country-members.py` and `check-osm-context.py`. Use bounded independent work for pure tag/relation classification and disk-backed results with ordered reconciliation. Keep a single authoritative dependency closure; retain complete area/waterway relations, transitive members, original IDs, node references and sorted positive-ID requirements. Geographic partitioning without closure proof is unacceptable. Do not replicate a planet-sized ID set per worker.
- [ ] **SP-03 — Parallel auxiliary adapters.** `prepare-vector-adapters.py` currently converts selected GDAL layers sequentially. Implement a new fresh-output producer with process-isolated datasets and bounded independent layer conversions. Preserve the original `-preserve_fid`, EPSG:4326 transformation, geometry type, source layer, field order and spatial index options. Merge into each GeoPackage through one writer; independent packages may execute concurrently within one shared job budget. Never share a mutable OGR dataset between threads. Keep canonical adapters unchanged until the new outputs pass.
- [ ] **SP-04 — Verify adapters completely.** Compare every FID in order, typed field schema/values, null state, CRS and exact WKB against the existing adapter. Check counts, integrity and all selected layers, then run converter/native controls. Add deliberate changed-ID, changed-field and changed-geometry failures. Per-file GeoPackage bytes need not match because metadata/timestamps can differ; feature data must match. Record largest layer/task and assembly duration.
- [ ] **SP-05 — Remaining sources and terrain.** Audit extraction, admin/hydrographic normalization, dam context and contour/peak composition. Parallelize independent files or batches under a common RAM/CPU/disk budget, qualify the final ordered writer, and record the largest indivisible task. Preserve corrected DISDI projection/linearization and original comparison bindings.
- [ ] **SP-06 — Larger-input admission.** Repeat the relevant measured stages on Europe, then use existing global input histograms to bound maximum object/member/tile/component size. An unexplained single-core CPU phase, unknown peak memory or a fail-fast size limit without a demonstrated successful strategy keeps the planet gate closed.

## Test and acceptance procedure

1. Freeze the old preparation recipe and source hashes. Use fresh generated output/work directories and the existing Windows aggregate job guard; do not overwrite published PBFs, canonical adapters or stable `target/`.
2. Run one-worker and parallel controls with the same source and selection. Require the complete semantic object stream to agree: type, ID, tags, coordinates, way-node order and relation member type/ID/role/order. Compressed PBF bytes can differ with codec scheduling; dependency closure and converter output cannot.
3. Exercise lost/duplicate objects, incomplete area and waterway relations, wrong IDs/order, changed projection, worker timeout/failure and partial publication. Failure must close descendants and retain diagnostics.
4. Compare all resulting converter tile payloads and source/native accounting against the qualified country controls. Run the existing archive validator and comparison tools in parallel; sampling cannot approve adoption.
5. Publish per-stage measurements and a checklist result. A measured short ordered writer/publication barrier may remain serial. A substantial CPU loop needs bounded parallel execution and a successful largest-task control.

The currently running Sweden six-native-worker experiment freezes the legacy preparation/controller/native inputs. Documentation and new isolated tools can change; pinned helpers and canonical inputs cannot change underneath that run.
