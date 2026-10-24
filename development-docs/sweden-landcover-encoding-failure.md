# Sweden land-cover encoding failure and next repair

**Current country retry:** [Serial cache/headroom recovery](country-cache-headroom-retry.md) supersedes earlier v2 queued observations. Core v3 hit the host RAM floor during the building scan; land-cover v2 did not launch. Fresh patched land cover v3 waits for successful global building publication and core v4, with unchanged source/settings and 40-GiB admission headroom.

**Repair update:** [Empty-command repair](landcover-empty-command-repair.md) reproduces the same exception with an actual SDK encoder component, applies the scoped zero-command correction, passes 203 Java tests and preserves all 2,181 regional tile blobs. Fresh country v2 land cover is queued behind successful core v3 publication. The exact failed tile and full country acceptance remain unverified; the earlier failure evidence below remains historical.

24 October 2026. The fresh upstream-compatible Sweden land-cover experiment ended **failed** at **2026-10-24T12:16:06Z**, after **2,608.875 seconds**. Do not reuse its unreceipted archive as a validated family. Original source, profile, commands, logs, metrics and failed output are retained under the `sweden-landcover-upstream-v1` paths in [expanded-memory operations](expanded-windows-memory-operations.md).

## What the evidence proves

The private job cap was **32 GiB**, with a 24g heap; literal peak committed job memory was **14,092,062,720 bytes**, approximately **13.1 GiB**. This is a geometry-processing failure, not evidence that the host needs more RAM. The generation reached tile encoding after native whole-group unions; no whole-group vertex/native-memory limit was relaxed.

The first concrete failure is in stdout at **tile z12/x2274/y1012**:

```text
Caught error postprocessing features landcover_polygon {x=2274 y=1012 z=12}
Raw polygon tile processing failed
Caused by: IllegalArgumentException: Decoded raw cemetery geometry is not polygonal
at CemeteryTinyPolygons.append
```

The experimental shared renderer retains its historical cemetery class name while operating on land cover. The SDK catches that post-processing error and falls back to the raw high-precision feature list. The later strict encoder then rejects **“Geometry scale differs from layer extent”**. Preserve that strict assertion; changing extents or silently accepting fallback raw features would hide the real failure.

The failed background handoff correctly stopped without launching core. Its PID 18944 is terminal and `handoff-state.json` remains failed. The independent core v1 then ran at 12:22 and rejected two source-processing failures at 12:47. [Original assembly/source review](sweden-core-source-review.md) establishes both malformed source rings, retains the failed v1 manifest and diagnostic QA, and starts a fresh core v2 at **13:17 UTC**, PID **16976**, with exact reviews and refreshed matching context. Current records under `test-output/country-core-runs/sweden-v2` supersede old live-PID observations. No core family is accepted yet.

## Repair phases

- [x] Preserve the first-error tile, complete failure chain, failed resource/metrics records and source/profile identity.
- [x] Verify the primary worker is terminal and the handoff did not launch a duplicate writer; start the independent core with unchanged frozen inputs and memory guards.
- [ ] **LC-F01:** Obtain a bounded exact raw-command reproducer for the failing tile. Inspect retained feature-store availability read-only before using any SDK constructor that might truncate files. An empty `feature.db` directory is not proof that reusable sorted data exists. Existing managed generation has no verified resume path for this failure.
- [ ] **LC-F02:** Determine whether signed-area decoding produces an empty collection, orphan rings or another non-polygonal result. Compare the exact command stream with original Tippecanoe clipping/tiny-polygon handling. Do not assume every non-polygonal decode can be dropped.
- [ ] **LC-F03:** Implement the smallest source-preserving correction and an independent failing regression. If the original removes a zero-area/collapsed ring, establish that result with an actual original function/CLI expectation and record the diagnostic count. Do not discard an unsupported shape merely to produce an archive.
- [ ] **LC-F04:** Run all relevant Java/Python/native controls and preserve every **2,181 regional tile blob / 7,981 labels** where behavior should be unchanged. Diagnose any newly changed valid output and ensure formerly matching original polygons are not lost.
- [ ] **LC-F05:** Use a fresh frozen profile and fresh Sweden run/work/output paths. Prefer a small complete-context reproducer first, then rerun the complete country family with unchanged source data and geometry budgets. Any retained-store reuse needs its own source/settings/store/closure proof and tests before it is called recovery.
- [ ] **LC-F06:** Require successful generation, zero unexplained losses, full archive QA and the supported family receipt, then combine it with the independent country core, cemetery and building components. Country/style/native acceptance remains open.

The global building coordinator has committed **1,024 / 1,024 owners** and is running its full assembled-archive QA. This is not yet a published/accepted global family. Keep its 21 frozen pins, active partial archive and independent validator intact; never hash that live partial archive as a static artifact or hold a long SQLite read transaction on it.
