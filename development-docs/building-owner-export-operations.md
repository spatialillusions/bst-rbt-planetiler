# Verified building owner export for Sweden

**Shared-storage reuse correction:** [Actual Washington export and all-family proof](europe-completion-and-us-basemap-operations.md) restores the exact legacy JDK helper pinned by the completed global parent, versions portable discovery separately and fixes strict canonical manifest/report aliases. All 21 parent pins pass without metadata/data migration; one US owner exports 17,013 exact tiles with full QA/publication. Same-content unrelated files, ambiguous aliases, changed pins/bytes and escaped report destinations reject. Windows and Linux helper tests pass; older frozen validators and producer bytes remain intact.

24 October 2026. This implements the country building reuse part of [SE-01](country-to-planet-validation.md). It reuses already generated global buildings without reading all raw Overture Parquets again. Other country layers, final composition and visual/native acceptance remain separate work.

## Scope and provenance

[`config/sweden-building-owners.json`](../config/sweden-building-owners.json) freezes the parent assembly's canonical plan/signature, original profile `de890d0a1863816a3d999c6f08b4e440efc1fb8aa40bd9bef452ad6b86163715`, raw source-manifest SHA and these **12 z5 owners**: `x16..18`, `y7..10`. Their whole ownership cells cover the Swedish comparison rectangle. The subset is **not clipped to Sweden**, and its metadata reports the actual exported tile-cell bounds. It must not be presented as a complete planet or a complete multi-layer basemap.

The exporter verifies all selected owners are transactionally committed; all original build/QA/metrics evidence, profile/contract/credit identity and zero processing/SDK losses; and all **21 parent pins**. It archives copies of those pinned runtime/config/manifest files. Original per-owner generation evidence stays at its retained global-work paths. Preserve that evidence as well as the new work directory.

For each owner it reads source tiles in zoom/x/TMS-row order, copies compressed blobs unchanged, and recomputes exactly the coordinator's coordinate/length/blob SHA-256 stream. The owner count and digest must match its original committed marker. The destination owner and its marker commit together; a failed owner rolls back completely. Already committed destination owners are verified before resuming.

Source reads are separate bounded queries, **eight rows per page**, with a **32-MiB maximum single blob** checked in SQL before returning it. Every cursor and connection closes before output writes, hashing or caller callbacks. There is no long source transaction or whole-live-database hash. This matters because the parent uses DELETE journals and must keep committing other owners. Busy reads retry briefly. Wall-clock scheduling is not a hard lock-duration guarantee; retain the measured maximum read duration in the receipt.

Both the live partial and intended completed parent filenames are explicitly admitted. A final rename may be followed only when the filesystem file identity is unchanged. Replaced/mismatching parent files, changed source state, changed selected markers or changed code/source pins reject the run. Future parent owners may append without affecting the selected snapshot.

## Commands and files

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-BuildingOwnerExport.ps1
Get-Content test-data/download-logs/building-owner-export-sweden-buildings-v1-run.json
Get-Content test-output/building-owner-exports/sweden-v1/progress.json
Get-Content test-output/building-owner-exports/sweden-v1/native-run.json
```

The launcher starts a hidden exporter and checks for an existing manager. Revalidate PID creation time and command before acting on stale records. Actual launch: **2026-10-24T09:51:34Z, manager 9916**. Current logs/receipts supersede that historical observation.

Output: `test-output/candidates/sweden-buildings-v1.mbtiles`, with its `.build.json` receipt. Staging: the same name plus `.partial.mbtiles`. Work: `test-output/building-owner-exports/sweden-v1`. Preserve `source-owner-snapshot.json`, archived `source-pins`, frozen profile, all native/resource/QA logs and pending publication receipt.

Budgets are **16 GiB output / 2 GiB work / 64+80 GiB reserved free space**, with an 8-GiB host available-memory guard. The Python copy manager uses bounded pages and SQLite caches; it is not inside the validation child's private memory job. Whole-archive Java QA uses **2 GiB heap inside a 4-GiB aggregate commit job**, with recorded kernel admission and completion. Extra heap is unnecessary for byte copying; the [24-GiB policy](host-memory-budget.md) applies to future heavy generation stages.

Successful publication requires complete copied-owner digest verification, finalized actual metadata, whole-archive QA, unchanged parent/implementation pins, and the normal family proof gate. `inspect_family` recognizes this as `verified-selected-building-owners` and records explicit selected-owner coverage. It verifies archived parent pins, the original source-owner markers, resource receipt and every destination tile digest without reopening the live parent. The independent-family merger signs these new validator dependencies and still rejects unsupported partial archives or overlapping layer ownership.

Unchanged reruns verify the archive/proofs before reporting `CACHED`; changed budgets/request/helper pins reject without altering the archive. After interruption, reuse identical output/work/config/budgets to verify/reuse complete destination owners. An incomplete setup or incompatible signature requires fresh versioned paths. Final rename recovery uses the retained pending publication receipt. Never manually overwrite a rejected artifact.

## Verification and remaining work

- Eight owner-export unit/integration tests cover exact copying/resume, source writer commits between every page, whole-owner rollback on payload drift, parent rename versus replacement, per-page blob limits, rectangular coverage, supported receipt scope, altered payloads even after updating archive SHA, and forged resource success.
- Real native control `test-output/building-owner-export-control-v3` copies one actual committed tile from the live parent and passes full QA and family inspection. Unchanged cache reuse passes; changed output budget rejects and leaves the published archive SHA unchanged.
- `test-output/building-owner-export-merge-control-v1` successfully merges that supported owner subset with the 2,181-tile verified regional land-cover family, checks opaque layer-payload conservation and passes complete archive QA. This tests supported composition, not full-country completeness or new RBT parity.
- Initial native v2 control exposed a cached-path string/Path error; it was corrected before country export. Failed attempts remain preserved. The final v3 controls above are the acceptance evidence.
- The Sweden run is **published and validated**: **382,473 tiles / 165,354,929 building feature instances / 3,215,360,000 bytes**, zero QA errors. SHA-256 `d432d84d46776af69caacf38dce693cc100829dfc701d8b88f872263a44f83ed`. Actual cache verification rechecks the whole archive and every owner digest and passes. The final receipt completed at **2026-10-24T10:04:35Z**. Full QA took **598.14 seconds**, with literal kernel job-memory peak **1,399,373,824 bytes** (committed-memory counter, not resident RAM). The export recorded **53,996 successful source queries**, maximum observed wall duration **2.672 seconds**; this is a measurement, not a hard worst-case lock guarantee. See [checkpoint evidence](evidence/sweden-owner-export-20261024.json).

Use the completed archive through the supported family merger and retain its coverage context. A future tighter country tile crop needs its own derivation/conservation proof; it cannot silently reuse whole-owner counts as cropped counts. Build the other applicable core families, supported core-assembly receipts and fresh dam context before calling Sweden a complete basemap.
