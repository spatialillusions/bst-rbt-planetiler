# Sweden core: complete uniform-mode delta qualification

25 October 2026. The fresh uniform-mode country core passes complete generation, archive QA and attribution of every changed tile. **The default remains legacy.** Full uniform land cover, 59-layer assembly, original/style/context and scale acceptance remain open. Read [mode/context operations](graph-key-mode-operations.md) and [native recipe qualification](ocean-correction-native-qualification.md) for the underlying correction.

## Accepted evidence scope

Output: `test-output/candidates/sweden-core-v7-uniform.mbtiles`, **1,222,758,400 bytes**, SHA-256 **`2578c4c1e21d3fee613f646f603570406ce8062268a02e3788b051a07eff0935`**. Its `.core.json` is a successful structural/source publication, with parity still false. The complete eight-worker archive scan passes **346,896 tiles / 21,953,879 instances / zero errors**. Actual build mode is uniform, with the exact uniform-mode dam identity in `deferredGeometry.dams.dependencySelection`.

Generation takes **797.5 seconds** under the 32-GiB aggregate cap, with **15,986,823,168 peak committed bytes (14.89 GiB)**. Settings remain 24g heap, four source workers, eight join/water/render/QA workers and two native workers. The prior core v6 takes 814.032 seconds with different ocean/built-up geometry and a different storage/profile context; do not describe this as an isolated performance speedup.

| Complete control | Result |
| --- | --- |
| Every core coordinate against v6 | **346,871** complete compressed tile blobs exact; **25** changed coordinates exhaustively examined |
| Unaffected core layers | Every opaque payload in **52 layers** preserved, including IDs, numeric carriers, attributes and sequence |
| Ocean | **22** changed opaque payloads against legacy; every **138,826** corrected payload matches the independently native-qualified corrected ocean archive |
| Built-up polygons | Three changed OSM-class results: **8/140/81, 8/142/81, 8/145/74**; Natural Earth results remain unchanged |
| Layer-only observer closure | Every **70,131 built-up payload / 70,238 instances** matches the complete uninstrumented corrected core |
| Exact corrected coalescer replay | All three captured OSM groups reproduce the actual commands, IDs, tags and scales |
| Actual binary union trees | All **64,919** operations agree with native topology; **64,918** normalized WKBs exact, one signed-zero difference |
| Independent native final roots | All **three** polygon-only native results match complete corrected decoded geometry exactly |
| Legacy causal replay | Same corrected pre-commands, legacy keys, no native repair: **24/24** trials reproduce old full-core commands; **0/24** match corrected commands; no input mutation |

[Checked-in evidence](evidence/country-core-uniform-20261025.json) indexes 1,097 immutable artifacts, terminal resource receipts and a timestamped actual land-cover process observation. Live state must be polled again; the observation is historical after its timestamp.

The final country proof is `test-output/graph-mode-country-v1/verification-v2.json`. The first analyzer deliberately rejects the unexpected three built-up changes; preserve that failure and its complete comparison reports. The later proof accounts for them with independent controls rather than weakening the unchanged-layer requirement.

## Signed zero and native provenance

The lone raw binary WKB difference is operation **1020** in **8/145/74**. Native GEOS writes `-0.0`, while JTS writes `+0.0`, at double byte offset 991. Both normalized WKBs have 45,688 bytes; only byte 998 differs. A recursive polygon/multipart WKB parse verifies **every ordered numeric coordinate is identical**. Both results are valid MultiPolygons with **2,625 vertices**, area **60.490234375**, equal topology and computed symmetric-difference area **0**. Raw WKB digests remain distinct in evidence; no global comparison rule was loosened.

All final native roots still match exact normalized WKB after the **original polygon-only extraction**. The new fixture tests retain strict whole-geometry, area, vertex-count, ID/tag/scale and no-fallback assertions. Existing six normalized-key fixtures and all original legacy/fallback fixtures are unchanged. `coalescer-fixed-tree-native.json` now has nine fixture cases and records the single signed-zero event separately from raw normalized-WKB matches.

Fresh v22 qualification passes **245 Java tests**, zero failures/skips, and produces the **same entire JAR** as v21: `a47bba2fbd993db75e1dd1ad661a01957946c79520040c650bdfd09660d66918`. These later changes add diagnostic tooling and regressions; production geometry code is unchanged. The current full Python suite passes **127 tests**. Maintained Node code is unchanged from its 45-test storage qualification.

This is native validation of identical binary operands, grid and actual reduction tree. It does not assert equality with GEOS's different whole-collection recipe or with every stage of original ABT. Keep the original/US/style/source-context acceptance register open.

## Observer operation and retained rejected attempts

`qualify-ocean-trace-agent.py` now accepts `--layer builtup_polygon --maximum-features 65536` for a bounded built-up layer observer. Ocean remains the default, capped at 4,096 features; source-repair instrumentation is still ocean-only. Both share the existing four-million-command, 64-MiB frame and 256-MiB aggregate compressed-output bounds. Exact SDK/profile class pins, repaired-output smoke equality, verifier checks and deliberate wrong-class negatives remain mandatory.

Agent output paths now resolve both the repository junction and physical `D:/geodata` output parent. The parent must already exist within generated output. Actual Java controls accept both aliases and reject five invalid cases, including source paths, existing output and missing parents. This is diagnostic-only code, outside the production profile.

Retain these rejected attempts:

- `builtup-tile-trace-agent-v1`: the old lexical path guard rejects the canonical central output path. V2 fixes containment; V3 adds the explicit larger built-up feature cap.
- `builtup-country-trace-v1`: two callbacks exceed the old 4,096-feature limit, so only two of six expected frames are captured. Its archive is **not accepted diagnostic evidence**, even though the SDK completes. V2 captures all six frames with zero failures and **50,931 maximum observed features**, within the explicit 65,536 cap.
- `builtup-native-attribution-v1/roots.resource.json`: the first root verifier requires every binary normalized WKB to match. It rejects the one signed-zero case. The independently recorded representation control and `root-fixtures-v2` retain all binary topology checks and strict exact final-root checks.
- `graph-mode-landcover-v1`: preflight uses a string where the existing reader requires `Path`; it stops before generation. Corrected v2 preflight validates the complete frozen source/parent recipe. No source manifest is rewritten.

Successful built-up capture is `builtup-country-trace-v2/`; exact stage/native/legacy/root controls are `builtup-native-attribution-v1/`. Current default-ocean compatibility, source-repair and wrong-class controls pass in `ocean-source-trace-agent-v6-layer-budget/`.

## Active land-cover trial and recovery

The next serialized primary is **running**: `test-output/candidates/sweden-landcover-v5-uniform.mbtiles`. Its launcher/guard state is in `test-output/graph-mode-landcover-v2/`; managed work is `test-output/independent-families/sweden-landcover-v5-uniform/`; performance work is `test-output/performance/ifamily_landcover_37c955c0efb2/`.

It keeps the accepted country recipe: eight source workers, six join/render/native workers, eight QA workers, **18g heap / 32-GiB aggregate cap**, upstream tags, Imposm segment joining, PostGIS simplifier, whole-group GEOS union, Tippecanoe grid and land-cover tiny-polygon handling. The only intended geometry choice change is explicit uniform graph keys; the new JAR/main/context manifest changes remain signed. It uses the exact existing source SHA `0c027f16fbb18adad7cdcf32690197c51ebd6440568f167e1e4f74ade1366916` and parent `312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e`.

At launch, 57,377,632,256 free physical bytes satisfy the additional 40-GiB admission gate. The primary retains the 16-GiB host/10-GiB other reservations and 8-GiB host free-memory guard. A 4-GiB helper can coexist only with the explicit **42-GiB primary/other reservation**; an 8-GiB helper must wait. Do not overlap another large primary or the full Python suite's real 32-GiB reservation test.

Observe the actual recorded guard/native process handles, not a state file alone. Keep polling through observation timeouts; never restart a writer solely because observation expired. This trial is not resumable mid-generation. Preserve a failed attempt and use fresh paths if a restart is eventually needed.

## Junior phases from here

- [x] **CU-01:** Explicit mode/context signing and regional/native qualification.
- [x] **CU-02:** Full corrected core generation, complete QA and all 25 changed-tile attributions, with strict independent fixtures and 245 Java / 127 Python tests.
- [ ] **CU-03:** Finish the active uniform land-cover publication and resource/source/QA checks. Compare every tile and the entire archive SHA against `sweden-landcover-parallel-v4-six-native.mbtiles`, then use `compare-landcover-threading.py` to check all **81,016 native operations**, input/output WKBs, source/cascade levels and contexts. Attribute any change independently; do not accept valid topology or unchanged counts alone.
- [ ] **CU-04:** Use `merge-independent-families-parallel.py` to assemble the supported Sweden building subset, cemeteries, accepted uniform core and qualified land cover into all **59 base layers**. Require complete per-layer opaque payload conservation and eight-worker whole-archive QA, with explicit individual family coverage/profiles. Preserve source receipts.
- [ ] **CU-05:** Extend preview preparation to verify supported `.merge.json` assembly provenance. `prepare-comparison.mjs` currently requires `.build.json`; do not manufacture a fake ordinary build manifest. Create preview styles/configuration in fresh project outputs, leave supplied assets intact and exclude contours from this base goal.
- [ ] **CU-06:** Compare all five styles over representative urban/coastal/lake/river/rural/mountain cases; complete original/US/source-context and legitimate-absence checks in the country acceptance ledger. Retain the known regional original/candidate residuals and classify snapshot differences separately.
- [ ] **CU-07:** With uniform core bytes stable, qualify an eight-source-worker core run as a separate performance experiment, changing only that setting. Require every payload to match. Continue largest-task/source preparation/CPU utilization and Europe capacity gates before planet; do not repartition union trees merely for speed.

Full corrected core attribution resolves the earlier ocean/coalescer adoption blocker. The global objective remains active; no Europe or planet run is admitted by this country proof alone.
