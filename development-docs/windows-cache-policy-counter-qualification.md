# Windows cache-policy counters and decision qualification

25 October 2026. Owner: current implementation agent. This completes the global-counter and pure-decision foundation for [MC-01 through MC-09](windows-mapped-cache-resource-policy.md). **No enforcing wrapper or production policy adoption exists yet.** The old 8-GiB availability guard, job limits, source pins and published data remain unchanged.

## Implemented behavior

New versioned module: `scripts/lib/windows_cache_policy_v1.py`. Existing launchers do not import it. It loads Windows APIs lazily, makes no network requests and changes no OS settings. Its pure decision logic imports and tests on Linux; its native collector explicitly rejects unsupported operating systems.

The collector uses the documented [GetPerformanceInfo](https://learn.microsoft.com/en-us/windows/win32/api/psapi/nf-psapi-getperformanceinfo) and [PERFORMANCE_INFORMATION](https://learn.microsoft.com/en-us/windows/win32/api/psapi/ns-psapi-performance_information) layout. It converts system commitment from pages into bytes. Physical totals must agree with `GlobalMemoryStatusEx`; availability is the lower of the two sequential API observations. Page-size validation, counter consistency, bounded arithmetic and monotonic sample intervals are explicit. API failure raises an error rather than supplying partial counters or a pagefile-field fallback.

[MEMORYSTATUSEX pagefile fields](https://learn.microsoft.com/en-us/windows/win32/api/sysinfoapi/ns-sysinfoapi-memorystatusex) can be process-limited. They are not used to compute system commitment. Likewise, the system-cache counter does not establish owned clean file residency. Working set, private commitment, immediately available RAM and system commitment remain separate concepts; the collector does not subtract working set and private bytes into a claimed file-cache size.

Candidate decisions are deterministic:

| Condition | Decision |
| --- | --- |
| Malformed, inconsistent, future or older-than-two-second host evidence | Reject |
| Physical availability below 2 GiB | Reject regardless of cache |
| Physical availability at least 8 GiB | Normal path; independent ordinary guards still apply |
| Availability from 2 GiB through less than 8 GiB | Require every condition below |
| Physical RAM minus system commitment less than 16 GiB | Reject exception |
| System commit limit minus system commitment less than 16 GiB | Reject exception |
| Missing, unsupported, unverified or stale cache evidence | Reject exception |
| Cache evidence not bound to the expected owned-job identity | Reject exception |
| Fewer than 8 GiB of verified unique immutable-file resident pages | Reject exception |

The extra system-commit-limit check is conservative in addition to the physical-RAM headroom requirement. Exact threshold equality is tested. Boolean, float, string, negative and overflowing numeric inputs are rejected. Cache verification flags must be actual `True`, not integer/string substitutes. Both host and cache evidence age from the start of collection, preventing a long collection from appearing fresh merely because it just finished.

**A cache dictionary is not proof by itself.** This module has no residency collector and no command-line admission option. Synthetic cache attestations exercise the decision algorithm only. A future enforcing wrapper must construct evidence from its trusted ownership/mapping collector; it must never accept these flags or byte counts from user-supplied JSON/CLI input. Pure `allowed` results do not authorize a build or replace reservations, kernel limits, process ownership, disk limits or deadlines.

## Verification results

- **204 Windows Python tests pass**, including the 20 new policy tests. Full suite: **118.814 seconds**; wrapper receipt completes with child exit zero in **120.203 seconds**, peak aggregate commit **416,260,096 bytes** under 8 GiB and minimum available host memory **52,539,076,608 bytes**. Existing actual job admission, aggregate-refusal, heavy-slot and orphan-cleanup tests remain covered.
- **20/20 new policy tests pass separately on Windows and Linux/WSL**, with actual subprocess exit codes zero and no skips. This establishes portable decision logic, not a Linux resource collector or full Linux build.
- A real **512-MiB Windows job** passes the live counter control with a touched **64-MiB** allocation. Its kernel peak is **77,873,152 bytes**. System commitment limit stays **72,555,843,584 bytes** before/inside the small job, while the actual kernel aggregate job limit is **536,870,912 bytes**. The commitment counter rises by **67,244,032 bytes** from the in-job baseline during allocation and returns afterward. This is a bounded observation on an otherwise lightly loaded host, not an exact general per-process attribution method.
- The live control records pagefile diagnostics separately. On this host the aggregate job does **not** reduce those diagnostic values; do not claim a discrepancy was observed merely because the API permits process limitations.
- **2,000 live counter samples** take approximately **0.094 seconds** with tracing enabled, retain **2,048 Python bytes** and peak at **3,648 traced bytes**. Bindings/structure types are cached rather than recreated on each poll. This does not measure the future residency collector's overhead.
- A live normal-availability decision passes. A separately labelled hypothetical 7-GiB-available fixture rejects without cache evidence. The control does not lower actual host availability to test boundaries.
- **All 21 recorded global-building code/runtime/context pins pass full SHA checks**, using four hash workers. This is not a repeat hash of the large building archive. Existing source/runtime/resource files and the stable profile are not changed by this work.

The first 19-test run is preserved with its exact source snapshot. The final test revision adds native API failure propagation coverage. Windows PowerShell's original redirected `unittest` stderr is formatted as `NativeCommandError` and its outer shell reports exit one, despite the full wrapper receipt/child exit zero and `204 tests ... OK`. Preserve that log rather than rewriting it. The fresh final-unit driver writes subprocess output directly to binary logs and records actual Windows/WSL exit codes zero; this removes the logging ambiguity for the new module.

## Commands and evidence

```powershell
.tools/geo/python.exe -X utf8 -m unittest discover -s test/tooling -p test_windows_cache_policy_v1.py -v
.tools/geo/python.exe -X utf8 -m unittest discover -s test/tooling -p 'test_*.py' -v
wsl.exe -e python3 -m unittest discover -s /mnt/d/GitHub/bst-rbt-planetiler/test/tooling -p test_windows_cache_policy_v1.py -v
```

Run the complete Windows suite only when no large build is competing for its test-owned heavy-job slot. The recorded run uses the unchanged `run-windows-large-job.py` wrapper with an 8-GiB aggregate cap, default reservations and a 900-second deadline. Use a fresh receipt/output namespace for another run. The native probe creates its own contained 512-MiB job and checks physical/reserved capacity before allocating; do not run it under a second competing heavy build.

Generated artifacts:

- `test-output/windows-cache-policy-v1-qualification`: first 19 tests, original source snapshot and resource receipt.
- `test-output/windows-cache-counters-live-v1`: immutable executed native probe, complete actual samples, API/source pins and exact SDK source excerpts.
- `test-output/windows-cache-policy-regression-v1`: full regression log/receipt, initial WSL log and 21-parent-pin audit.
- `test-output/windows-cache-policy-final-unit-v1`: final Windows/WSL binary logs and actual exit receipts.

The committed [counter qualification manifest](evidence/windows-cache-policy-counters-20261025.json) freezes **21 byte-verified snapshots / 208,721 bytes**, including exact maintained source/test versions, the earlier 19-test source, native probe, SDK source excerpts, logs, receipts and the parent building manifest. Its snapshot root is `test-output/windows-cache-policy-evidence-v1`. All source/snapshot digests and recorded runtime/helper pins are independently checked during freezing.

The broader repository check initially encounters an older frozen upstream `PLANET.md` whose relative log links belong to the upstream repository. The file is preserved byte-for-byte. `config/frozen-upstream-documents.json` now registers that one evidence document with its pinned source URL, SHA, size and existing snapshot manifest. The checker verifies those bytes/provenance, retains code-fence checks and interprets its relative links in their upstream context; maintained and unregistered documents still require valid local links. Five targeted Node tests cover ordinary links, registered originals, byte/provenance tampering, invalid registrations and unclosed fences. The complete repository check then passes, including all 228 vendored-file hashes, 59 layer entries and 50 phase tasks. [Separate checker evidence](evidence/frozen-upstream-doc-check-20261025.json) records this tooling correction without rewriting the previous counter evidence.

## Remaining phases and exit gates

- [x] **CP-01:** implement versioned global counters and deterministic candidate decisions; preserve existing helpers.
- [x] **CP-02:** pass Windows/Linux pure tests, full Windows regression, bounded native counters, sampling-memory control and legacy-pin audit.
- [ ] **CP-03:** implement owned-process identity/creation validation and separate working/private counters, then actual immutable-file residency observations using supported public flags. Reject private/copy-on-write/dirty/anonymous mappings, duplicated views, reused PIDs, process exit races and unsupported APIs. Count a verified lower bound without touching data to measure it. The current synthetic attestation fields do not satisfy this gate.
- [ ] **CP-04:** add a new opt-in enforcing wrapper only after CP-03. Retain the aggregate commit cap, host/concurrency reservations, ownership, deadline/disk limits and terminal receipts. Qualify a passing mapped child and rejected over-limit children under the new wrapper; keep old helpers byte-identical.
- [ ] **CP-05:** rebuild/verify the retained sparsearray group index and perform identical Java lookup replay on C:/D:. Keep the [disk-probe conclusions and limitations](c-vs-d-storage-performance.md). Do not equate generic file I/O with mmap/geometry performance.
- [ ] **CP-06:** qualify launch-time JVM memory-return settings separately, then freeze a fresh Europe recipe and finish both passes, external sorting, archive writing and complete independent QA. Complete RBT family/native/context/style and planet admission gates afterward.

### Safe replay preparation

The exact pinned SDK `SparseArrayLongLongMap` stores its offsets and leading padding in RAM. The 47.27-GB value file alone is insufficient after process exit. Rebuild those tables from the already conserved same-source sorted node IDs, preserve 256-ID group/gap behavior and compare to the upstream implementation on small known-positive, absent-node and boundary fixtures. The full [node-store conservation](windows-mapped-cache-resource-policy.md) remains useful value/ID evidence but does not reconstruct or benchmark the Java index.

**Do not reopen retained files through the normal map factory.** In this exact SDK, [AppendStoreMmap](https://github.com/onthegomap/planetiler/blob/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614/planetiler-core/src/main/java/com/onthegomap/planetiler/collection/AppendStoreMmap.java) creates a new output stream with default truncation, and [ArrayLongLongMapMmap.close](https://github.com/onthegomap/planetiler/blob/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614/planetiler-core/src/main/java/com/onthegomap/planetiler/collection/ArrayLongLongMapMmap.java) deletes its backing file. A diagnostic reopen adapter must use read-only handles/maps and explicit non-owning close semantics, with source write-denial guards and full post-run source hashes. Qualify it against fresh disposable upstream stores first. These exact source files were extracted from the verified runtime JAR and retained with the live control evidence.

Record actual OSM-way reference sequences, expected coordinate results and missing-node behavior. Use disjoint trace partitions with a bounded worker pool and check every result; do not substitute a synthetic random-offset test for the actual Java lookup path. Label cache state as warm or uncontrolled unless a reproducible isolation method is proven. No global cache purge or unrecorded power/security setting change is required.
