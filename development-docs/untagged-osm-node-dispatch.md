# Avoid unused OSM point processing without losing way coordinates

25 October 2026. The new profile rejects **untagged OSM point features** before tag filtering and layer dispatch. Both isolated and standard offline Maven builds pass **281 Java tests**, and each passes three complete archive comparisons. This qualifies the bounded semantic change; **representative complete regional performance, Linux execution and large-build adoption are still open**. There is no whole-build speedup claim.

## Why this change is valid

The pinned SDK sends every OSM node to the profile in its second pass. Our profile previously allocated a filtered feature/tag map and visited the layer handlers even when the original node had no tags. Every current OSM point output or deferred dependency requires a mapping tag; the point handlers have no output for an empty tag map. Auxiliary sources take their existing branch before this check.

`RbtProfile.processFeatureInternal` now returns when an OSM source is a point and its original tags are empty. **The SDK's first-pass node store is unchanged.** Way and relation processing, member references, area/coordinate precision, native geometry work, source admission and all tagged points retain their existing paths. This does not filter the PBF or remove geometry-cache nodes. In particular, an untagged node that is a polygon/road vertex must remain available to the SDK.

The change is four source lines, including explanation, in `src/main/java/org/releasablebasemaptiles/rbt/RbtProfile.java`. The isolated artifact changes only `org/releasablebasemaptiles/rbt/RbtProfile.class` relative to the already qualified ZoomFilter artifact:

| Artifact | SHA-256 |
| --- | --- |
| Baseline v51 | `79753bd998b5181c0c23a8a69ae5f13c6183474a8da99f56bc10f7e7e5015803` |
| Candidate v52 | `97a8d80d8e9e571368e3983b825c0acf27bbf2b6993f6e37cf79b66a15051c87` |
| Standard Maven candidate | `6d922471d2933852d3207bd8565044bd1636e74fb7340d2616e8a28df66ac279` |

The v51 baseline already contains the earlier predicate optimization. These controls isolate this new dispatch change; they are not a direct comparison against the older Europe profile or the historical supplied RBT archive. Existing published maps, the stable target artifact and running stock Planetiler code are unchanged.

## Completed controls

`UntaggedNodeDispatchTest` adds two integration cases with all 59 implemented layers enabled. The negative case fails if an untagged OSM point materializes tags or requests geometry. The positive case verifies that a tagged hospital point still produces its named POI and that an untagged auxiliary administrative point remains eligible.

The full isolated suite passes **281 tests, zero failures or skips**, with a 2-GiB test heap, two effective JVM processors and a 4-GiB aggregate job. Peak aggregate commit is **2,497,736,704 bytes**. Qualification: `test-output/parallel-stages-development-v52-untagged-node/qualification.json`; resource receipt: `test-output/untagged-node-qualification-v1/resource.json`. Both workers are terminal.

The standard `scripts/Build.ps1 -Offline -OutputDirectory test-output/maven-untagged-node-v1` path independently passes all **281 tests, zero failures/errors/skips**, confirmed from every Surefire XML report and successful resource exit. It uses two effective JVM processors, a 1-GiB Maven heap, the maintained 4-GiB test heap and an 8-GiB aggregate job; peak commit **4,602,437,632 bytes**. The fresh standard artifact preserves the same complete three archive pairs below, with **1,258,545,152-byte** peak control commit under 4 GiB. Standard debug metadata may differ from the isolated artifact; the one-class binary-difference statement applies only to the isolated v51/v52 pair. Stable `target/` remains unchanged.

The actual baseline/candidate builds use identical sources, layer subsets, arguments and four processing/QA workers. Each archive passes complete independent schema/extent/geometry QA. Every coordinate and compressed tile payload, all metadata and the entire archive bytes match between baseline and candidate:

| Complete control | Source coverage | Tiles / feature instances | Full archive SHA-256, equal on both sides |
| --- | --- | --- | --- |
| Mixed raw-tag GeoJSON | 2,203 features: existing 155-feature point/line/area corpus plus 2,048 untagged points; 57 enabled layers, 24 populated | 22 / 854 | `b0f7a1521d4ba598de1c97ad4acfc79d1a9b80880bef2b88331df5020deec8e2` |
| Actual Washington parks PBF | 970 nodes / 27 ways / five relations; **941 referenced untagged nodes** | 10 / 94 | `7734ba9000addc3421eb0b9f852924eefa95ed04af09c85ae8677a16db7ee613` |
| Actual coordinate-precision PBF | 57 nodes / two ways; **56 referenced untagged nodes** | 2 / 4 | `caa11f7a1cfa5842a129b0babc4f5cc505f84e5e7d4f1704f38780f1ee36f7b1` |

Thus the real PBF builds preserve geometry depending on **997 untagged vertex nodes**. Both raw PBFs remain unchanged; pyosmium independently counts node tags and referenced IDs. Their complete outputs are nonempty, so this is not an empty-map equality check. The synthetic fixture requires airport/heliport CSV labels to be explicitly excluded; it does not establish full 59-layer real-source parity. All 59 handlers are enabled in the unit cases, and existing airport/source behavior remains covered by the full suite.

The archive-control job peaks at **1,255,088,128 committed bytes** under 4 GiB. Its immutable driver, every actual launch, full build manifests, QA results, hashes and source references are in `test-output/untagged-node-conservation-v1`. [Frozen evidence](evidence/untagged-node-dispatch-20261025.json) records exact source/artifact/resource identities and retained snapshots. No processing or SDK geometry errors are accepted.

Washington's 94 instances conserve the candidate's prior output; the normal original exporter has 93 in this fixture. Existing clipping/order/extra-instance residuals in [the Washington attribution](washington-park-native-attribution.md) remain unresolved by this performance change.

## Implementation and adoption phases

- [x] **ND-01:** Audit point handlers and SDK node processing. Keep the shortcut inside the OSM branch and restricted to points without original tags; retain all first-pass geometry dependencies.
- [x] **ND-02:** Add no-materialization/no-geometry and positive tagged/auxiliary tests; qualify all 281 tests in an isolated immutable artifact and verify only the intended production class changes.
- [x] **ND-03:** Build and fully verify all three baseline/candidate archive pairs. Count referenced untagged nodes independently and compare every payload, metadata field and entire archive hash.
- [x] **ND-04:** Standard offline Maven passes all 281 tests and repeats all three complete actual-archive conservation controls with its fresh artifact. Both jobs are terminal; the build starts after the stock trial stops, avoiding memory/cache interference with the live benchmark.
- [ ] **ND-05:** Run a complete representative regional core with matching sources/context and worker settings. Record CPU and per-stage time, all layer/source counts, errors and full output conservation. Refresh profile-bound dam context in a fresh namespace. Record cache state and other workloads; a microbenchmark or small startup-dominated fixture cannot establish the full-region gain.
- [ ] **ND-06:** Consider further point dispatch from compiled mapping triggers and rejection of filtered-empty points only with complete mapping/positive/dependency controls. Evaluate eager geometry reads in ineligible land-use branches before attempting a smaller core-specific PBF. Derive full 54-layer input/context closure and compare complete regional core output before omitting any source feature.
- [ ] **ND-07:** Carry qualified settings/artifacts into the next Europe core, then the complete 59-layer family composition and planet admission. Finish Windows/Linux/offline and native/context/style acceptance; this bounded optimization closes none of those larger gates by itself.

Do not edit executed drivers, qualification source snapshots or old profile artifacts. Use fresh namespaces for retries and preserve failed or rejected controls. Keep the [stock engine/storage investigation](stock-planetiler-large-build-investigation.md) separate from RBT schema acceptance.
