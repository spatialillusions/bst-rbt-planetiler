# Cache refresh cadence and Europe retry v3

**CR-06 is now active:** fresh Europe v4, tool session **78383**, source baseline **9884cef**. [Observed actual process births, Java arguments, G1 startup and static recipe](evidence/europe-cache-launch-20261026-v4.json) verify startup. No complete core is accepted; revalidate liveness and observe append-only logs. Do not edit captured sources/configs or run concurrent exporter/build tests.

26 October 2026. Europe v3 is terminal and failed; no complete Europe core is accepted. The combination qualified for a fresh capacity attempt is **observer V6 / manager V8 / launcher V11 / controller V6 / core proof V6 / family consumer V7 / merger V6**. No Java/profile/SDK byte or memory threshold changes.

## Confirmed production failure and corrected diagnosis

The actual process inventory confirms all v3 Java/Python workers have ended. `test-output/europe-cache-core-v3-control/state.json` records exit one after **1,721.406 seconds**, with peak aggregate commitment **14,384,386,048 bytes** under 32 GiB. Generation ends after **1,683.578 seconds**, rejecting `invalid-or-stale-evidence: Stale or future sample`.

Its last evidence begins **2.235 seconds before the last host sample**. The original two-second limit correctly rejects it. Physical availability is **8,588,468,224 bytes**, just below the ordinary eight-GiB floor; physical-minus-commit / commit-limit headroom remain about 37.4/41.7 decimal GB. The last Java progress reaches **15 million ways / 3%**, after completing pass1 and pass2 nodes. This is an incomplete capacity experiment, not whole-Europe throughput evidence.

**Correction:** the V4 manager's API default is one second, but the actual V7 production launcher explicitly supplies **0.05 seconds after completion**. The first investigation incorrectly treated the unused API default as the production setting. The previous 0.05-second stress fixture did cover that production interval and reached exactly the two-second freshness boundary. The production failure is consistent with successive long scans plus handoff/refresh delay, not a one-second production idle period. Preserve this distinction when interpreting the experiments below. A shorter refresh interval alone is insufficient.

All four v3 terminal publication proofs match their receipts: generation, controller state, controller memory and outer driver. Receipt replacement does not recur in these terminal records. Generation records zero nested Java descendants and no cleanup errors, but `cacheManagerClosed` is false; process absence establishes termination, not successful sampler cleanup. No partial store may be reopened through SDK writing factories.

A tiny building seam-parent fixture overlaps the final **44.437 seconds**, and its ordinary guard separately rejects below eight GiB physical availability. Preserve its partial archive. Neither run is an isolated throughput comparison. Future exporter tests run separately from capacity jobs.

Forensics: `test-output/cache-refresh-cadence-investigation-v1/result.json` binds copied original sources, terminal receipts and publication hashes. The preceding goal turn is **no progress toward implementation** (retained disk measurements were reported); this turn revalidates terminal state and implements/tests the next action.

## Implementation

The start-anchored manager schedules from operation start, retains the preceding completed observation during a refresh of the same generation and never alters original sample timestamps. Registry change, retirement, producer failure or lost leases invalidate authority immediately. There is at most one live sampling operation; timeout/cancellation never closes another thread's live native handle.

Observer V6 ranks all unique registered chunks with sparse metadata probes that contribute **zero evidence**. It fixes the full-query inventory within the remaining global page budget, then validates every view covering that inventory **before and after** full queries. Workers cannot query/count outside it. Unselected views and unused aliases contribute no evidence. Original public-bit eligibility, unique file-page assignment, clean read-only leases, trusted producer/offset provenance and full time accounting remain required. Before/after selected-view failures return no observation.

Manager V8 defaults to **0.25 seconds start-to-start**, eight query workers and 32 bounded validation workers selected by the existing hardware policy. It supplies **65,536-page batches**, within the observer's original bounded range, to reduce per-batch identity/API overhead. Eight scratch arrays total about eight MiB. The unchanged global query-page budget bounds reservations and concurrent target overshoot. Receipts and independent core consumers require the actual cadence, observer, batch size, worker plan and all terminal publication proofs.

Launcher **V11** uses the manager default rather than retaining V10's inherited explicit .05-second argument. The `FreshEvidence` class AST is identical between the V10 component fixture and V11. Actual V11 CLI controls must additionally assert .25-second execution in both policy metadata and manager metrics. No external command, registry, cache observation, threshold or Java-option injection is introduced.

## Experiments and acceptance

| Retained namespace | Configuration | Result and scope |
| --- | --- | --- |
| `cache-refresh-default-stress-v1` | V5 manager, deliberately slower one-second API default | Actual policy expiry after **2,646 valid hypothetical decisions**. This is not the old production launcher setting. |
| `cache-refresh-selected-stress-v1` | V6 observer/manager, one-second API default | Four-minute decisions complete, but added **1.8s margin gate** rejects measured **1.969s**. No successful final retirement/source audit. |
| `cache-refresh-quarter-stress-v1` | V7 manager, .25s start interval / 8,192-page batches | Five-minute decisions complete; margin gate rejects **1.859s**. **399 observations** retained. Each validates 13/45 views; median before/scan/after **.203/.485/.203s**. Final audit after the gate did not run. |
| `cache-refresh-batched-stress-v1` | V8 manager / V6 observer, actual .25s default / 65,536-page batches | **Pass:** five minutes, **409 fresh observations / 4,498 allowed hypothetical seven-GiB decisions**, maximum measured post-decision age **1.688s**, maximum poll **.125s**. Real expiry rejects; registry retires to idle, all claims/leases close and whole source/target hashes match. |
| `cadence-integration-suite-v1` | V10 CLI / V5 controller and consumer | Eight archive controls/four quota cases pass, but complete regional publication rejects the inherited explicit .05s execution because the consumer requires .25s. Generation/full QA succeed; no `.core.json` publication. Failed artifacts remain. |
| `cadence-integration-suite-v2` | V11 CLI / V6 controller and consumer | **Pass**, terminal session **47073**: actual .25s/65,536-page execution, complete regional archive conservation, cache/independent proof, **871 Windows / 174 Linux helper tests** and all **21 original global-building pins**. |

The successful native stress keeps actual available RAM above **20,040,839,168 bytes**; seven-GiB decisions are hypothetical. Peak aggregate commitment is **9,252,519,936 bytes** under 16 GiB. Both entire 47,265,405,744-byte node files retain SHA `88abdd63764a3799c2b1c2d5bd166e3240e2f278aefcf6e8447e108aa0f18359`. All captured runtime/source pins pass. No full regression, large build or exporter overlaps this final timed phase. The measured margin is finite evidence, not a guarantee against arbitrary long Windows/native stalls or planet-scale inventories.

The initial regional integration failure occurs after draining controller receipts. Its separate immutable publication-failure artifact invalidates those otherwise complete receipts, and no core-family receipt exists. Do not publish or reuse that archive merely because generation/QA succeeded. The failure correctly catches execution/proof disagreement; the new actual CLI assertions prevent repeating this mismatch.

## Frozen qualification evidence

[Qualification manifest](evidence/cache-cadence-qualification-20261026.json) binds **2,719 snapshots / 59,108,383 bytes / 686 verified source/runtime pins**, plus all 21 original global-building pins. Snapshots live under `test-output/cache-cadence-evidence-v1`; failed matrices and the first integration failure remain available. Its attestation-class AST check proves that V11 retains the collector qualified by the loaded component fixture.

The new whole regional core is **70,664,192 bytes**, SHA `11ed5383de2bb2187c1de351b9a86fd42c6430b35122d160162b2b4151e67f33`, matching earlier archives. The complete 59-layer assembly is **466,620,416 bytes**, SHA `5656dfba8997bbd4296cb56973a9fdac1e699dca47234b3d14fe0f3fd7cf7920`: **17,261 tiles / 21,218,879 instances / zero errors**. Core and assembly controls take **77.156 / 20.047 seconds**, with peak commitments **6,047,682,560 / 2,054,402,048 bytes** under 16/8-GiB jobs. These are regional acceptance controls, not an isolated whole-build speedup comparison. The Washington source is the previously declared processing window, not the entire US state. Linux results cover helpers, not a full native Linux conversion.

## Junior implementation phases

- [x] **CR-01 ? Preserve/diagnose actual terminal state.** Snapshot executed V4 manager/V7 launcher/V5 observer/unchanged policy and terminal v3 receipts. Confirm process absence and publication hashes; correct API-default versus actual-launcher attribution.
- [x] **CR-02 ? New bounded implementations.** Start-based refresh, retained original-age evidence, selected-view validation and larger bounded batches are implemented in new versioned modules. Old executed sources remain unchanged.
- [x] **CR-03 ? Focused correctness.** Selected-view observer **23 tests**, final manager **17 tests**, launcher **22 tests**, core proof **15 tests** and family helper **seven tests** pass. Controls include selected-view failures before/after queries, unique coverage, aliases, public flags, cancellation, worker failures/joins, lifecycle/deadlines, original timestamps, missing/wrong execution metrics and final-drain proof requirements.
- [x] **CR-04 ? Native loaded component.** The final five-minute matrix passes its stricter margin, actual original SDK mapping checks, expiry/retirement and full input/runtime SHA audits. Preserve all three earlier failed matrices.
- [x] **CR-05 ? Final native integration.** Suite v2 passes eight byte-identical CLI archives/four quota-admission rejections with actual .25s/65,536-page assertions; full Washington core SHA `11ed5383...`; cache/independent 54-layer proof; full 59-layer SHA `5656dfba...`; Windows regression; Linux helpers; all 21 original global-building pins; frozen evidence. No prepared command or focused pass closes this gate.
- [ ] **CR-06 ? Fresh isolated Europe capacity attempt.** Use fresh work/control/node roots; preserve all failed stores and freeze executed sources. Recheck actual per-volume space, source/profile/context, memory admission and effective JVM settings. The known same-source node size is about 44.02 GiB; a proposed **48-GiB node cap plus 32-GiB C: reserve** requires at least 80 GiB free before launch. This is explicit disk admission, not a memory-policy change. D: output/scratch/other reservations remain explicit. Observe process birth identities and append-only logs, never live atomic receipts. Complete generation and full QA before accepting the core.
- [ ] **CR-07 ? Full objective.** Finish separately qualified Europe building export, largest land-cover unions, 59-layer composition, native/context/style/absence checks and planet disk/memory/long-operation admission. No Europe/global or ABT fidelity acceptance is implied by these component/regional controls.

## Temporary storage retained/reclaimed

`test-output/benchmark-scratch-reclaim-v1` verifies and removes only the completed successful benchmark duplicate `%LOCALAPPDATA%/bst-rbt-planetiler/disk-benchmark-20261025-v1/node-index.readonly.dat`, as the storage handover permits after replay. Its **47,265,405,744 bytes** match SHA `4d026618a0298fec6bc45a6467a97b45fd9ce153f1f0f0de72a25f34c4069ea9`. The original D: stock node, measurement/replay reports, original global-building pins and every failed/partial store remain. Reclamation and its full hash do not overlap the final timed phase.
