# Artifact retention and disk cleanup

User instruction, 26 October 2026: remove old generated files that are no longer needed, especially under `%LOCALAPPDATA%\bst-rbt-planetiler`, and prevent future runs from filling the drives accidentally. This supersedes earlier blanket instructions to preserve every failed run's bulk temporary stores. Preserve useful failure evidence and necessary inputs, rather than all disposable data.

## Current cleanup

One-time audited workspace: `test-output/storage-cleanup-20261026-v1`. It contains the metadata inventory, explicit C:/D: plans, identity-checked native PowerShell executor, small-file snapshots, append-only deletion journals and final volume measurements. The executor deletes only listed files and individually verified empty directories. It uses no recursive deletion, follows no junctions, and rejects protected paths or changed file identity/size/timestamps.

- **C:** 158 obsolete files and 175 empty directories removed; **731,740,077,992 bytes / 681.49 GiB** of allocated scratch reclaimed. Measured free space changes from **49,389,146,112** to **781,129,273,344 bytes** (about 46 to 727 GiB). This initial pass retains the canonical RBT diagnostic node and holds v4 temporarily for duplicate verification. The final pass below removes v4 too.
- **D:** 226 obsolete files and 22 empty directories removed; **305,981,521,160 logical bytes / 284.97 GiB**. Measured free space changes from **1,385,760,772,096** to **1,691,742,597,120 bytes**. Removed data is retired SDK node/feature/multipolygon scratch from old performance/stock/Europe attempts plus one old benchmark write file. Keep actual free-space observations separate from logical-size sums and concurrent filesystem changes.
- Shared/raw/prepared datasets, reference maps, published/candidate archives, native comparison captures, source/runtime versions, reports, meaningful recovery backups and useful join/context databases are retained. All **21 original global-building pins** verify before D: cleanup; final recheck is required below.

The first plan attempt correctly stops when Windows `DirEntry.stat` reports inode zero; fresh `Path.stat` and native file leases supply actual identities. A premature D: invocation stops before mutation because its plan has not finished writing. Both failures/logs remain; the successful D: invocation uses a fresh journal/result namespace. No validation was bypassed to delete data.

**Final pass:** both complete C: node stores match SHA `88abdd63764a3799c2b1c2d5bd166e3240e2f278aefcf6e8447e108aa0f18359` over **47,265,405,744 bytes each**. After verifying/copying all four terminal publication proofs, failure/registry evidence and logs, remove the now-terminal v4 duplicate and its empty directory. Only `europe-core-cache-20261026-v1` remains under the C: scratch root.

**Final totals:** **386 files removed; 725.51 GiB on C: plus 284.97 GiB on D:** (about 1,010.47 GiB overall). C: now has about **772 GiB free**, D: about **1.69 trillion bytes / 1.54 TiB free** at the final D: observation. Actual final measurements are in the result receipts; background writes can change free space. All **21 original global-building pins** and the stable target/approved profile/SDK SHAs verify unchanged afterward. The protected global parent still has all **1,024 committed owners**, unchanged size/mtime and completed state; this is not a new full-archive QA claim.

[Compact cleanup evidence](evidence/storage-cleanup-20261026.json) binds 64 copied audit/plan/journal/result/source files and records the retained canonical stores. Durable project instructions are now in [AGENTS.md](../AGENTS.md).

## Remaining purposes and deletion conditions

| Artifact | Why retained now | Delete when |
| --- | --- | --- |
| C: `europe-core-cache-20261026-v1/node.db` | One canonical verified full Imposm-coordinate node source for the open cache-observer and actual late-way SDK lookup checks | These checks no longer need a full retained node source, or a verified replacement is selected |
| C: `europe-core-cache-20261026-v4/node.db` | **Removed:** complete SHA matches canonical v1; all terminal evidence is preserved on D: | Completed |
| D: `stock-planetiler-europe-v2/tmp/node.db` | One canonical stock-coordinate sparse store for the still-open larger/late-way lookup comparison (NR-06); its distinct encoding is not interchangeable with RBT Imposm bytes | That comparison is complete and no current acceptance check needs the store |
| Current candidate/reference archives and their durable proofs | Required for ABT fidelity, regression comparison and reproduction | Explicitly superseded with verified coverage/provenance and no remaining comparison dependency |
| Older building recovery backups, prepared inputs and larger join/context DBs | Recovery or named source/context/largest-group checks may still need them | The specific recovery/check is closed and canonical replacements are verified |

Old cloned C: residency/refresh/receipt-test stores, stock array/sorted lookup stores and SDK sort spools have intentionally expired. Historical metadata/hashes and commands remain as records, but reproducing an old experiment can require regenerating its discarded scratch from retained inputs. Do not rewrite historical source pins or claim that the deleted data remains present.

## Required lifecycle for future work

1. Identify input/output/scratch roles, an owned generated namespace, peak disk requirements, cleanup owner and any diagnostic retention exception before launch.
2. Keep the producer's inputs/code and data immutable while it runs. Revalidate actual process handles/births or authoritative terminal receipts before cleanup.
3. On success, verify publication, complete QA and all durable consumer dependencies. Remove temporary stores and duplicate copies not needed by that publication.
4. On failure/cancellation, retain the command, source/runtime identities, logs, resource/failure receipts and smallest useful reproducer. Remove bulk non-resumable scratch after these are saved; retain a full store only for a specific unresolved diagnosis.
5. Before deletion, resolve exact owned targets, exclude active/shared/published/required paths, reject reparse traversal and verify metadata/identity. Preserve small necessary metadata separately; avoid rehashing hundreds of redundant GiB solely to delete known disposable copies while a build is active.
6. Journal each deletion, remove only verified empty directories, measure actual free space and record what remains and why. Do not silently prune artifacts required by an accepted archive's proof.
7. Revisit every large retained diagnostic when its named check closes. Default to one canonical necessary variant, rather than creating a new full copy for each short test without a cleanup disposition.

For a future native residency test that requires a fresh file birth, create its temporary copy only after disk admission and delete it once the terminal hashes/evidence are saved. Keep the canonical input; do not retain every fresh copy.

## Verification still to finalize

- [x] Inventory both owned scratch roots without traversing links; exclude Europe v4 during the initial live inventory.
- [x] Apply identity-checked explicit C:/D: file plans and record volume changes.
- [x] Compare both complete C: diagnostic node hashes, and remove the v4 duplicate if equal.
- [x] Recheck the original 21 global-building pins, current profile/SDK identities and protected stores after cleanup.
- [x] Freeze the compact cleanup manifest and [terminal Europe v4 record](evidence/europe-cache-failure-20261026-v4.json); update the checkpoint and persistent lifecycle policy.
