# C: versus D: storage performance

**26 October temporary-copy reclamation:** the successful C: benchmark read copy is removed after the completed SDK replay, as permitted below. A new full SHA/identity check verifies all **47,265,405,744 bytes** still match `4d026618...`; `test-output/benchmark-scratch-reclaim-v1/result.json` records the exact file and its preserved original D: source. Failed/partial stores and measurement/replay reports remain. See the [refresh cadence handover](cache-refresh-cadence-handover.md) for current build status; older live/no-worker observations below are historical.

Owner: current implementation agent. Measurement date: 25 October 2026.

## Follow-through checked on 26 October 2026

Later follow-through: [active-load sampling and managed publication](active-load-cache-sampling-handover.md) now passes the new continuous/regional qualification without changing memory thresholds or any complete Washington archive bytes. The qualified recipe is ready for a fresh Europe attempt. Its stress-test freshness margin remains narrow; planet mapping-inventory/long-operation admission stays open.

That fresh attempt subsequently stops on [Windows receipt replacement](windows-receipt-publication-handover.md), before node-map sampling and while memory admission remains normal. No complete Europe output is accepted. Publisher integration is the immediate gate; this does not change the C:/D: measurements.

The subsequent [actual SDK getter replay](node-lookup-replay-handover.md) also favors C: for node scratch, while explicitly retaining uncontrolled first-traversal cache state and D: variability. [Separate C: node scratch](c-node-scratch-handover.md) and [managed core integration](managed-cache-core-handover.md) are implemented and regionally qualified. The latest Europe attempt uses fresh C: nodes with output/joins on D:; it fails after 1,620.265 seconds because residency evidence becomes stale, rather than completing a map. See `test-output/europe-cache-core-v1-control/state.json` and `test-output/europe-cache-core-v1/generate.memory.json`. No build worker is running at this recheck. Fixing observation under producer load is the next capacity gate; another synthetic disk suite would not resolve that failure.

Current Windows inventory confirms the same two physical NVMe drives, both reporting Healthy. Free space is approximately **577 GiB on C:** and **1,311 GiB on D:**. These are current observations, not reservations for a planet build. Shared inputs and published maps remain under D:\geodata; C: is used for explicitly owned temporary node stores. The original checklist below records the state at the measurement handover; the linked later reports cover its completed scratch/replay/integration items.

## Decision and scope

C: is a promising location for temporary Planetiler node stores and build scratch on this machine. Keep shared inputs, reference data and published maps under `D:\geodata`. The measurements below compare file I/O on this host; they do not establish a whole-build speedup or planet capacity.

Do not move a running build's files. A future managed build needs an explicit temporary-directory option, per-volume space admission, recorded resolved paths and cleanup rules. The existing Windows mapped-cache availability guard is a separate unresolved gate; using C: does not change it.

## Machine and method

| Item | C: | D: |
| --- | --- | --- |
| Drive reported by Windows | SK hynix PC801 HFS001TEJ9X101N | Crucial CT4000P3PSSD8 |
| Physical capacity | 1,024,209,543,168 bytes | 4,000,787,030,016 bytes |
| Transport / filesystem | NVMe / NTFS | NVMe / NTFS |
| Filesystem allocation unit | 4,096 bytes | 4,096 bytes |
| Free during follow-up | 820,888,350,720 bytes | 1,420,195,217,408 bytes |
| Windows health status | Healthy / Online | Healthy / Online |

The host has an i5-13600K, 20 logical processors and about 63.6 GiB usable RAM. Both NVMe controllers report current link width four and current speed equal to their advertised maximum; raw property values are retained. The reliability-counter query returned no data, so these checks do not establish temperatures, wear or detailed SMART health. No firmware, power plan, cache policy or security setting was changed.

Use Microsoft's [DiskSpd v2.3](https://github.com/microsoft/diskspd/releases/tag/v2.3), whose ZIP digest matches the GitHub release digest and whose executable has a valid Microsoft Authenticode signature. ZIP SHA-256: `18609981e8b04b4f645f1fd182ad0541615fe71722de36a9a933c54f747218a3`; executable SHA-256: `dd4e57e1e8ccaf5d6437938f8aab7f17e9a1e6d8fba8a093006b7cadf16faea2`.

Read targets are the retained stock sparsearray Europe node store and a complete same-byte C: copy:

```text
D:\geodata\projects\bst-rbt-planetiler\outputs\stock-planetiler-europe-v2\tmp\node.db
C:\Users\BlackMoon\AppData\Local\bst-rbt-planetiler\disk-benchmark-20261025-v1\node-index.readonly.dat
```

Each file is **47,265,405,744 bytes**, SHA-256 **`4d026618a0298fec6bc45a6467a97b45fd9ce153f1f0f0de72a25f34c4069ea9`**. Copying takes 88.031 seconds with a bounded reader/writer pipeline; the subsequent full C: SHA verification takes 25.813 seconds. This copy time is not a single-drive bandwidth measurement. Both files have normal Archive attributes, rather than the NTFS sparse/compressed flags; “sparsearray” names the Planetiler representation. Filesystem extents are recorded and need not have identical layouts.

All read cases use `-w0 -Su -L -Rxml -z12345`, the same bounded file range, and balanced **D, C, C, D** order for each pattern. [Microsoft documents](https://github.com/microsoft/diskspd/wiki/Command-line-and-parameters) `-Su` as bypassing Windows software buffering; device caches remain active. `-t20 -o1` uses twenty synchronous workers; `-t1 -o20` uses one worker queuing twenty requests. Neither proves a physical-device queue depth of twenty. Requested parameters, read/write operation counts, byte counts and global latency histograms are verified from each XML result.

The original suite uses 20 measured seconds, three warm-up seconds and two cool-down seconds. The follow-up uses 15, two and one respectively. Suites run sequentially under a 2-GiB aggregate committed-memory cap. Protected node-file handles deny writes throughout; the original guard uses `FILE_ATTRIBUTE_NORMAL`, while the follow-up also sets `FILE_FLAG_NO_BUFFERING`. Results across those guard modes are kept separate.

## Results

The asynchronous follow-up completes **all 14 cases**, XML assertions, unchanged size/mtime checks and full SHA checks of both node files. Its wrapper exits zero in **321.390 seconds**, peak aggregate commit **171,487,232 bytes**, minimum available host memory **54,697,701,376 bytes**. No node-source bytes change.

Ranges below give the two individual observations per drive, rather than hiding variability in an average. Throughput uses MiB/s, where one MiB is 1,048,576 bytes.

| Follow-up workload | C: observed range | D: observed range |
| --- | ---: | ---: |
| 4-KiB random, twenty synchronous workers | 1,035.7–1,039.0 MiB/s | 26.1–178.2 MiB/s |
| 4-KiB random, one worker / twenty outstanding | 679.3–681.5 MiB/s | 339.0–345.9 MiB/s |
| Same 4-KiB asynchronous case, IOPS | 173,911–174,465 | 86,776–88,539 |
| Same 4-KiB asynchronous case, global p99 latency | 0.124–0.125 ms | 0.605–0.624 ms |
| 64-KiB random, one worker / twenty outstanding | 4,068.8–4,075.2 MiB/s | 54.3–578.8 MiB/s |
| Sequential write, 1 MiB / four outstanding, **one burst per drive** | 5,594.7 MiB/s | 31.6 MiB/s |

The repeatable small asynchronous-read comparison is approximately **1.99 times** in C:'s favor. Larger random reads and synchronous reads show much greater D: variability; a single multiplier would be misleading. The valid write results show global p99 latency **4.184 ms on C:** versus **141.990 ms on D:**. The write probes are ordered C then D and are not a balanced repeated test.

The sequential confirmation uses the same no-buffering guard as this follow-up and completes **all four cases**, assertions and full source hashes. C: reads at **6,706.7 / 6,641.2 MiB/s**; D: reads at **2,451.6 / 441.9 MiB/s**, with global p99 latency **0.829 / 0.932 ms** versus **3.096 / 18.753 ms**. D:'s final repeat is much slower than its first. Its wrapper exits zero in **171.204 seconds**, peak aggregate commit **37,732,352 bytes**, minimum available host memory **54,902,902,784 bytes**. Both source-file SHA values remain the expected value. These variable observations support testing temporary storage on C:, without assigning a universal sequential multiplier.

The first suite completes all sixteen read cases and the C: write case, then fails its D: file-creation deadline. Its successful read XML results remain usable as observations, but the suite has no successful final result receipt. The two sequential-read observations are C: **5,122.5 / 5,120.1 MiB/s** versus D: **1,434.9 / 1,429.4 MiB/s**, about **3.58 times**. The synchronous 64-KiB random observations are C: **243.6 / 244.7 MiB/s** versus D: **96.7 / 107.0 MiB/s**. Small random reads vary substantially, especially on D:; do not summarize that first suite with a single random-read multiplier.

The follow-up changes the read-only guard's buffering flag and also occurs later in time. Its synchronous results differ dramatically from the first suite. This is evidence that the original synchronous numbers are unsuitable as a general maximum-IOPS claim; it does not isolate the guard flag as the cause. The asynchronous cases provide a separate comparison with the same tool, settings and data on both volumes.

### Write-file preparation failure

Writes target only two owned **8-GiB scratch files**, never either node store or a filesystem/device target:

```text
C:\Users\BlackMoon\AppData\Local\bst-rbt-planetiler\disk-benchmark-20261025-v1\write-scratch.bin
D:\geodata\projects\bst-rbt-planetiler\outputs\drive-comparison-v1\write-scratch.bin
```

The initial `-c8G` run warns that `SeManageVolumePrivilege` is unavailable and falls back to slower file preparation. C: completes its short write test at about 4,900 MiB/s. The owned D: DiskSpd process exceeds its 100-second deadline and is stopped; its result XML is empty. **That timeout is not a measured D: write speed or evidence of a failing drive.** No administrator privilege is requested. The follow-up reuses these already-created scratch files and omits `-c`, separating file setup from timed I/O. Writes bypass Windows buffering but do not request write-through; they cannot establish power-loss durability or sustained planet-build throughput after SSD caches are exhausted.

## Handover and remaining work

- [x] Identify both drives, free space, filesystem and allocation units.
- [x] Verify the Microsoft tool and copy/hash the real node dataset without modifying it.
- [x] Run paired unbuffered reads with one and twenty synchronous workers; preserve the failed write-setup attempt.
- [x] Finish asynchronous reads, writes without creation and full post-read SHA checks.
- [x] Finish sequential confirmation under the follow-up guard mode, including full source hashes and terminal resource receipt.
- [ ] Investigate D:'s large random-I/O variability and low measured short write throughput before treating these as sustained drive characteristics. Record storage/filter activity and device telemetry if available; do not change security, firmware or OS cache settings as an unrecorded experiment.
- [ ] Add opt-in temporary storage outside the output volume, with per-volume peak-space reservation and signed build paths; preserve old frozen plans and default shared-data locations.
- [ ] Qualify C: versus D: using the same actual Java node-lookup trace, store type, heap, threads and memory policy. Separate warm/cold-cache phases without global cache purges.
- [ ] Complete the [cache-aware Windows resource-policy qualification](windows-mapped-cache-resource-policy.md) before another large build using that policy.
- [ ] Run a fresh managed Europe build with the qualified configuration, log phase timings/CPU/I/O/free space and verify the entire output before extrapolating to planet scale.

Keep the C: copy temporarily for trace replay; it is approximately 44.0 GiB, plus 8 GiB scratch. D: scratch adds another 8 GiB. Remove only these explicitly owned temporary files after replay, with no recursive cleanup against computed/shared paths. The original D: node store belongs to the retained stock experiment and must remain intact. Future planet scratch requirements need fresh per-volume estimates; current free space is not a planet admission result.

The measurements do not isolate drive fullness, file layout, thermal behavior, controller contention, internal SSD caches or all background work. They measure Windows file I/O, rather than Java mmap page faults, node-lookup locality, geometry CPU cost or final MBTiles composition. A faster temporary drive can help I/O-bound phases while leaving other bottlenecks unchanged.

## Evidence and reproduction

Generated artifacts are retained in ignored project outputs:

- `test-output/drive-comparison-v1`: immutable executed copy/benchmark scripts, exact commands, copy hashes, raw read/write XML and stderr, failed benchmark state, and resource receipts.
- `test-output/drive-comparison-async-v1`: fresh executed follow-up, commands, raw results, hardware/extent observations and resource receipt.
- `test-output/drive-comparison-sequential-v2`: fresh sequential confirmation under the follow-up guard mode.

The committed [evidence manifest](evidence/drive-comparison-20261025.json) records the terminal suites, numeric results, source hashes and **138 byte-verified snapshots / 1,842,526 bytes**. Frozen small artifacts live under `test-output/drive-comparison-evidence-v1/snapshots`; the manifest hashes every snapshot and records its original path. The large node/scratch files are not duplicated into that evidence bundle. Both follow-up workers and all owned DiskSpd processes are terminal; no new Europe or planet build is launched by these tests.

Never rerun an executed driver in its existing namespace. Use a fresh output directory, verify the executable/input hashes and scratch ownership, check free space, run no concurrent build or storage test, then retain failed receipts as well as successful ones. Complete benchmark status must include the resource-wrapper exit, parsed XML assertions and full post-read source hashes.
