# Whole-group native GEOS land-cover union

Implemented 23 October 2026 for P6/P8 numerical fidelity work. This is an **optional kernel path**, not an accepted default or complete ABT pipeline port. The ordinary JTS output stays unchanged. Related documents: [land-cover family operations](landcover-family-operations.md), [pre-global assessment](pre-global-porting-assessment.md), [actual ABT oracle plan](abt-oracle-and-upstream-regression-plan.md) and [recorded control evidence](evidence/native-landcover-union-control-20261023.json).

## Implemented behavior

`--landcover-union=geos` uses the pinned Windows GEOS 3.14.1 `GEOSUnaryUnionPrec_r` with grid-size argument 0.001 metres. [NativeLandcoverUnion.java](../src/main/java/org/releasablebasemaptiles/rbt/geometry/NativeLandcoverUnion.java) owns one persistent [Python worker](../scripts/landcover-union-worker.py) during the deferred finish stage. It passes each **whole original cell/key group** and each complete cross-cell component in source order. It does not partition, clip, normalize, pre-snap, or independently repair inputs. The Python process reads/writes binary framed WKB, with independent input/result digests and request counts checked by Java. Empty resulting areas can pass through; invalid or non-area results cannot.

The ordinary `--landcover-union=jts` default retains its earlier union/precision-reduction behavior. Existing three/four-argument profile APIs keep that default. `geos` cannot be combined with `--landcover-cell-partition=true`, and unknown modes reject before enabling the join store. The mode is recorded in the build manifest and deferred diagnostics. This native operation changes union behavior only: source import/codec, classification, cascade simplification/MakeValid, area eligibility, labels and tile encoding still use the converter's existing implementation.

ABT's [009 SQL](../vendor/rbt-schema/carto_sql/009_land_cover.sql) invokes fixed-precision `ST_Union` on complete groups. The [PostGIS 3.5.3 aggregate implementation](https://github.com/postgis/postgis/blob/3.5.3/postgis/lwgeom_union.c) collects the rows and calls unary union; its [GEOS adapter](https://github.com/postgis/postgis/blob/3.5.3/liblwgeom/lwgeom_geos.c) calls `GEOSUnaryUnionPrec`. This source inspection supports testing the native kernel; it is not evidence that our complete pipeline matches a live ABT run or that production RBT used this exact PostGIS/GEOS version.

### Precision fast paths must be tested explicitly

The inspected [ST_Union manual](https://postgis.net/docs/manual-3.7/en/ST_Union.html) describes snap-rounded grid output. Our direct GEOS 3.14.1 control nevertheless shows that a single valid polygon can retain unsnapped coordinates on its fast path. The new unit test preserves a rectangle starting at x=0.0003 exactly when unioned alone. Adding a separate precision-reduction operation would change the tested native operation and could alter cross-cell intersection decisions.

The native path therefore records `nonGridCoordinateValues` and `maximumGridDistanceMetres` per request rather than forcibly rounding the output. Binary64 deviations within two ulps are excluded from the off-grid count. All coordinates must remain finite. The JTS default's explicit precision reduction remains unchanged, including its existing seam fixture. The native cross-cell integration fixture uses genuinely overlapping polygons. **A real ABT/PostGIS single-input and cross-cell near-gap oracle remains required** before interpreting this as a production behavior difference.

## Resource and failure contract

- The worker uses [native_memory.py](../scripts/lib/native_memory.py): a Windows Job Object limits each process to **2 GiB committed memory**, independently of the Java heap. This implementation currently requires the pinned Windows GIS installation; Linux support is not implied by WSL availability.
- Each request keeps the existing `max_cluster_vertices` input/output limit (two million by default) and a **64 MiB WKB payload limit** in both directions. Source/result record limits and the whole-cell/cross-cell rejecting limits remain in force. This path alone does not solve arbitrarily large connected global forests.
- Worker startup has a 15-second deadline, each union a 120-second deadline, and shutdown a ten-second deadline. A timeout, unexpected exit, malformed/truncated response, mismatched digest, changed helper, invalid geometry or exceeded limit rejects generation. There is no silent switch to JTS or member removal.
- Java checks the worker and memory-helper hashes at startup and around each request. The worker records GEOS version, C-wrapper DLL SHA, core DLL SHA and environment-lock SHA. The latest two fields were added after the first regional run; the final metadata-only helper revision reproduced all six independent kernel outputs again.
- Worker/session receipts, stderr and an append-only `calls.jsonl` live beside the join database, under its generated `.sqlite.geos` directory. Calls record context, counts, digests, sizes, timing and precision diagnostics. On failure Java retains a bounded whole-input WKB reproducer and request context; the failed source database remains available too. Successful requests avoid duplicating every geometry on disk.
- The measured wrapper includes worker/native process observations. A Java heap figure alone is not a total-memory measurement. Two-second sampling can miss aggregate peaks; use the worker's native peak-commit receipt as additional evidence.

## Verified controls

- [x] Full Java suite: **153 tests, zero failures/errors/skips**, `test-output/landcover-geos-full-java-tests.log`.
- [x] Full Python suite: **41 tests**, `test-output/landcover-geos-full-python-tests.log`; final metadata-only worker update also passes the three direct protocol controls again.
- [x] Literal expected geometry for rounded-contact overlap and hole/island union; repeated requests retain one PID and clean shutdown. The single-polygon fast path preserves exact source coordinates.
- [x] Client budget rejection leaves the worker usable; invalid polygon input rejects with evidence; killing the owned worker cannot publish a result. Direct protocol tests reject oversized frame/count declarations and truncated payloads before unbounded allocation.
- [x] Native profile integration reconciles genuine cross-cell overlap, retains labels and emits clean public attributes.
- [x] **Six complete real cell groups produce byte-identical native WKB to the independently recorded GEOS results**, unlike both earlier JTS grouping strategies. `native-landcover-six-cell-control-v2.json` records final helper/library identities, six exact coordinate checks and 93,294,592 peak native committed-memory bytes. These inputs are converter-prepared geometries, not independent Imposm imports.
- [x] Real Stockholm native generation: full QA, zero processing/SDK errors, one worker handles 382 whole-group requests, and the worker exits normally.
- [x] Same final jar with JTS plus sorted node map: all 1,843 previous tile blobs and the entire archive SHA match exactly.
- [x] Four center-tile probes and two zooms across all five derived land-cover styles compare both modes with supplied RBT. Coverage and served tile bytes are checked. Full-basemap parity remains separate.
- [ ] Run real ABT with independently imported identical PBF and captured SQL intermediates; include empty, singleton, disjoint, near-gap, touching, hole/island and large connected groups.
- [ ] Establish repeated-run/source-order/tool-version behavior and any accepted numerical/feature grouping differences.
- [ ] Exercise globally oversized cell/cross-cell components without changing source context or dropping geometry; keep native time/memory/input limits explicit.
- [ ] Add a deliberately chosen kernel/helper-pin contract to the guarded family runner before exposing native mode there. The current runner still builds the ordinary default; do not smuggle a mode through unrelated settings.
- [ ] Only after these gates, decide on default adoption and performance optimization. Persistent IPC alone does not establish an end-to-end speedup.

## Reproduce a regional diagnostic

Build with `scripts/Build.ps1`, then freeze the exact jar before both runs. Current tested artifact: `4694bb716297910b89d425b8f8e3507acef3b2e05fd7922310e4019d69320daa`, retained at `test-output/landcover-native-control-v1/frozen-profile.jar`. Use fresh run/output names and preserve failed work. Neither the raw planet nor existing reference/candidate archives should be overwritten.

```powershell
. ./scripts/Use-Toolchain.ps1
$env:RBT_PROFILE_ARTIFACT=(Resolve-Path test-output/landcover-native-control-v1/frozen-profile.jar).Path
$env:RBT_HEAP='2g'
./scripts/Measure-Rbt.ps1 -RunId FRESH_NATIVE_RUN `
  --layers=landcover_polygon,landcover_label `
  --osm-path=test-data/extracts/stockholm-landcover-v1.osm.pbf `
  --output=test-output/candidates/FRESH_NATIVE_RUN.mbtiles `
  --bounds=17.4,58.9,18.9,59.8 --minzoom=4 --maxzoom=13 --threads=4 `
  --nodemap-type=sortedtable --nodemap-storage=mmap --landcover-union=geos
```

Validate every output tile using that frozen jar's `ValidateArchive`; inspect processing/SDK/source diagnostics in `.build.json`, native receipts and measured exit code before accepting structural QA. Repeat with `--landcover-union=jts`. Compare both to `stockholm-landcover-v1.mbtiles` with `compare-generated-archives.mjs --require-sequence`. JTS must remain byte-identical; native mode currently differs and its comparison exit is a diagnostic failure, not an accepted equivalence result.

Use the original RBT as a third, older-snapshot target through `compare-mbtiles.mjs`, or the full visual harness. For a family-only view, derive styles by retaining only original `landcover_polygon`/`landcover_label` source layers plus original layers without `source-layer` (background/terrain). Record every removed layer and original/derived style SHA; do not edit the original supplied styles. The actual generated `*-only-v2/source-scope.json` files and the evidence manifest retain these recipes/hashes. Temporary 8083/8084/8085 servers have been stopped after render inspection; older full-basemap comparison servers remain separate.

## Actual regional results and interpretation

Both builds use the same complete selected Stockholm source, source SHA `fad7bc80d90fabbb4ff85c5f1309681f25f70a101314b9b42383e23de3b6a6cc`, bounds and zooms 4–13, with two GiB heap / four workers / sorted disk-backed nodes.

| Run | Archive bytes / SHA | Complete scan | Comparison with previous JTS output |
|---|---|---|---|
| `stockholm-landcover-jts-sorted-v1` | 12,763,136 / `47335cf9462a6486c4e1cc46582518d608b0e1ee375840b5f76d81d31ff072f8` | 1,843 tiles / 178,387 features / zero errors | All 1,843 tile blobs and feature sequences identical |
| `stockholm-landcover-geos-sorted-v1` | 12,771,328 / `3a5ba2fa2425da2b8bf809af15bc2a3cb21a1f0f6ce12b2cc68c714a0a6fdcec` | 1,843 tiles / 178,375 features / zero errors | 159 identical blobs; 170,222 polygon tile-features match, 865 previous / 853 native unmatched; 308 sequence-change tiles |

All 7,300 label features match. At the four fixed center tiles, native exact polygon-path matches improve from 80→82 at z9, 117→119 at z10 and 46→47 at z12; z13 stays 65. Pair counts, same-attribute counts, unmatched counts and distance statistics are unchanged. This is sparse diagnostic evidence, not a statistically justified fidelity gain or proof of identical source identity.

In the 768×768 derived-style renders both modes have the same changed-pixel counts against RBT: z9 TOPO 53 / DARK 10 / LIGHT, BROWN and GRAY zero; z13 TOPO one / the others zero. Antialias differences are excluded at threshold 0.1; different PNG hashes can still have zero counted changed pixels. Only land-cover styles/background/terrain are present, and some lower-zoom styles show little land cover. These results cannot stand in for complete basemap or broad global validation. TOPO reference/candidate views at both zooms were visually inspected.

Measured generation is **43.54 seconds JTS / 64.55 seconds GEOS**. Java peak working sets are 1,833,910,272 / 1,652,850,688 bytes; observed native peaks 10,797,056 / 100,761,600 bytes; sampled aggregate peaks 1,925,685,248 / 1,734,115,328 bytes. Native's own regional peak commit is 92,323,840 bytes. All measurements overlap other work/caches and do not establish a hardware advantage or matched RBT benchmark. The default stays JTS while numerical and broader performance gates remain open.
