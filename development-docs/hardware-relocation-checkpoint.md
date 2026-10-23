# Hardware upgrade and repository relocation

Recorded 23 October 2026. Repository: `D:\GitHub\bst-rbt-planetiler`. This supplements the [implementation plan](implementation-plan.md), [building operations](building-ownership-operations.md) and [current checkpoint](current-checkpoint.md). It does not close any reference-parity or full-basemap acceptance gate.

## Verified capacity

Windows reports approximately 64 GiB installed RAM (66,663,564 KiB usable). D: is a 4,000,769,372,160-byte Crucial CT4000P3PSSD8 NVMe volume, with approximately 3.22 TB free before the migration backup. C: is the original 1 TB SK hynix NVMe volume. New large inputs, scratch, archives and logs use D:. The original building job retains its frozen 4 GiB heap, 12 workers, 64 GiB free reserve, 16 GiB scratch and 64 GiB output budgets.

## Completed relocation gates

- [x] Locate the moved checkout and confirm its clean initial revision `1aaef4a`.
- [x] Verify native Osmium, Python/GDAL/GEOS, Java and Node from D:.
- [x] Preserve historical absolute paths with a directory junction: `C:\Users\BlackMoon\Documents\GitHub\bst-rbt` points to `D:\GitHub\bst-rbt-planetiler`. This stores no second copy of the datasets.
- [x] Read-only SQLite quick-check and verification of all 932,615 committed tile digests, every committed evidence hash and all 19 frozen pins pass for the paused 331-owner assembly.
- [x] Check all 512 raw building inputs against original sizes, modification timestamps and download-receipt hashes. These checks preserve the acquisition SHA provenance; they are not a new full rehash of the 276.9 GB payload.
- [x] Copy the complete 6,674,235,392-byte paused database and verify its SHA against the original before modifying assembly metadata.
- [x] Validate pending owner `z5_x10_y11` with the original frozen profile; commit it under the original job signature. This yields 332 committed owners and 942,758 tiles.
- [x] Change only the absolute pin-path namespace in one SQLite metadata transaction. Keep all 19 content hashes, heap, worker count and source mode identical. Preserve the original signature and migration receipt inside `_rbt_state`.
- [x] Reopen with the new signature and verify every committed tile digest again.
- [x] Launch the original manager from D:; it verifies/skips all 332 committed owners and starts owner 333, `z5_x10_y12`.

Manager launch: PID 22224, `2026-10-23T09:09:39.0806462Z`. This is historical identity evidence: inspect the actual process/creation time and current run record before acting on a PID. `progress.json` advances after each completed owner; during the first resumed generation it can still show the old pause snapshot. The manager log and `native-run.json` identify the active stage.

## Evidence and reproducible procedure

The checked-in migration implementation is [relocate-building-assembly.py](../scripts/relocate-building-assembly.py), its transactional helper is [building_relocation.py](../scripts/lib/building_relocation.py), and its regression tests are [test_building_relocation.py](../test/tooling/test_building_relocation.py). It requires a verified paused job, a working old-path alias, unchanged pins, and a fresh record directory. It locks both manager and assembly storage. It rejects non-path setting changes and changed content identities.

Local evidence is deliberately outside Git:

| Evidence | Location |
|---|---|
| Original pause audit | `test-output/building-shards/global-buildings/work/pause-upgrade-20261023.json` |
| Moved-input preflight | `test-output/building-shards/global-buildings/work/relocation-preflight-20261023.json` |
| Migration and full backup | `test-output/building-shards/global-buildings/relocations/20261023-hardware-upgrade/` |
| Completed migration receipt | Above directory's `relocation.json` |
| Pending-owner complete QA | Above directory's `pending-owner.validation.json` |
| Live manager record | `test-data/download-logs/building-shards-run.json` |
| Resumed manager log | `test-data/download-logs/building-shards-20261023T090939Z.log` and `.errors.log` |

Old signature SHA: `f25d5acc8e5c2a9398a77a2ecf14cc87ae4f2385ab4d6394fa4318a8dcd0be7b`. New signature SHA: `3c6db34c32cec1809ee1b7ff50e6326c6e6feaf9d7a74507818c7e162d63963b`. Migration receipt SHA: `f3de7caa95274e2ea759a9962752a2c01cca8a991c4cf6c4ed2deb40fb27a0b4`.

Do not rerun the migration against the active job. It is a deliberately audited one-time transition, not a generic retry command. If a later migration fails, retain its backup, pending receipt and stage records; inspect whether pending ingestion or the signature transition committed before choosing recovery. Never restore a backup over a live writer. Automatic migration chaining is deliberately rejected.

## Remaining work and checks

- [x] Observe the first new owner commit: `z5_x10_y12`, 21 owned tiles, at `2026-10-23T09:13:55.338979+00:00`, bringing the assembly to 333 owners. The following empty owner also commits successfully.
- [ ] Complete all 1,024 owners, final assembly QA and its publication receipt.
- [x] Repository checks pass on D: with 140 Java / 29 Node / 34 Python tests, zero failures or skips. Logs: `test-output/hardware-relocation-repository-suite.log` and `test-output/relocation-python-suite-v3.log`. Repackaged profile SHA remains `747bbfc2c00c06d7cc2bfcdcd99a6bec7c52d71c0d0c97e1d5f708f3766efec5`, identical to the pre-move reproducible build.
- [ ] Complete corrected-mapping Rotterdam/Washington generation, full QA and five-style reference comparisons.
- [ ] Continue the unresolved area/context/generalization work in the [pre-global assessment](pre-global-porting-assessment.md) and [cemetery assessment](cemetery-reference-assessment.md).

Keep the C: directory junction: historical manifests, source receipts and owner proofs still contain C: paths and their exact bytes are part of provenance. Do not rewrite those files in place or weaken signature checks. New measurements use D: and the existing frozen building profile `de890d0a1863816a3d999c6f08b4e440efc1fb8aa40bd9bef452ad6b86163715`; unrelated profile packaging must not replace it.

The first Python suite after the upgrade exposed three capacity fixtures assuming a 1 TB reserve could never fit. Tests now simulate zero free bytes while retaining valid budgets, so they exercise capacity rejection on any volume. No production capacity limit or frozen runner was changed for this fix.

An additional focused rollback test now simulates an SQLite failure on the final signature update and requires both newly inserted provenance rows to roll back too. All five relocation tests pass (`test-output/relocation-transaction-regressions.log`); this adds one test beyond the 34-test full Python suite above. Later diagnostic-only work passes all 30 Node tests and isolates the two historical Tokyo cemetery source changes recorded in the [source difference register](source-difference-register.md).

Latest operating snapshot: 338/1,024 building owners committed at 09:28 UTC, manager still live and error log empty. The [Rotterdam half of the regional follow-up](cemetery-reference-assessment.md) now passes full archive QA and all five style/coverage checks. Washington generation and an exhaustive old/new Rotterdam archive diagnostic remain active. The task above stays open until both regions have terminal evidence. Reference server is recorded under `test-output/comparisons/hardware-resume-reference` (8080); Rotterdam candidate under `test-output/comparisons/rotterdam-mapping-order-control` (8081). Both use the current D: assets/configuration and retain identity records for verified stopping.
