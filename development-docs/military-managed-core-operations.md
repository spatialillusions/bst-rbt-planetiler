# Managed original military core: operations and handover

**Current assembly milestone:** [Washington's actual four-family output](europe-completion-and-us-basemap-operations.md) now owns all 59 base layers (53 populated), passes **17,261 tiles / 21,218,879 instances / zero errors**, conserves every source Layer payload, and has 30 full-style pairs/five exact repeats. The actual assembly portion of MM-05/DR-08 is complete for this Washington region, not the entire USA. Six-layer source-absence classification and broader US road/shooting/border/native/context/visual residuals remain open. Fresh core/cache controls using the versioned portable JDK resolver preserve the whole qualified core archive.

25 October 2026. **DR-06 and DR-07 are implemented and verified.** A real managed Washington core now uses the raw-derived DISDI source and qualified military-only grid, publishes complete source/native/QA evidence and passes the independent family consumer used by final assembly. It preserves the entire archive from the [direct scoped-grid control](military-scoped-grid-qualification.md). Cache reuse succeeds; changed source/worker settings, ignored actual mode fields and an old profile reject. Both managed recipes also pass a real no-military-area control, producing identical complete archives without opening a native worker.

This closes managed source/native publication adoption. It does **not** close the actual full-US 59-layer merge, broader US original/context/style tests or Europe/planet admission. These remain explicit phases below. US-only acceptance work can continue alongside Europe capacity preparation.

## Recipe, inputs and compatibility

`scripts/build-country-core-parallel.py` adds `--military-mode=legacy|original`, default **legacy**. The existing default profile options/global grids stay unchanged. Explicit `--disdi-path` and `--disdi-manifest` are required together for `original`; legacy mode rejects these new overrides. Original mode selects:

```text
--military-grid=tippecanoe
--military-labels=tippecanoe
--military-cleaner=wagyu
--tiny-polygon-reduction=military
--polygon-grid=planetiler
--point-grid=planetiler
```

`lib/military_core.py` verifies the packaged raw-receipt/scoped-grid capabilities and the exact qualified renderer fingerprint **before reading a large OSM source**. The actual v42 raw-only JAR rejects in 0.109s with a deliberately nonexistent PBF; no candidate/request is created. A unit test also exercises this ordering through the actual CLI. Arbitrary capability markers cannot admit an unknown renderer.

The selected raw package/receipt must match their real path, bytes/SHA, complete ordered layer counts/fingerprints, source/configuration/GDAL/member/arc policy, upstream preparation-manifest hash and canonical UTF-8 preparation signature. The selected package/receipt and preparation/configuration identities enter the managed source inventory/run signature. The old curved adapter remains the legacy default and is untouched. Both source override arguments must appear exactly once and resolve to their signed files; existing repository junction aliases remain valid.

The controller copies and verifies **12 runtime files** under `WORK/military-runtime/`: native helpers/modules, memory helper, kernel/environment locks, Wagyu DLL, GIS Python executable/runtime DLL and both GEOS DLLs. Four bounded workers hash/copy the files after a checked directory skeleton is created. Run pins bind both actual execution inputs and frozen copies. Final family inspection validates the frozen evidence, so later edits to maintained helper source do not erase the old execution evidence. During generation, current inputs still receive stat guards and full end-of-stage hash checks.

Existing completed controllers/signatures are retained. The new controller/helper source hashes are deliberately part of a **fresh run signature**; use fresh work when upgrading. Default option values are conserved, but a code upgrade is not permission to overwrite an old frozen controller or force reuse of its cache.

## Native and independent publication verification

The original recipe retains one process-wide pool of 1–8 workers, each capped at **2 GiB**. Heap, native reservation and overhead must fit the declared aggregate cap before generation. Actual requested join/finish/native counts and water/job-memory arguments are checked independently at publication. Global grids must still be Planetiler, and actual grid/label/cleaner/reducer fields must match the selected recipe.

For each opened session, publication verifies:

- Its directory belongs to the exact signature-derived run, the recorded process has closed, and session/worker completion and profile identity agree.
- Helper/configuration/kernel/GEOS/environment hashes match the signed runtime snapshots; worker counts, request/vertex limits, per-process ceiling and measured peak are valid.
- Every bounded call-log row is in sequence and is a military per-feature/coalesced `wagyu-clean` operation at z9–13, with valid input/output hashes, byte/vertex limits and zero non-grid output coordinates.
- Actual call-file SHA, summary/session/worker counts, final worker response, pool totals and peak concurrency agree. Duplicate sessions, failed sessions, missing evidence and unexpected operations reject.

Session/worker/call receipts and runtime snapshots are durable core-publication artifacts. `core_family.publication_context` repeats verification in the independent family consumer, including source-inventory/preparation signature binding. Cached original-mode output also repeats this gate. Legacy mode retains its existing rejection of unexpected native work.

An exact unopened pool `{completedCalls: 0, workers: 0}` is legitimate in original mode only with zero output cleanup features and all input reducer features accounted for as dropped. This uses actual eligibility counters rather than inventing military features for Sweden.

## Actual managed controls

| Control | Result |
| --- | --- |
| Washington original recipe | **1,506 tiles / 2,759,050 instances / zero QA errors**, all 54 layers owned, 48 active |
| Native work | **393 calls**, two shared bounded workers, complete closed-session/call proof |
| Generation resource proof | **84.641s / 4.66 GiB peak aggregate commit**, under a 16-GiB cap with an 8-GiB heap |
| Whole managed command | 97.609s including inventory/provenance/QA work; cache reuse 5.203s |
| Washington candidate | `test-output/candidates/washington-core-managed-military-v1.mbtiles`, **70,664,192 bytes** |
| Complete archive SHA256 | **`11ed5383de2bb2187c1de351b9a86fd42c6430b35122d160162b2b4151e67f33`**, exactly the direct qualified archive |
| Changed requested workers | Rejected before generation; existing archive unchanged |
| Changed source receipt | Rejected in 0.110s; existing archive unchanged |
| Ignored actual grid/cleaner/worker fields | Each rejected by independent publication verification |
| Stale actual profile | Rejected before touching the deliberately missing PBF |
| Small Stockholm legacy/original recipes | Both **20 tiles / 118 instances / 15 active layers / zero errors**, exact unopened native pool, valid cache reuse and independent family inspection |
| Small-control archive SHA256 | Both **`adda16cf78ab8ac2b652ff21bf62e3b001752d9ab6e1ef7444604949d64d2b12`** |

The managed Washington preparation reuses the same local snapshot and produces byte-identical PBF data, SHA256 `1b90957c5909003728a9f840511dd757b36d0c388ac38670078dc89a57341c38`. Its fresh country receipt verifies complete nodes/required mapped-area/waterway members and explicitly declares finite processing context. A fresh profile-bound dam index has 418 targets / 722 envelopes. No new planet scan or replacement OSM snapshot is used.

Because the complete managed archive equals the direct archive, the preceding exact conservation of **22,869 payloads in 46 active non-military layers** also holds. The six other non-military layers remain absent in this region; see the scoped-grid handover. This is not a new native/visual acceptance for all Washington layers. The Stockholm control is a small fixture, not another full Sweden build.

All **143 Python tests** pass, including eight new source/runtime/native/capability/cache-contract tests. Maintained Java, SDK overlays and Node code are unchanged: the selected profile retains its preceding **267-test qualification in both build paths**, and the prior 50-test Node qualification remains separate. Stable `target/` is untouched.

## Reproduce a managed US core

Use the pinned toolchain, previously verified country input/dam context and fresh work/output names:

```powershell
$work = 'test-output/country-core/washington-military-NEW'
New-Item -ItemType Directory -Path $work -ErrorAction Stop
Copy-Item test-output/parallel-stages-development-v44-scoped-military-grid/profile.jar "$work/frozen-profile.jar"
.tools/geo/python.exe scripts/build-country-core-parallel.py --input test-output/military-managed-us-v1/country.osm.pbf --expected-parent-sha256 1b90957c5909003728a9f840511dd757b36d0c388ac38670078dc89a57341c38 --dam-context test-output/military-managed-us-v1/dam.sqlite --output test-output/candidates/washington-military-NEW.mbtiles --work-directory $work --heap 8g --memory-mib 16384 --threads 8 --join-threads 8 --finish-render-threads 8 --water-union-threads 8 --geometry-native-workers 2 --qa-threads 8 --jts-graph-keys uniform --maximum-seconds 1800 --maximum-output-gib 2 --maximum-scratch-gib 8 --military-mode original --disdi-path test-data/prepared/adapters/disdi-raw-linear-v1/selected.gpkg --disdi-manifest test-data/prepared/adapters/disdi-raw-linear-v1/selected.source.json
```

The controller owns its job guards, measurement directory, complete QA and publication; do not add another competing output writer. Uniform graph keys stay explicit/experimental. A different profile/source/mapping/graph mode requires a matching verified dam context. Repeating the exact completed command tests cache reuse; changing signed settings must reject and requires fresh work/output for actual generation.

## Remaining phases

- [x] **MM-01 / DR-06:** Explicit managed recipe, early packaged capability check, authenticated selected raw-source inventory, actual option forwarding and content-bound runtime/source signature. Preserve legacy defaults and historical frozen producers.
- [x] **MM-02 / DR-07:** Strict complete native-pool publication evidence, frozen runtime, worker/process/aggregate bounds and independent family-consumer verification. Pass actual positive-US and legitimate zero-work controls.
- [x] **MM-03:** Real managed US generation/full QA, exact direct-archive conservation, cache reuse, changed requested worker/source rejection, ignored actual option rejection and actual stale-profile rejection.
- [x] **MM-04:** Complete 143-test tooling qualification and freeze successful/failed diagnostic evidence. Both small managed recipes/cache/family-consumer controls pass and have identical output.
- [ ] **MM-05 / remaining DR-08–09:** Merge an actual full-US 59-layer candidate with the independent building/land-cover/cemetery families; verify every payload/coverage/context and actual merge provenance. Complete wider road/shooting/hydrographic/border/native/style cases before planet acceptance. The family consumer has run here; the new US full-family merge has not.
- [ ] **MM-06:** Continue Sweden ledger/context/largest-group checks and explicit Europe input/resource/throughput admission. These can proceed while US-only acceptance remains open. Follow the [country-to-planet plan](country-to-planet-validation.md); do not extrapolate this small core's peak or elapsed time into a Europe/planet guarantee.

[Checked-in evidence](evidence/military-managed-core-20261025.json) indexes **229 frozen artifacts**, including complete actual commands, preparation/dam/QA/resources, source/runtime snapshots, cache/rejection logs, independent family inspection and full tooling results. The first positive probe rejected literal alias versus canonical source arguments; the corrected verifier compares resolved identities while rejecting missing/duplicate overrides. The second probe exposed a Windows path-resolution race during concurrent directory creation; directory creation/containment is now checked before parallel file work. The CLI negative test initially nested output beneath work and correctly rejected that setup; its original source is retained. None of these corrections weakens data/native assertions. All checkpoint jobs are terminal.
