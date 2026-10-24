# Empty-command land-cover repair and country retry

**Completed country retry, 24 October 16:28 UTC:** Land cover v3 has passed supported full publication: **188,178 tiles / 10,619,606 feature instances / zero errors or processing failures**, **1,009,152,000 bytes**, SHA `3e743948f89a51d8815b6716ddd89ae48e2320e1a8f678a163f8606334cb2aea`. There are **10,316,897 polygons / 302,709 labels**. The successful 32-GiB aggregate resource receipt records peak commit **10,631,720,960 bytes** and **2,095.907s** elapsed for generation/controller/QA. The exact former failing tile **z12/x2274/y1012** now contains **117 polygons at extent 4096**, zero empty geometries and zero schema errors. [Publication and exact-tile evidence](evidence/sweden-landcover-publication-20261024.json) verifies all five signed artifacts and preserves the raw tile. This closes the country crash-repair/retry operation; merged-country/native/style/context parity remains open. Scheduling statements below are historical.

**Later scheduling update:** Core v3 hit the host physical-memory floor during the global building scan, so the v2 handoff correctly launched no land-cover worker. [Serial recovery](country-cache-headroom-retry.md) now queues core v4 and land-cover v3 after successful building publication, with the same tested renderer, inputs, options and 24g/32-GiB limits. The repair/test/conservation results below remain valid; the v2 launch plan is historical.

24 October 2026. A bounded SDK encoder component now reproduces the **same `Decoded raw cemetery geometry is not polygonal` exception** as the earlier Sweden failure. The fix passes **203 Java tests** and preserves **every one of 2,181 regional compressed tile payloads**. The full country retry is queued; this is not yet proof that the exact failed Sweden tile is fixed or that country land cover is accepted.

## Defect and correction

The actual SDK command encoder can quantize a valid, nonempty polygon into **zero commands**. Its signed-area decoder then returns the SDK's empty `GeometryCollection`. The experimental shared polygon renderer previously passed that object to a method that accepts only `Polygon` or `MultiPolygon`, throwing the exception. The original C++ `empty-feature` kernel control independently produces no output and leaves its cross-feature tiny-polygon accumulator unchanged. That case is already part of the hashed 280-case original-function fixture and remains covered by the full Java suite.

`CemeteryTinyPolygons.process` now checks **zero command length**, after the existing raw-precision assertion and before decoding. It counts the case as `emptyCommandTileFeatures` and emits no geometry. It does not skip an arbitrary non-polygonal decoded result, nonempty unsupported geometry or a feature with incorrect precision. The strict final extent assertion remains intact.

The new regression checks a real SDK-encoded collapsed polygon, its empty collection decode, an unchanged 257-feature tiny-polygon accumulator/output sequence, the new diagnostic count, incorrect-precision rejection and nonempty point rejection. This is an **encoder component reproducer**, not a captured raw command stream from Sweden tile z12/x2274/y1012. Keep that distinction when interpreting the country retry.

## Completed gates

- [x] Preserve the failed country v1 archive/resource/metrics and first-error tile. No failed output is promoted.
- [x] Obtain a genuine failing component regression against the unchanged profile: `test-output/landcover-empty-commands-red-v3/`, exactly the same append/process exception. Earlier red-v1 and red-v2 attempts are retained: the first used a polygon discarded earlier by full rendering, and the second stopped on a missing new diagnostic key in the old profile. Neither earlier attempt is claimed as the geometry regression.
- [x] Pass **203/203 Java tests**, no skips, with the combined current code overlay. Runtime **61.156 seconds**, **1,451,376,640 peak committed job bytes**, under a 4-GiB aggregate cap. Evidence: `test-output/landcover-empty-commands-green-v1/{command.json,resource.json,stdout.log}`. The production target JAR and active core/building profiles remain unchanged.
- [x] Isolate the production retry artifact to **one changed class** relative to CC5: `CemeteryTinyPolygons.class`. Artifact `test-output/landcover-empty-commands-green-v1/renderer-profile.jar`, SHA **`03d4893f8b3de474aba3887de789772f19401c8bb84d994c5d034a2e5fb35e51`**. The full-suite overlay additionally retains the independently tested military-source class changes; those are not added to this country land-cover run.
- [x] Complete the actual regional upstream-mode family generation, full QA and supported family publication using the isolated renderer artifact: **2,181 tiles / 182,243 instances / zero QA errors**, zero processing/SDK losses. Exact comparison with `regional-24g-v1.mbtiles` conserves every compressed tile coordinate/blob, including feature sequence, geometry and labels. Metadata is excluded from that byte comparison. The 174,262 polygons and 7,981 label instances retain the previous original-comparison limitations.
- [x] Record the regional resource envelope: **2g heap / 4-GiB aggregate cap**, **66.109 seconds**, **2,239,373,312 peak committed job bytes**, sampled minimum available physical memory **18,585,645,056 bytes**, while the independent 32-GiB core and building recovery were active. The regional input contains **zero** empty-command features, so this is preservation evidence, not a claim that it exercises Sweden's failing tile.
- [x] Stage a fresh country work/output/profile and launch the guarded handoff below. Do not call the queued generation complete.

## Full Sweden retry and remaining gates

The retry uses unchanged source SHA **`0c027f16fbb18adad7cdcf32690197c51ebd6440568f167e1e4f74ade1366916`**, immediate country parent **`312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e`**, upstream tags, Imposm assembly/points, PostGIS simplification, GEOS union, Tippecanoe polygon/point grids and land-cover tiny reduction. It retains **24g heap / 32-GiB aggregate cap / four workers**, mapped sorted nodes, the same Sweden bounds and original disk/output/native geometry limits.

Operational paths:

- Handoff, command, request, resource and supervision logs: `test-output/country-family-runs/sweden-landcover-upstream-v2/`.
- Frozen profile and generation/QA work: `test-output/independent-families/sweden-landcover-upstream-v2/`.
- Fresh output: `test-output/candidates/sweden-landcover-upstream-v2.mbtiles`.
- Supported publication: output plus `.family.json`; absent until every generation/provenance/QA gate succeeds.

Handoff **PID 8432** holds the observed core controller **2404** process handle and checks its exact creation FILETIME, rather than polling only a reusable PID. It waits for terminal core v3, then requires its successful supported publication, exact signature, archive identity and all evidence hashes. It also verifies **79 queued input/helper/profile/control pins** and the full regional conservation result before launching one resource-guarded land-cover worker. Failure or missing proof stops the handoff and preserves evidence. Inspect actual processes and `handoff-state.json` before acting on these snapshot PIDs. A new unexpected restart requires a fresh recovery inventory.

- [ ] Observe successful core v3 publication and actual land-cover worker launch. The handoff is only a waiting process until then.
- [ ] Inspect the country's new `emptyCommandTileFeatures` diagnostic and all processing/SDK/source audit fields. If the error persists on a nonempty command stream, retain a bounded exact tile reproducer and investigate that case; do not broaden the skip or weaken precision assertions.
- [ ] Finish full country generation, successful aggregate resource proof, full archive QA and supported family publication. Compare the first-error coordinate with retained data and record any remaining native/reference differences.
- [ ] Assemble the real country with independently verified core/cemetery/building families, conserve opaque layer payloads, verify all 59 layer-ledger rows and review all five styles.
- [ ] Complete the mandatory small original/US-specific/context controls before Europe and planet acceptance. The original regional polygon residuals and military polygon/buffer/order differences remain open.

Static artifacts and receipts are pinned in [repair evidence](evidence/landcover-empty-command-20261024.json). The [unexpected restart recovery](unexpected-restart-recovery.md) is a separate operational event; it does not establish the cause of this geometry defect.
