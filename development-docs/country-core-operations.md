# Country core generation and supported assembly

**Parallel-water country trial completed:** Core v5 also passes complete generation/QA/publication with the same tile/feature counts. Every country water payload is conserved, and join time falls from 4m57s to 2m33s; [qualification evidence](evidence/water-country-qualification-20261024.json). Two ocean geometry differences prevent full-core byte conservation, so retain v4 as the baseline for supported composition until the [ocean renderer gate](ocean-country-renderer-residuals.md) is resolved. All jobs described as running below are now historical.

**Latest successful baseline:** Core v4 has completed supported generation, full QA and atomic publication: **1,222,717,440 bytes / 346,896 tiles / 21,953,879 instances / zero errors or processing failures**. SHA `c2e495cafe90e940cd39d2acbecd3d7ee39bf2db251b58d69bee46ca2733ae21`; [publication evidence](evidence/sweden-core-publication-20261024.json) verifies all eight signed artifacts. The 32-GiB generation job peaked at **14,692,126,720 committed bytes**. The separate [parallel-water trial](parallel-water-processing.md) now runs core v5 with a newly frozen profile/context; it does not mutate this baseline. Scheduling and rejected-run observations below are historical; source/style/context and complete country assembly gates remain open.

**Current scheduling:** [Cache/headroom recovery](country-cache-headroom-retry.md) supersedes the v3 running paragraph below. Core v3 hit the host 8-GiB physical-memory floor, so fresh core v4 is queued after successful global building publication and 40-GiB available-physical admission. The 24g/32-GiB tier, source/review/profile/dam identities and all runtime guards remain unchanged.

**Current run:** [Unexpected restart recovery](unexpected-restart-recovery.md) supersedes the older v2 running observation below. The fresh v3 controller started at 13:47:50 UTC (PID 2404), with unchanged country/profile/review/dam identities. The v2 output is unaccepted because the restart destroyed its resource/metrics receipts.

24 October 2026. `scripts/build-country-core.py` implements the **54-layer** component needed alongside buildings (one), land cover (two) and cemeteries (two). It uses the complete verified country OSM parent and the original downloaded auxiliary snapshots. It does not claim global geometry closure or original-ABT parity.

## Completed phases

- [x] **CORE-01 — source admission.** Accept only completed country extraction/member-completion receipts, exact input SHA/size, matching planet parent, signed bounds, complete node/required-area/river references, current area rules and unchanged durable preparation evidence. Keep the known six ignored/unmapped Sweden area members explicit; this is not all-relation completeness.
- [x] **CORE-02 — auxiliary/context admission.** Verify **13 manifests / 28 consumed or context files**, including every extracted shapefile member and CRC, six administrative outputs, airport/runway CSVs, Natural Earth, DISDI, physical centerlines, global populated-place index/data identity and global NGA hydrographic/administrative context. Use explicit global index/hydrographic paths, with no regional fallback. The actual Sweden source and matching dam context pass these checks.
- [x] **CORE-03 — bounded controller.** Freeze the packaged profile, SDK, JDK, code/config/mappings, source receipt, auxiliary files and matching source/profile/rule-specific dam index. Sign heap, aggregate commit, threads, sortedtable+mmap, bounds, all profile settings, deadline and disk budgets. Generation and full decoded QA use actual Windows kernel limits and physical-headroom guards. Recheck every identity before publication; reject losses, unreviewed partial assembly, ignored options, missing consumers and failed resource/QA evidence.
- [x] **CORE-04 — native integration control.** Prepare an actual tiny Stockholm-area OSM country fixture with the native extraction/member check, then prepare an actual matching dam index and generate all 54 declared layers using the complete production auxiliary files. Both **4g/8-GiB** and **2g/4-GiB** controls validate **20 tiles / 118 feature instances / 15 populated layers**, with **every compressed tile coordinate/blob identical**. Supported family inspection, unchanged cache reuse and changed-heap rejection pass. These are synthetic source/control results, not native original-ABT comparison or country output.
- [x] **CORE-05 — disjoint assembly.** A real core + regional land-cover assembly conserves all layer payloads and passes **2,185 tiles / 182,361 instances**, zero QA errors, under a 4-GiB job. The core owns all 54 declared layers even where its geographic source has no eligible features; emitted vector metadata lists the 15 populated layers. `rbt:declared_layers` records full assembly ownership separately. This fixes the native control's initial inspection rejection without inventing empty features or dropping ownership.
- [x] **CORE-06 — regression checks.** **87 Python tests pass**, including six new source/consumer/ownership/resource regressions. Four unchanged expanded-slot tests retain their previous full-suite proof and are deliberately excluded while the live Sweden run owns the exclusive slot. Existing Java/Node implementations are unchanged; retain their earlier 199/39 passing evidence.

## Production Sweden run

The validated input is `test-data/extracts/sweden-processing-v2.osm.pbf`, **2,802,062,483 bytes**, SHA **`312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e`**. Its original planet parent is **`bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed`**. After the [two independently reviewed source defects](sweden-core-source-review.md), the matching dam index is `test-data/prepared/dam-context/sweden-v3.sqlite`, SHA **`d40667584c00a3da717068ed06e8e812cd145c7392da3f4bf90ff0aba8413037`**. It matches profile **`cc5ed155f81435167952e5b3c92e14d02f10f7332c348d2f1870c0a76d496183`**, `reference-2026-09`, and current review SHA **`fe54afecd6bc774cb3444e81bfde509112c9612e3a2dccf994e453eb0218914d`**. The historical v2 index does not match the new review identity.

The controller uses the established default core settings explicitly, including Imposm node coordinates, Planetiler multipolygon joining/grids, JTS geometry kernels, Tippecanoe point/line ordering and no experimental native repair or land-cover partition. The separate land-cover pilot retains its named upstream-compatible experimental settings. Preserve this distinction in final provenance and fidelity comparisons.

```powershell
.tools/geo/python.exe scripts/build-country-core.py `
  --input test-data/extracts/sweden-processing-v2.osm.pbf `
  --expected-parent-sha256 bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed `
  --dam-context test-data/prepared/dam-context/sweden-v3.sqlite `
  --output test-output/candidates/sweden-core-v4.mbtiles `
  --work-directory test-output/country-core-runs/sweden-v4/work `
  --heap 24g --memory-mib 32768 --threads 4 `
  --maximum-seconds 43200 --minimum-host-free-mib 8192 `
  --reserve-host-mib 16384 --reserve-other-mib 10240 `
  --maximum-output-gib 32 --maximum-scratch-gib 128 `
  --reserve-free-gib 64 --additional-reserved-gib 80
```

The controller supplies Sweden processing emission bounds `9.75,54.5,25.0,69.6`, zooms 0–13 and exact 54-layer ownership. The planet parent above differs from the land-cover source receipt's immediate country parent: both chains are explicit. Generation is not resumable mid-stage. Existing unverified output/request paths reject reuse; retain evidence and choose fresh paths after failure. Successful output cache reuse requires its complete identical signature, source/evidence/auxiliary hashes and archive hash.

Do not launch this 32-GiB stage alongside the current 32-GiB land-cover stage. The exclusive slot rejects that overlap. The small control was reduced to **2g/4 GiB** with **42 GiB reserved** for the 32-GiB land-cover job plus 10-GiB building allowance, and 16 GiB for Windows: a 62-GiB admission envelope on the measured 63.6-GiB usable host. Retain the original 4g/8-GiB control as data evidence, not the recommended overlapping budget.

Current run/work records are under **`test-output/country-core-runs/sweden-v2`**. The fresh controller started at **13:17:16Z**, PID **16976**, after the [review, diagnostic QA and 202-test gate](sweden-core-source-review.md). It is verified live. Read `run.json`, `command.json` and `work/native-run.json` before acting. Do not launch another writer or edit its pins; include this owned controller/child tree in any workstation pause inventory.

Historical `sweden-v1` records remain intact: handoff PID 18944 failed at 12:16 after land cover; independent controller 3384 ran at 12:22 and rejected two processing failures at 12:47. Its 346,896-tile diagnostic QA passes, but the failed manifest is not promoted or rewritten. The fresh v2 run must independently satisfy every publication gate.

## Remaining country gates

- [ ] **CORE-07:** Complete the actual Swedish core generation and full QA/publication. Starting or queueing the command is not completion.
- [ ] **CORE-08:** Decode counts and zoom coverage for all 54 declared layers. For absent layers, retain source/geography/eligibility evidence; zero features alone is insufficient. Update every row in the [59-layer ledger](sweden-layer-validation.md).
- [ ] **CORE-09:** Assemble the actual country core with validated land-cover, cemetery and building components, preserving every layer payload and per-family geographic/context coverage. Use the supported `.core.json`, `.family.json` and owner-subset receipts. Preserve full owner-tile coverage outside Sweden in metadata rather than claiming every family has identical bounds.
- [ ] **CORE-10:** Complete final archive/schema/source-loss checks, independent original small controls, historical RBT comparisons and all-five-style country review. Diagnose geometry/context differences before Europe; retain mandatory US-specific native cases before planet acceptance.
- [ ] **CORE-11:** Record full country preprocessing, generation, native/private/mapped/resident memory, paging, scratch/output peaks, assembly and QA costs. More RAM does not waive connected-group fidelity or host limits.

Evidence: `test-output/country-core-preflight-v1/auxiliary-inventory.json`, `country-core-native-v1` and `country-core-native-v2` directories, v2 `inspection-recovery-v1/result.json`, `country-core-assembly-control-v1`, and `country-core-tests-v1`. Initial v1/v2 native driver states retain the empty-layer inspection rejection; subsequent read-only inspection and cache controls prove the correction. See the [checkpoint evidence](evidence/country-core-20261024.json).
