# Owned mapped-file residency and clean-file lease qualification

25 October 2026. Owner: current implementation agent. This advances MC-02/03/05 and CP-03 from the [cache-policy plan](windows-mapped-cache-resource-policy.md). **Production registry integration and an enforcing wrapper remain open.** Existing build launchers, limits and published maps are unchanged.

## Implemented components

`scripts/lib/windows_mapped_residency_v1.py` observes one explicitly owned process through a read-only process handle. It verifies PID, exact creation FILETIME, membership in the specified private job and a live wait state before and after sampling. It obtains working set, private working set, private commitment, shared commitment and page-fault count separately through [GetProcessMemoryInfo/PROCESS_MEMORY_COUNTERS_EX2](https://learn.microsoft.com/en-us/windows/win32/api/psapi/ns-psapi-process_memory_counters_ex2).

The current native qualification is **64-bit Windows build 26200 on local NTFS**. The observer explicitly requires 64-bit Windows build 26100 or newer; older systems and Linux do not receive guessed native counters. Pure logic and mocked error paths test on Linux. Production admission must also validate the actual platform/page geometry; these controls use 4-KiB pages and 64-KiB allocation alignment.

Read-only file leases resolve handle-derived NT paths and bind volume/file ID, size, creation/write time and attributes. New write/delete handles are denied. Each registered view must match the admitted file's actual mapped name and have committed `MEM_MAPPED` pages with both allocation and current protection `PAGE_READONLY`. Private, COW, writable, guarded, missing or mismatched views reject the observation. Process/file changes or API failure discard the result.

The sampler queries bounded arrays through [QueryWorkingSetEx](https://learn.microsoft.com/en-us/windows/win32/api/psapi/nf-psapi-queryworkingsetex). It counts only public **valid + shared + read-only** pages, excluding locked, large or bad pages. [Reserved bits](https://learn.microsoft.com/en-us/windows/win32/api/psapi/ns-psapi-psapi_working_set_ex_block) are ignored. It does not read, lock or prefetch target data. Duplicate file ranges are assigned to one view before querying, including aliases with the same file ID. This can undercount when another alias is resident but the selected alias is not. Partial final pages are excluded. No extrapolation estimates unqueried pages.

**An observation is not policy approval.** The sampler returns `observation-only`, `policyEligible: false` and a source name the candidate policy refuses as trusted evidence. Windows provides no public clean-page flag here, and the file offset of a mapping is not obtained from these APIs. Offsets must come from a qualified, pinned owned producer; arbitrary registry JSON must never grant an exception.

`scripts/lib/windows_clean_file_lease_v1.py` supplies a separate preparation mechanism for **fresh owned intermediate files**:

1. Verify the preparer belongs to its explicit private job and the resolved file is inside its declared work root.
2. Reject old files and directories through a read-only preliminary handle. The file's creation time must be at or after the preparer process's creation time.
3. Open the same identity with read/write rights and `FILE_SHARE_READ`, excluding competing writable handles/sections. Validate its final handle-derived path and local NTFS filesystem before flushing.
4. Call [FlushFileBuffers](https://learn.microsoft.com/en-us/windows/win32/api/fileapi/nf-fileapi-flushfilebuffers) while writers are excluded. This flushes prior buffered file data; it does not infer clean state from reserved page bits.
5. [Duplicate the handle](https://learn.microsoft.com/en-us/windows/win32/api/handleapi/nf-handleapi-duplicatehandle) with `FILE_GENERIC_READ` only, close the writable handle and retain the sharing exclusion. Check that file identity/metadata remain unchanged.

This operation does not request administrator access, change ACLs/attributes, alter file contents or flush an entire volume. Its initial write-capable handle exists only to flush a fresh intermediate. **Flush can block:** a future production wrapper must supervise preparation while memory/deadline polling continues. The current helper does not itself provide that wrapper.

## Actual controls and results

| Control | Result |
| --- | --- |
| Pure/mocked observer, range and ownership tests | 24 passed |
| Pure/mocked clean-lease and sampler failure tests | 16 passed |
| Complete Windows Python regression | **244 passed**, no skips/failures, 116.659s |
| Same 60 policy/observer/lease tests under Linux/WSL | **60 passed**, native subprocess exit zero |
| Original global-building helper/runtime/context pins | **21/21 full SHA checks pass** |

Full Windows regression has actual wrapper/child exit zero, duration **117.672s**, peak aggregate commitment **416,944,128 bytes** under 8 GiB and minimum available physical memory **52,636,688,384 bytes**. Logs are captured directly as binary subprocess output, avoiding the earlier PowerShell stderr formatting ambiguity.

The initial clean-unit attempt has eight test-setup errors from an unnecessary `SimpleNamespace.__class__` assignment. Its log/source are preserved; removing that test-fixture line yields all 16 passes without changing either implementation module.

### Small native process control

A contained 512-MiB job creates a 32-MiB file with three 16-MiB views, including a duplicate. Two source regions are deliberately warmed by the controlled worker. The observer selects **32 MiB of unique file ranges** and finds **24 MiB / 6,144 resident pages**, rather than counting the duplicate twice. Target page-fault count stays **14,329** before/after sampling. Kernel peak commitment is **46,243,840 bytes**.

Actual negative controls reject COW and anonymous/private views, wrong creation time, a different job, an unmapped view and an exited process. A new writer is denied with error 32. A separate file retains a writable section after its writable file handle closes: the read-only lease is still denied with error 32 on this host. The main source SHA remains unchanged. This sharing observation does not remove the need to flush earlier buffered writes before claiming a clean-file lease.

### Actual Java/SDK mapping control

A frozen Java fixture uses the **unmodified pinned SDK `ByteBufferUtil.mapFile`**, then the public JDK `MemorySegment.ofBuffer(...).address()` API to register actual addresses and offsets. It warms the mappings with four workers and records a wrapping 64-bit checksum of one coordinate value per 4-KiB page. Its one fixture class is the only class in its classpath directory; the SDK JAR remains SHA `356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e`.

The first Java control covers 32 MiB. The prepared retained handle refuses aligned `WriteFile` and `FlushFileBuffers` attempts with **access denied, error 5**. New write and delete-intent handles are denied after the writable handle closes. Java can still open/map the file read-only, and all source bytes remain unchanged.

The larger control copies a **9-GiB prefix of the real retained stock node store** into a fresh C: temporary intermediate. A bounded two-worker reader/hash/writer pipeline also reads and rehashes the entire **47,265,405,744-byte parent**, obtaining its expected SHA `4d026618a0298fec6bc45a6467a97b45fd9ce153f1f0f0de72a25f34c4069ea9`. The prefix SHA is **`9689449adb3e569c4663064961004a67121b3e024ce67487250ec57d816c4120`**. Target hashes before/after the native test agree.

| Large native proof | Observed |
| --- | ---: |
| Unique file data | **9,663,676,416 bytes / 9 GiB** |
| Java maps | Nine 1-GiB SDK views plus one duplicate |
| Verified coordinate samples/checksum | **2,359,296 / `13054287689058026402` unsigned** |
| Queried eligible resident pages | **2,359,296**, counted once |
| Query batches / batch size | 288 / 8,192 pages |
| Residency observation elapsed | **0.547s** |
| Java page-fault count before/after observation | **2,391,265 / 2,391,265** |
| Java working set / private commitment | 9,770,246,144 / 187,105,280 bytes |
| Inner 512-MiB job peak commitment | **212,647,936 bytes** |
| Outer 2-GiB wrapper peak / duration | 225,161,216 bytes / **71.094s** |
| Minimum actual host available RAM | **45,329,707,008 bytes** |

The large proof includes the full parent read/hash, prefix copy and repeated prefix hashes; **71.094s is not a build or raw-drive benchmark**. Prefix writing finishes after 13.703s and full parent reading/copying takes 48.984s. Warming and hashing affect cache state. This validates the mmap backing path and coordinate samples, not the complete `LongLongMap.get(nodeId)` API or an OSM-way replay.

The clock is `GetTickCount64()` with **15.625-ms resolution** in this Python environment. The flush records zero elapsed nanoseconds because it completes within an observable tick; do not interpret this as zero flush cost or predict the cost of draining a large build's dirty writes.

The fixture composes its real file lease, owned process and pinned registration into **qualification-only evidence**. The candidate policy accepts it with a **hypothetical** seven-GiB-available host sample and the actual low system commitment. Actual host availability remains above 42 GiB and follows the normal policy path. No real low-memory condition is induced and no production exception is enabled. The 9-GiB pages are measured directly; they are not inferred by subtracting working set and private commitment.

## Remaining implementation phases

- [x] **MR-01:** implement process identity/job checks, separate process counters, duplicate-free range planning and read-only residency observations.
- [x] **MR-02:** qualify actual rejection controls, fresh-file flush/read-only downgrade and the small Java/SDK path.
- [x] **MR-03:** qualify the 9-GiB real-data case, complete source hashes, sampled coordinate values, measurement age and kernel caps; run Windows/Linux regressions and legacy-pin audit.
- [ ] **MR-04:** integrate a trusted production mapping registry and supervised preparation into a **new versioned opt-in enforcing wrapper**. Do not edit old resource helpers or accept an external registry as authority.
- [ ] **MR-05:** finish the identical actual OSM-way/node-lookup replay and qualify C:/D: guard/storage overhead; then prepare a fresh Europe run with full output QA. Existing ABT/family/native/context/style and planet gates remain open.

### MR-04 implementation requirements

Record offsets at the actual Java mapping call using the same offset variable, with public buffer-address access. Bind registration to the frozen producer/runtime, actual command and relevant JVM environment, job token, PID/creation identity and a monotonic registry revision. Publish snapshots atomically. Register unmaps/frees without retaining buffers or performing per-feature registry writes. Recheck registry revision and process/file facts after sampling; reject stale/changed/unknown registrations. Qualify any SDK overlay with complete regional archive conservation before adoption.

Prepare only node files that have finished their write phase. Keep blocking flush work off the memory-polling loop with a supervised helper or controlled thread; preserve the aggregate cap, physical/concurrent reservations, deadline, disk bounds and ownership receipts. If using a helper process, account for the freshness rule: either start it before intermediates are created or qualify explicit ownership/birth transfer. A cross-process lease handoff requires `DuplicateHandle` into the monitor, with no gap in sharing exclusion; an integer handle alone is not transferable authority.

Release leases safely when the worker frees a map or cleans up. The SDK array store deletes its backing file on close, so a retained no-delete lease needs an explicit lifecycle handshake. Sparsearray's retained files have different cleanup behavior. Failure/deadline handling must preserve sources and stop only owned processes.

The current sampler visits a bounded set of registered ranges in input order. A planet-sized store may have hot pages elsewhere, so a prefix scan cannot establish absence of enough cache. Qualify coverage order, early stopping and possibly a resident-address enumeration backend. Keep counting a lower bound without extrapolation; unknown/insufficient coverage must not authorize an exception. Measure guard and sampling overhead on the actual lookup trace. The current 0.547s result is evidence for this host/case, not a universal sampling deadline guarantee.

## Evidence, commands and storage

The [mapped-residency evidence manifest](evidence/windows-mapped-residency-20261025.json) retains exact source/test/Java class pins, native registries/counters, unit failures/successes, regression logs, kernel receipts and the legacy audit. Generated attempt directories are `mapped-residency-unit-v1`, `mapped-residency-native-v1`, `clean-lease-unit-v1/v2`, `mapped-java-clean-small-v1`, `mapped-java-clean-9g-v1` and `mapped-residency-regression-v1` under `test-output`.

```powershell
.tools/geo/python.exe -X utf8 -m unittest discover -s test/tooling -p 'test_windows_*_v1.py' -v
.tools/geo/python.exe -X utf8 -m unittest discover -s test/tooling -p 'test_*.py' -v
wsl.exe -e python3 -m unittest discover -s /mnt/d/GitHub/bst-rbt-planetiler/test/tooling -p 'test_windows_*_v1.py' -v
```

Do not rerun executed native drivers in place. Use a fresh metadata directory **and a fresh C: cache path**, verify the pinned Java/SDK/classes and parent SHA, retain failures and inspect terminal receipts. The large driver is supervised by the unchanged two-GiB `run-windows-large-job.py` with a 600-second deadline and default reserves; its inner job is 512 MiB. All native and regression workers are terminal.

The new 9-GiB temporary file is `C:\Users\BlackMoon\AppData\Local\bst-rbt-planetiler\mapped-clean-9g-20261025-v1\node-prefix.bin`. It remains for inspection; it is not a permanent shared-data relocation. The original C: parent copy and all D: source/published data remain intact. Remove only explicitly owned temporary files after follow-up, verifying resolved targets and closed mappings first. No planet-space admission follows from these controls.
