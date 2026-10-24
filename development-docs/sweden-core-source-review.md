# Sweden core source-defect review and fresh retry

**Later recovery:** The unexpected 13:36 UTC restart interrupted core v2 and destroyed live resource/metrics records. [Recovery operations](unexpected-restart-recovery.md) retain that evidence and start fresh core v3 with the same reviewed source/settings. This document?s v2 launch is historical, not a completed family.

24 October 2026. The first complete-country core generation finished with **two rejected processing failures**, not a memory failure. It produced an unaccepted **1,222,713,344-byte** archive in 1,480.015 seconds, with **14,857,113,600 peak committed job bytes**. Its subsequent diagnostic scan passes **346,896 tiles / 21,953,879 instances**, zero archive errors. Passing that scan does not change the original rejected build or publish it as a supported family.

## Independently established source defects

The complete country source is SHA `312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e`. Failure IDs resolve to these relations:

| Relation | Source meaning | Original assembly result | SDK geometry diagnostic |
| --- | --- | --- | --- |
| 10626307, version 4 | Långskärs naturreservat, protected-area boundary | `prepare-rejected`: `linestrings do not form ring` | `error building multipolygon 10626307: no rings to process after fixing` |
| 20082614, version 3 | Construction multipolygon | `prepare-rejected`: `linestrings do not form ring` | `error building multipolygon 20082614: no rings to process after fixing` |

The retained raw subgraph is **1,762 bytes**, SHA **`d5cddc99e9c38bf7d2fbe71eed9622e2ad4d030be74e372cf4973b3de68f2d89`**, **50 nodes / five ways / two relations**. Node checking and the original component's complete node/member checks pass. The original parser, EPSG:4326 geographic cache codec and `PrepareRelation`/`Build` come from the already pristine pinned Imposm runtime. Actual valid/open-ring controls execute alongside both targets. This is component assembly evidence, not a claim that the complete original country/database pipeline ran.

The initial `osmium getid` request deliberately included both way/relation namespaces because the manifest omitted entity type. Absent way counterparts caused exit one; its failed resource receipt remains failed. The output is used only as a diagnostic subgraph after independent typed/member/node validation, not as a successful production extraction receipt. The raw graph is also retained in Git as `src/test/resources/fixtures/sweden-core-source-failures.osm.pbf`.

## Scoped review and recovery

- [x] Compare the exact complete source graph with actual original Imposm, rather than treating a missing output row or SDK failure as sufficient proof.
- [x] Confirm exact nested SDK diagnostics with a direct SDK probe. The initial 512-MiB probe ran out of heap; the successful 2-GiB probes provide geometry evidence. Preserve these distinct outcomes.
- [x] Add only the two **country SHA + OSM relation + ID + exact recognized GeometryException message** reviews to `config/source-geometry-exceptions.json`. Different inputs, IDs, messages or non-geometry exceptions remain fatal. The original assembler also omits both shapes, so this does not substitute a converter-only drop for a valid original polygon.
- [x] Run **202 Java tests**, zero failures/skips, including an actual-configuration scoping regression. The earlier military change also retains its complete 201-test and 90-Python-test evidence.
- [x] Refresh the source-review-bound dam index in fresh `sweden-v3` paths: **7,810 targets / 13,519 envelopes**, matching original source/profile/mapping/coordinates and review SHA **`fe54afecd6bc774cb3444e81bfde509112c9612e3a2dccf994e453eb0218914d`**. Index SHA **`d40667584c00a3da717068ed06e8e812cd145c7392da3f4bf90ff0aba8413037`**, **1,212,416 bytes**; generation passes a 4-GiB job in 6.015 seconds. The old v2 context is historical and no longer matches the current review identity.
- [x] Start the same country core with fresh v2 work/output and the matching v3 dam context at **13:17:16Z**, controller PID **16976**. Source bytes, profile CC5, 24g heap / 32-GiB cap, four workers, bounds and geometry budgets are unchanged. It is live, not yet accepted; read `test-output/country-core-runs/sweden-v2/run.json` and `work/native-run.json` before acting.
- [ ] Require zero unexplained processing/SDK/partial-assembly losses and inspect the two explicitly diagnosed omissions. Perform full QA and supported publication.
- [ ] Compare the fresh output with the rejected v1 data, explaining any payload difference; do not rewrite the old failed manifest or reuse its archive as a newly generated success.

Records are under `test-output/source-audits/sweden-core-failures-v1`, `test-output/country-core-failure-qa-v1`, `test-output/sweden-core-source-review-tests-v1` and `test-output/dam-context-runs/sweden-v3`. The independent [land-cover encoding defect](sweden-landcover-encoding-failure.md) remains unrepaired and is not covered by these source reviews. Global building archive QA remains independent.
