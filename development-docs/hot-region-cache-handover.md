# Hot-region cache observation and the next Europe build

26 October 2026 local date. Previous goal turn: **progress**, committed as `1e1cb13`, implementing [separate C: node scratch](c-node-scratch-handover.md). This turn removes the prefix-only observation limitation from a new opt-in launcher and verifies it against a complete **47,265,405,744-byte actual Europe node file**. No complete Europe/planet archive or ABT fidelity acceptance is claimed.

## Result and remaining build gate

The new observer finds and fully checks **8 GiB of unique resident read-only pages** in a hot tail or dispersed warm regions, where the old twelve-GiB prefix scan finds zero or three GiB. It does not estimate residency from probes. With no warm pages it returns zero. Duplicate mappings do not increase the unique file coverage. The owned target's page-fault counter remains unchanged across every observation.

The separate V3 launcher combines this observer with the qualified C: scratch/per-volume path. Eight complete archive controls retain baseline bytes and pass full parallel QA; nine contained rejection controls retain terminal cleanup. The previous Windows launchers, observer, manager, policy, SDK/profile artifacts, published maps and all 21 legacy building pins remain unchanged.

This closes the bounded hot-region/early-stop sampler prerequisite. It does **not** close full managed Europe source/context/JVM integration, larger production lookup locality, complete Europe families, geometry fidelity or planet capacity. Continue HR-05 below before launching a new long build.

## Exact implementation

New maintained files are `scripts/lib/windows_mapped_residency_v2.py`, `scripts/lib/windows_mmap_cache_manager_v2.py`, `scripts/lib/rbt_cache_launch_v3.py` and `scripts/run-rbt-cache-launch-v3.py`. The diagnostic Java fixture lives under `diagnostics/hot-region-v1`, outside production source roots. Original SDK mapping/getter bytecode and production profile artifacts are not replaced.

The observer reuses V1's process/job/creation identity, read-only file leases, OS view validation, working-set flag eligibility and unique file-range planner. Its steps are:

1. Start the original monotonic sample timestamp, validate process/files and **all** views, including duplicate/unqueried views. Assign every selected file page to one canonical view.
2. Split those disjoint ranges into at most 65,536 chunks. Default chunk size is **64 MiB**. At this size the inventory bound is four TiB; smaller configured chunks reduce the maximum admitted selected bytes.
3. Query sixteen evenly spaced midpoint pages per chunk, batching calls across chunks. Probes supply only a scan priority. Their flags add **zero** to the resident-byte lower bound. Pilot work is capped at 131,072 pages and at half the total query budget. With default settings, the first 512 GiB can be fully piloted; larger inventories have unpiloted chunks that remain eligible for fallback scanning. Do not claim exhaustive hot-region discovery beyond the pilot budget.
4. Order chunks by measured probe density, then query their actual full pages in bounded batches. Only eligible flags from those fully queried **unique file pages** count. A page queried once as a probe and again in a full scan counts once in the lower bound.
5. Stop at the eight-GiB lower-bound target, **12-GiB total query budget**, **1.5-second sampling budget**, or end of selected pages. Defaults use 8,192 pages per call; the query budget includes both pilot and counted queries. Partial results report exact stop/coverage counts and never extrapolate unqueried bytes.
6. Revalidate every view/process/file, retain before/after process counters and the original sample start/completion timestamps. Validation time is included in the reported age; the policy still rejects evidence older than two seconds. The sampler cannot interrupt a native API call already in progress; the manager's independent operation deadline and enclosing job remain active.

This is an **observation-only** API. V3's trusted collector separately binds actual approved-command provenance, live producer registry, atomic claims, fresh-file clean leases and current identity before minting policy evidence. The normal eight-GiB physical-availability floor, independent two-GiB absolute floor, both sixteen-GiB commitment headrooms, eight-GiB verified-cache threshold and two-second age remain unchanged. Job commitment caps, host/concurrent reservations, heavy slot, deadlines, disk/root bounds and pin audits remain independent.

The V2 manager runs preparation and sampling off the guard loop, checks cancellation between query batches, retains claims until background work finishes, and drops old authority when generations change. Pending refresh can retain a prior completed sample only with its original timestamp and still-valid claims/leases. Unknown, failed, stale or insufficient evidence cannot authorize an exception.

The Windows API supplies [page information for specified virtual addresses](https://learn.microsoft.com/en-us/windows/win32/api/psapi/nf-psapi-queryworkingsetex). The [documented flags](https://learn.microsoft.com/en-us/windows/win32/api/psapi/ns-psapi-psapi_working_set_ex_block) make other protection/residency fields meaningful only for valid pages. The unchanged V1 eligibility mask excludes private, writable/COW, guarded, locked, large and bad pages. File cleanliness and exact file offsets remain separate trusted-producer/lease obligations; public flags alone do not establish either.

## Native full-node-file evidence

Final native V2 creates a **fresh owned C: copy** of the complete retained sparse Europe node file, with bounded reader/writer workers. Source and copied file retain full SHA `4d026618a0298fec6bc45a6467a97b45fd9ce153f1f0f0de72a25f34c4069ea9` before and after the controls. Copy/hash preparation takes **87.500s**. The target uses the actual pinned SDK `ByteBufferUtil.mapFile` path through the approved registry overlay, with one-GiB segments and four warming workers.

Each case launches a new owned JVM. Only the declared pages are warmed; a new process's untouched mapped prefix stays nonresident even when the underlying file has been read into the system file cache. These are controlled **mapped working-set regions**, not global cold-device/cache-purge experiments or production way-lookup timings.

| Warm pattern | New measured lower bound | Old prefix lower bound | New sample time | Old prefix time |
| --- | ---: | ---: | ---: | ---: |
| Final nine GiB | 8 GiB | 0 | 0.906s | 1.172s |
| First nine GiB | 8 GiB | 9 GiB | 0.703s | 0.938s |
| Every fourth 64-MiB region | 8 GiB | 3 GiB | 0.781s | 1.125s |
| Tail warmed in two complete alias mappings | 8 GiB | 0 | 1.188s | 1.485s |
| No mapped data read | 0 | 0 | 0.922s | 0.875s |

Each warm result queries **11,280 pilot pages plus 2,097,152 fully counted pages**, stopping at the exact eight-GiB lower bound. The cold case spends the bounded total **3,145,728 queries**, of which 3,134,448 are full-scan pages, and returns zero. Both complete aliases still select exactly the single file's full-page bytes. Trailing partial-file bytes are excluded. Process page faults are unchanged before/after every old and new observation; no sampler reads target mapped bytes.

Actual host availability never falls below **41,324,011,520 bytes**. The inner job has a **512-MiB aggregate commitment cap**, with raw peak **379,473,920 bytes**; the unchanged eight-GiB outer wrapper completes in **154.172s**, peak **393,216,000 bytes**. Maximum main-thread manager poll is **16 ms**. Cache residency is not treated as private commitment.

Only the diagnostic policy call substitutes a hypothetical seven-GiB available-memory field. The actual host stays well above its ordinary guard; this run does not exercise host pressure or enable production enforcement for the diagnostic JVM. Warm evidence authorizes that hypothetical case, cold evidence rejects it. Real elapsed time of 2.1 seconds makes old evidence reject as stale without retimestamping. Three distinct completed refresh starts and **57 accepted pending-refresh decisions** verify continuing freshness. Registry retirement clears authority, releases clean leases before claims, retires every actual SDK view and leaves zero claims; all five JVMs exit zero.

## Archive controls, regression and preserved failure

The actual V3 launch matrix preserves the eight archive controls from the C: handover: D-default/C-sparse/C-sorted/C-Maven parks, precision, 57-layer mixed fixture and high-ID D-sorted/C-array. Every archive passes complete parallel QA and zero processing/SDK geometry failures. The high-ID case has **5 tiles / 500,000 instances** and preserves complete SHA `ae107605863c0779fb282f34b09184f8ecd67b68a99bd9407ff06dd649f93489`. It binds/prepares/retires the actual C: node file, but supplies only a small measured resident lower bound; its nine-GiB logical file size is not residency proof.

Four storage failures cover work/node quota, impossible node floor and impossible per-volume declared peak. Five additional failures cover wrong input hash, actual deadline, native allocation under a 512-MiB cap, injected policy rejection and injected preparation deadline. A generous-cap control succeeds. Every launched child has a terminal exit, no nested descendants and no cleanup errors. The final archive suite completes in **76.594s**, peak **1,369,743,360 bytes** under eight GiB; additional contained controls take **7.532s**, peak **689,569,792 bytes**. These are fixture controls, not regional performance measurements.

Preserve the first V3 launch matrix failure: its high-ID build rejects `Producer registry changed during observation` while mappings retire. A deterministic collector probe reproduces a healthy transition between the first and final registry checks. The corrected new collector rereads a strictly validated healthy newer registry, clears authority and returns no evidence; the next manager poll releases the retiring generation. Failed/malformed producer state remains fatal. Two regression tests cover healthy retirement and a failure marker at that same boundary. This correction addresses that verified collector race, not every possible startup/registry race under a production workload.

The initial 381-test Windows run and 58-test Linux run precede that correction. Final **383 Windows tests** pass in **120.173s**, and **60 new helper tests** pass under Linux/WSL, with actual subprocess exits zero. Linux tests cover helper logic, not Linux native conversion or this Windows-only launcher. V1/V2 generated controls, executed scripts and source snapshots remain immutable; retry namespaces are fresh. The final large-file V2 repeats all five native cases after the collector correction, with full source/runtime/hash verification.

## Handover phases

- [x] **HR-01:** implement bounded disjoint chunks, exact full-page counting, probe-only priority, alias exclusion, cancellation and honest query/time/coverage reporting.
- [x] **HR-02:** integrate separate asynchronous manager and approved-command V3 launcher; preserve old policies/versions and fix the reproduced final-check retirement race without retaining authority across it.
- [x] **HR-03:** qualify a complete real 47.27-GB fresh C: node copy with hot tail, prefix, striped, aliases and cold cases; measure guard/API overhead, target faults, expiry/refresh, retirement and complete input hashes.
- [x] **HR-04:** preserve complete archive bytes/full QA, actual C: registry lifecycle and nine failure/cleanup controls; run full Windows regression and all new helper tests under Linux; verify all 21 legacy pins.
- [ ] **HR-05:** finish the actual managed Europe recipe. Inventory every consumed auxiliary file/sidecar/provenance dependency, keep exact source/parent/review identities, refresh the dam index for the approved profile and selected graph mode, and qualify explicit JVM memory-return arguments. Validate actual launched arguments, node codec and regional output conservation. Exercise startup/dynamic registry changes and actual way-locality/collector overhead as needed. Preserve existing controllers or introduce a new version: the old core helper still requires sortedtable and its old resource receipt shape.
- [ ] **HR-06:** freeze a fresh combined capacity recipe with auto hardware worker budgets, admitted C: node/D: work bounds and actual monitoring. Complete the Europe core through archive writing/full parallel QA, then land cover/largest groups, parallel building export, cemetery composition and complete 59-layer/native/style/absence checks. Record total elapsed time and per-stage throughput; the combined recipe cannot establish an isolated drive/thread/JVM speedup.
- [ ] **HR-07:** use measured planet cardinality, maximum IDs, peak memory, largest geometries, all family/output/scratch sizes and runtime to admit planet. Complete global generation and independent verification. Larger/distributed/late-way locality, files beyond current pilot coverage, full Linux native conversion/offline deployment and remaining ABT fidelity gates are still separate requirements.

For reproduction, copy the retained native V2/launch V2/rejection drivers into new namespaces, change all C:/D: roots and receipts, compile diagnostic Java with the pinned SDK and empty sourcepath, and run through the unchanged `scripts/run-windows-large-job.py` with explicit bounds. Do not point an SDK writing factory at a retained node file. V3 requests use the V2 schema fields with `schema` set to `rbt-cache-launch-v3`; do not offer external observations, paths to registries or Java overrides. Use the exact retained final Windows/Linux commands for regression, then check full archive SHA, complete QA, actual subprocess exits, registry idle/retired counts, zero claims and all source pins.

[Frozen evidence, source versions, exact commands, logs and failure history](evidence/hot-region-cache-20261026.json) records the results and remaining work. Large input copies stay under generated/shared storage and are not committed to Git.
