# Europe preparation, measured thread budgets and handover

**Completion update:** [EC-01–10](europe-completion-and-us-basemap-operations.md) verifies all 21 recovered ways/1,124 nodes and exact overlap. Separate Europe completion has merged the source and passes zero-missing-node checks; full area/waterway publication/cache checks are live at `test-output/europe-completion-admission-v1`. The older supplement-running/tooling-limitation notes below are historical. Washington family/style controls and 170 Python / both 268-test Java builds pass; EP-05 source publication and EP-06 geometry admission remain open.

**Recovery update:** [EM-01–07](europe-member-recovery-handover.md) supplies the new tested batched area/waterway diagnostic and strict completion-command adoption; the earlier tooling limitation below is historical. All 167 Python tests pass. The actual 8-GiB recovery job reproduces all 21 gaps and matches all three original parent relations; native ways/nodes recovery is live. Source publication and EP-06 generation admission remain open.

**Latest, 25 October:** extraction and node-reference checks finished; the supervisor is terminal at 08:56:13 UTC. The preserved 42,914,522,479-byte staging PBF has SHA `0d08b5b8c9855e0b9a67d577d34c316cbc42f8f1becdd06dbffba53ee50bd06d`, 4,064,169,291 nodes, 495,174,238 ways and 8,726,461 relations, with zero missing node references. Required-member audits rejected publication: area relations 21396460 and 21396535 share missing way 1559121277; waterway relation 10755270 lacks twenty ways. EP-05 remains open. The existing supplement diagnostic explicitly requires zero area gaps; implement and test a bounded batched area/waterway inventory, verify members against the identical planet, then merge/recheck only after a complete authenticated supplement. An absent object in the original planet needs its own source-quality disposition; never invent data or remove a required member to pass. Do not repeat the already verified extraction. The older running observations below are historical. Fresh core/family thread defaults are now [hardware-selected and frozen](hardware-portability-and-offline-plan.md); the explicit settings of the completed Europe source job are unchanged.

25 October 2026. **Europe source preparation has started from the existing September planet**, with an explicit 16-thread native I/O pool and 16-GiB per-stage aggregate commit cap. This admits extraction and node/required-member audits; it does not admit complete Europe geometry generation or establish Europe parity. The 20-logical-processor user's requested higher-thread experiments are complete and preserve every output byte.

## Measured thread choices

Hardware reports an Intel i5-13600K, **14 physical cores / 20 logical processors**, approximately 63.6 GiB usable RAM. Select thread budgets separately for each operation. Twenty runnable tasks are not automatically faster than sixteen; parsing, compression, geometry, database commits and memory access have different constraints.

### Native source preparation

`prepare-country-osm.py --io-threads N` now explicitly sets `OSMIUM_POOL_THREADS=N` and `OSMIUM_USE_POOL_THREADS_FOR_PBF_PARSING=true` in the child environment, recording both settings in the run signature. Valid values are 1–32. Omitting the option preserves the existing environment/signature shape; defaults are not globally rewritten. Native PBF I/O/parsing thread pools are documented by the [libosmium manual](https://osmcode.org/libosmium/manual.html).

Four real complete smart extractions use the same **278,085,082-byte Washington input**. Every resulting PBF has the same SHA256, **`1b90957c5909003728a9f840511dd757b36d0c388ac38670078dc89a57341c38`**, and passes actual node and required mapped-area/waterway member audits. Actual process thread counts and CPU time are sampled through Windows; counts include support threads, not just pool workers.

| Requested I/O threads | Extraction elapsed | Peak committed memory | Maximum observed process threads |
| --- | --- | --- | --- |
| 2 | 12.031s | 3.82 GiB | 8 |
| 8 | 7.031s | 3.83 GiB | 14 |
| 16 | **6.516s** | 3.84 GiB | 22 |
| 20 | 8.031s | 3.83 GiB | 26 |

Exact cache reuse passes; changing the recorded thread count rejects reuse without changing the PBF. **Choose 16 I/O threads for the Europe preparation trial.** Timings are single warm-cache measurements with monitoring overhead, not a Europe runtime prediction. These controls are in `test-output/europe-io-qualification-v1/`.

### Converter source-thread budget

Three actual managed 54-layer Washington core builds use the same packaged profile, input, auxiliary snapshots, geometry options and other worker counts. Only `--threads` changes. Join/finish/water workers remain eight, native workers two, heap 8 GiB and aggregate cap 16 GiB. All outputs have **1,506 tiles / 2,759,050 feature instances / zero QA errors**, the same 393 native calls, accepted family provenance and the identical entire archive SHA **`11ed5383de2bb2187c1de351b9a86fd42c6430b35122d160162b2b4151e67f33`**.

| Source-thread budget | Generation elapsed | Peak committed memory | Sampled total CPU |
| --- | --- | --- | --- |
| 8 | 94.672s | 5.02 GiB | 617.05s |
| 16 | **78.766s** | 5.98 GiB | 842.52s |
| 20 | 78.484s | 6.13 GiB | 909.09s |

Sixteen is 16.8% shorter elapsed than eight in this trial. Twenty is only 0.36% shorter than sixteen and uses more CPU/memory; that small timing gap is not evidence of a general advantage. **Use 16 for the next explicit larger core trial**, while retaining the existing default of four. The controller now admits 1–32 source threads, subject to all unchanged memory/worker/source/publication gates. Revisit the choice with actual Europe measurements; source size and different stage balance can change the optimum. Complete commands/resources/archives are in `test-output/core-thread-qualification-v1/`.

### Largest retained water and land-cover work

Thirty-two largest retained Sweden water components, selected by total stored WKB bytes, are replayed with the **exact recorded production profile and uniform graph-key mode**. Their largest input has **360,697 vertices**. Serial reference and 8/16/20-worker runs preserve all ordered WKB hashes; all **128 resulting geometries** are valid.

| Water union execution | Elapsed | CPU |
| --- | --- | --- |
| Serial reference | 34.381s | 41.67s |
| 8 workers | **10.090s** | 51.03s |
| 16 workers | 10.120s | 60.28s |
| 20 workers | 9.986s | 62.36s |

The higher counts provide no material gain here. Keep **eight water-union workers** for the next core trial. Replay uses a 2-GiB heap inside a 4-GiB job; peak aggregate commit is **2.10 GiB**. Queue limits are preserved, including the separately loaded incoming component. No new spatial partitions, altered reduction tree or smaller union operands are introduced.

The maintained replay launcher had stale positional source indices after a previous helper-list insertion: it selected a JSON file as a Java compilation input. It also did not bind the actual production profile/graph-key choice. It now explicitly compiles only the replay helper against the checksum-matched production JAR and SDK, configures/records the actual graph mode and runs the packaged union implementation. The previous launcher is retained in `test-output/europe-water-replay-repair-v1/`. This is a diagnostic repair; production geometry code is unchanged.

Separately, an audit verifies **every 81,016 hashed native calls** from accepted Sweden land cover. Largest actual native input: **779,660 vertices / 12,995,516 bytes**. Highest worker commit: **261.09 MiB**, under its 2-GiB ceiling; maximum recorded group task is **24.714s**. All six worker sessions are complete. This audits existing accepted execution rather than rerunning land cover. These observations do **not** bound Europe's larger forests/water groups or justify truncating an oversized group. Preserve rejection if a real Europe task exceeds its budget, retain its source and implement a qualified fix.

The water replay is in `test-output/europe-water-largest-v1/`; the land-cover audit is in `test-output/europe-landcover-capacity-audit-v1/`.

## Europe source definition and admission

`config/europe-validation.json` freezes the same original **94,983,340,321-byte** planet, SHA **`bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed`**. Launch-time size/time/path identity matches its previously byte-verified checksum cache; no replacement OSM download is used. Existing RBT auxiliary snapshots remain the conversion inputs.

The downloaded [Geofabrik Europe selection outline](https://download.geofabrik.de/europe.poly) is frozen as `config/regions/europe-geofabrik-20261025.poly`: **2,924 bytes / 116 coordinates**, SHA **`1244bf7b4ba17f46a90437e697f3642a85aecf4a576c65aaaac159f6a6e4aafa`**. Source URL, retrieval and response metadata are retained. Geofabrik describes these as [extract selection polygons](https://download.geofabrik.de/technical.html), not administrative boundaries. RBT's administrative auxiliary sources are unchanged.

| Envelope | West / south / east / north |
| --- | --- |
| Frozen selection outline | `-32.683233,29.635548,46.75348,81.47299` |
| Processing rectangle | **`-34,28.5,50,83`** |
| Comparison interior | **`-33,29,48,82.5`** |

This deliberately uses a wider rectangle for context, including neighboring parts of Africa/Asia. It is the stated Europe validation envelope; it is not a claim of every geographical definition of Europe or all European Russia to the Urals. Complete required members can reach farther outside the rectangle, and global rank/dissolve/containment closure remains unproven.

Preflight finds **1,685.93 GiB free disk / 49.34 GiB available physical RAM**. Admission budgets are:

- 16-GiB aggregate committed memory per private native stage, including its descendants; 16 I/O threads; 8-GiB system-available-memory stop guard.
- Maximum 64-GiB prepared output, 128-GiB work and 16-GiB context database; 64+80 GiB free/concurrent-job disk reservation. Output/work/free-space guards run throughout.
- Six-hour combined deadline, source/configuration/helper/tool identity guards, and immutable source/successful extraction checkpoint for recovery.
- Source preparation overlaps only the two explicitly bounded 8-GiB Java qualification helpers: their caps plus the 16-GiB preparation stage and 16+10-GiB host/other allowance total **58 GiB**, below usable RAM. No 32-GiB heavy test/build overlaps this combination.

Complete geometry generation will need a separate admission using actual source counts, measured largest groups, full source-family inventories, building coverage and scratch/output bounds. The prospective 44-GiB exclusive tier is not adopted here.

## Live job, verification and recovery

The supervisor's immutable executed command is `test-output/europe-source-admission-v1/launch.json`. Actual stage pointers are:

```powershell
Get-Content test-output/europe-source-admission-v1/launch-state.json
Get-Content test-output/extraction/europe-v1/native-run.json
Get-Content test-output/extraction/europe-v1/extract.stderr.log -Tail 12
```

These are observations, not authority to restart or stop a reused PID. Revalidate actual process command lines/creation times and the current tool/process handle. A transient polling error does not mean the writer stopped. Do not start a duplicate or edit pinned source/configuration/helper bytes while it runs.

The supervisor samples actual native CPU/thread/working-set and host available/committed/pagefile usage every approximately five seconds into `telemetry.jsonl`. Source-stage kernel receipts remain authoritative for enforced limits and stage completion. Supervisor and controller overhead are outside each private native worker's cap and remain covered by host reservations.

The target is `test-data/extracts/europe-processing-v1.osm.pbf`; the physical path is under `D:\geodata\projects\bst-rbt-planetiler\inputs\extracts`. Native staging/checkpoints/logs are under project outputs. The source cannot be used as a published verified input until node, mapped-area and waterway member checks pass and a complete `.source.json` is published. Smart extraction's three passes alone do not prove arbitrary transitive completeness; see the [same-snapshot recovery workflow](country-member-completion-operations.md). If audit fails, keep the rejected staging/checkpoint, recover only from the same planet and revalidate. The current bounded supplement helper may need a separately tested larger/batched tier if actual missing counts exceed its limits.

Resume the maintained preparer with the **identical recorded command** only after verifying the old writer is terminal. A verified extraction checkpoint can be reused, with audits repeated. An interrupted unverified extraction requires fresh work/output. Never delete evidence, change checksums or drop required members to force progress. Executed generated drivers are immutable; copy to a fresh namespace for a new experiment.

## Junior phases and acceptance

- [x] **EP-01:** Freeze and verify the same planet identity, Europe outline, processing/comparison bounds, data locations and source-stage resource admission.
- [x] **EP-02:** Qualify 2/8/16/20 I/O settings through actual native thread/CPU observation, exact complete-source bytes and node/member audits; verify unchanged cache and changed-thread rejection.
- [x] **EP-03:** Run complete managed 54-layer converter controls at 8/16/20 source threads; require full QA, native/source/publication checks and the identical complete archive.
- [x] **EP-04:** Replay largest retained water tasks with exact production profile/graph mode and serial/8/16/20 ordered geometry conservation; audit every accepted Sweden native land-cover call/limit. Record the limits of these country observations.
- [ ] **EP-05:** Finish current Europe extraction, actual object/member audits and any same-planet dependency recovery. Verify final source publication/cache before consumers run. A running stage is not completed input.
- [ ] **EP-06:** Admit the complete Europe family workflow using real source volume and measured geometry/scratch limits. Pin profiles/options, global name/admin/auxiliary contexts, matching dam context, complete building-owner selection and per-stage budgets. Keep heavy families sequential where needed.
- [ ] **EP-07:** Generate core, land cover and cemeteries and export validated building coverage; merge every applicable base layer with complete opaque-payload conservation and streaming parallel QA. Preserve each family's true footprint/context.
- [ ] **EP-08:** Compare Swedish interiors against the existing country output; diagnose material context changes. Add central-European density, Alps, complex coastlines, islands, border/seam mosaics and five-style cases. Explain every source loss/repair/residual and derive planet admission from measured behavior.

Both current Java build paths pass **267 tests** and recreate their unchanged production JAR hashes; **145 Python tests** pass. Node production/tooling is unchanged from its prior 50-test qualification. Complete benchmark/qualification evidence and a timestamped live-source observation are indexed in [the checked-in admission evidence](evidence/europe-admission-20261025.json). Live logs/state/partial output are deliberately excluded from a frozen completed-artifact manifest. Europe source completion, complete Europe basemap and final RBT/planet acceptance remain open.
