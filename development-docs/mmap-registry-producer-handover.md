# SDK mapping registry: producer, lifecycle and archive conservation

25 October 2026. Owner: current implementation agent. This closes the producer/consumer/lifecycle substeps of MR-04. **The automatic enforcing monitor, large-build adoption and planet acceptance remain open.** Existing launchers, global-building pins, stable target and published maps are preserved.

## Implemented behavior

`MappedFileRegistryV1` records addresses and offsets at the pinned SDK's actual file-mapping calls. The generated `ByteBufferUtil` overlay adds four hooks: start a file batch, record each actual mapped buffer with the existing offset/length variables, publish the completed batch, and retire matching buffers before the original unmap code. The source generator verifies the complete SDK SHA and requires every patch context exactly once. It never rewrites vendor/runtime/target files.

The registry holds numeric metadata, not buffers. It uses the public JDK [MemorySegment buffer API](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/MemorySegment.html) on a duplicate with position zero; changed caller positions/limits do not change the recorded allocation base. It changes no map mode, file offset, coordinate codec, geometry, tag filter or tile encoder. The original SDK source remains pinned at [ByteBufferUtil](https://github.com/onthegomap/planetiler/blob/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614/planetiler-core/src/main/java/com/onthegomap/planetiler/util/ByteBufferUtil.java).

| Environment variable | Meaning |
| --- | --- |
| `RBT_MMAP_REGISTRY_V1_DIRECTORY` | Fresh existing empty metadata directory for this JVM |
| `RBT_MMAP_REGISTRY_V1_TOKEN` | This owned launch's random 32-character lowercase hexadecimal token |
| `RBT_MMAP_REGISTRY_V1_MINIMUM_BYTES` | Minimum file size to register; default **8 GiB**; controls explicitly use zero for small maps |
| `RBT_MMAP_REGISTRY_V1_RELEASE_TIMEOUT_MS` | Claimed-map release deadline, 100–300,000 ms; default 30,000 |

With directory/token absent, registration is disabled. Setting only one fails configuration. A nonempty directory is rejected rather than overwriting a previous run. Enabling registration is opt-in and does not itself enable any memory exception.

Snapshots contain schema/token/PID, process-start milliseconds, monotonically increasing revision, healthy/failed state, cumulative registration/retirement counts and active map records. Addresses, offsets, lengths, counters and times use exact canonical decimal strings. Records include batch/group ID and active/retiring state. Publication uses atomic replacement with bounded retries for busy Windows readers; errors attempt a failure marker and remain failures.

`scripts/lib/mmap_registry_v1.py` validates exact schema, ownership/token/start time, revision floor, limits, map geometry, batch ranges and lifecycle counts. It rejects unknown/duplicate fields, malformed integer strings, unsupported/failed state, duplicated/overlapping virtual addresses, overlapping offsets within one actual producer batch and file-size inconsistencies. Different batches may legitimately map the same file offsets; residency code deduplicates them using actual file identity.

**Metadata is not authority by itself.** The caller must bind the exact owned launch, artifact/classpath/source pins, relevant JVM environment, actual OS creation time and private-job membership. A token/PID or arbitrary registry file is insufficient. The controlled native tests do these checks; there is no automatic production monitor yet.

## Claim and retirement protocol

1. Read a validated active snapshot. Publish each selected group's fully written `<group>.lease` claim atomically, without replacing another claim. The claim contains exactly the token and LF.
2. Reread the snapshot; reject/release claims if it changed. Only then prepare a fresh owned node file's clean read-only lease. Keep claims for every relevant group backing that file.
3. Sample actual views under the owned-process/file checks. Reread registry revision/digest afterward. A changed/failed producer invalidates the observation.
4. Before the SDK unmaps buffers, the producer publishes `retiring`. It waits only for claimed groups. The monitor closes file leases **before** removing claims.
5. The producer removes retired metadata before the original unmap operation, preventing address reuse from colliding with a stale registration. It then permits the existing SDK cleanup, including array-store file deletion.

An unreleased/wrong claim fails the session and writes a marker. The monitor must treat that as job failure even if a caller catches a cleanup exception. Root/job death must close handles and stop only owned descendants; preserve failed work for inspection. Do not add claims to legacy launchers or hold a no-delete lease across array cleanup without this handshake.

## Verified results

| Qualification | Result |
| --- | --- |
| Isolated Java build/suite | **290 passed**, zero skips/failures |
| Standard offline Maven build/suite | **290 passed**, zero skips/failures/errors |
| Complete Windows Python regression | **261 passed**, native wrapper exit zero |
| Registry/claim protocol tests on Linux/WSL | **17 passed**, native exit zero |
| Original global-building code/runtime/context pins | **21 preserved**, full digest audit |

The isolated artifact is **`6f5f6a6472b896c6025455ea910ebd255d4400ab4a61eb490aa706f9d792efc6`** in `test-output/parallel-stages-development-v53-mmap-registry/profile.jar`. Its difference from v52 is exactly seven entries: the SDK utility and enum overlays, plus five new registry classes. Existing RBT implementation classes are byte-identical. The isolated 4-GiB resource receipt completes in **82.609s**, peak aggregate commitment **2,500,464,640 bytes**.

The standard Maven artifact is **`7830805b8ab349dabdb1ef8c9dda0a2cb2defc95a3a0c2f1147299b8a43f0f05`** in `test-output/maven-mmap-registry-v1/planetiler-rbt-0.1.0-SNAPSHOT.jar`. Its 8-GiB receipt completes in **92.625s**, peak **3,899,559,936 bytes**. All Surefire XML totals independently agree. Maven debug metadata differs from the isolated compile; do not extend the isolated class-difference claim to that comparison. PowerShell's redirected native stderr produces an outer-shell exit one while the authoritative resource receipt records child zero/complete and Maven reports `BUILD SUCCESS`; retain both observations.

### Complete actual archive controls

For **each build path**, generate baseline, registry-disabled and registry-enabled archives from the same three inputs. Every entire archive, compressed coordinate/tile payload and metadata field matches across each triplet; independent full four-worker QA passes every output with zero errors.

| Input | Tiles / feature instances per output | Whole archive SHA-256 |
| --- | --- | --- |
| Mixed fixture, 57 layers and 2,048 extra untagged points | 22 / 854 | `b0f7a1521d4ba598de1c97ad4acfc79d1a9b80880bef2b88331df5020deec8e2` |
| Actual Washington parks PBF | 10 / 94 | `7734ba9000addc3421eb0b9f852924eefa95ed04af09c85ae8677a16db7ee613` |
| Actual coordinate-precision PBF | 2 / 4 | `caa11f7a1cfa5842a129b0babc4f5cc505f84e5e7d4f1704f38780f1ee36f7b1` |

There are **18 complete output archives**, not sampled tiles. Raw-PBF enabled runs actually register/retire nine and three views respectively, ending idle with no remaining views. The mixed fixture has no node-cache maps and correctly ends idle with zero registrations. Its airport/heliport CSV-label layers are explicitly outside the 57-layer fixture scope; this is not full geographic/ABT acceptance.

The first conservation attempt preserves a harness failure after successful baseline generation/QA: it expected `featureInstances`, whereas the verifier returns `features`. A fresh V2 uses the actual schema. Both isolated and Maven triplets then pass. Do not rewrite or rerun V1 in place.

### Actual SDK lifetime control

A controlled JVM uses the SDK **array `LongLongMap`**, writes/reads known values, then closes it. The monitor consumes records from the actual instrumented SDK, creates claims and acquires a clean file lease after the map is live. When the worker closes the map, revision three reports retirement and the worker waits. The monitor closes the file lease and releases claims; the worker unmaps/deletes its own temporary file, exits zero and revision four is idle. A separate 100-ms unreleased-claim case exits nonzero, produces failed metadata/marker, is rejected by the reader and preserves the backing file unchanged. These are contained tests, not retained source-file deletions.

### Actual 9-GiB producer/lease/residency control

The real node-prefix dataset from [the earlier residency proof](windows-mapped-residency-qualification.md) is copied into a fresh owned C: intermediate. Source and target full SHA values both equal `9689449adb3e569c4663064961004a67121b3e024ce67487250ec57d816c4120`. The worker uses the instrumented SDK's actual registry with its default eight-GiB registration threshold. **Manually emitted fixture view records are not used as authority.**

The monitor validates the actual producer's PID/creation/token, claims its group, flushes/freezes the file, validates views and samples **2,359,296 unique resident pages / 9,663,676,416 bytes** in **1.000s**. Target faults stay **2,391,122** before/after sampling. A checksum over 2,359,296 page-aligned coordinate values matches **`13054287689058026402` unsigned**; this is a sampled checksum, not a per-value proof of the entire node database or node-ID lookup API.

Registry revisions progress **2 active -> 3 retiring -> 4 idle**, with nine registered/retired SDK views and no leftovers. File leases close before claims. A hypothetical seven-GiB-available decision passes using that evidence; actual availability stays above **45,258,211,328 bytes / 42 GiB** under the outer monitor. No real low-memory pressure or automatic production exception is induced. Inner 512-MiB peak is **210,604,032 bytes**, outer two-GiB peak **223,047,680 bytes**, total control duration **25.547s** including copying/hashes/warming/retirement. This is not a whole-build or isolated drive-speed result.

## Handover phases and next actions

- [x] **PR-01:** versioned SDK source hooks, disabled-by-default producer and bounded atomic snapshots.
- [x] **PR-02:** strict Python protocol, atomic no-replace claims, generation checks and safe release ordering.
- [x] **PR-03:** both 290-test Java build paths, 261-test Windows regression, 17 Linux protocol tests and all 18 complete archive controls.
- [x] **PR-04:** actual array deletion/timeout controls and actual nine-GiB producer/lease/residency/policy fixture.
- [ ] **PR-05:** implement a new opt-in enforcing resource wrapper and trusted cache manager. Retain old aggregate commit caps, reservations, exclusive heavy slot, deadlines, disk bounds, process ownership and terminal receipts. Existing resource helpers stay byte-identical.
- [ ] **PR-06:** finish actual same-way/node lookup replay and sampling/guard coverage/performance; refresh profile-bound contexts and perform a fresh complete Europe build/QA. Complete all RBT family/native/context/style/planet gates afterward.

PR-05 must allow only approved producer/runtime/classpath combinations, record actual CLI and relevant JVM environment, create fresh registry/token and fresh intermediate namespaces before launching Java, and bind the real Popen handle/creation/job identity. Determine admitted **node-cache files** from the signed recipe and verify mapped file names/identities through the OS; do not approve arbitrary large mapped files or an external registry. Profile/runtime changes require refreshed profile-bound context/signatures before managed adoption.

Keep blocking flush preparation off the polling loop, with a supervised helper or controlled thread and its own deadline. Account for the fresh-file birth rule and cross-process handle transfer if using a helper. Release leases/claims on retirement, failure and process exit. Array cleanup must not race a no-delete lease. Never reopen retained node stores through the ordinary writing factory; their RAM indexes require reconstruction for read-only replay.

The default observation budget equals the eight-GiB evidence threshold, so a nonresident page can make that default insufficient. Qualify a larger bounded/early-stopping scan and hot-region coverage before relying on it for planet imports. Test cold-first/hot-last distributions; a pilot can prioritize observed hot regions but must not extrapolate their resident count. Count only subsequently verified unique pages. A full-prefix miss is not proof that the process has no reclaimable cache. Keep the two-second evidence age and actual host counters explicit.

The hook is not per feature, but SDK `LazyBlock.decodeElements` frees each PBF-block mapping through the utility; external-sort buffers also use it. Measure enabled/disabled parser/sort overhead and contention on the actual lookup/build trace. The existing hot road/node getter implementation remains the SDK's implementation.

## Evidence and reproduction

[Producer qualification evidence](evidence/mmap-registry-producer-20261025.json) indexes source/runtime pins, artifacts, failed/successful controls, complete archive QA and native registry snapshots. Detailed generated work is retained under `test-output/parallel-stages-development-v53-mmap-registry`, `mmap-registry-java-v1-control`, `mmap-registry-archive-conservation-v1/v2`, `maven-mmap-registry-v1`, `mmap-registry-maven-v1-control`, `mmap-registry-maven-archive-conservation-v1`, `mmap-registry-native-lifecycle-v1`, `mmap-registry-native-9g-v1` and `mmap-registry-python-regression-v1`.

The isolated source/build command is `scripts/qualify-mmap-registry-v1.py`, run inside the unchanged four-GiB resource wrapper with `--minimum-tests 290` and the qualified v52 base. Standard Maven preparation first generates the ordinary precision overlays into a fresh build directory, generates/copies only the new mmap utility into that source root, then runs offline Maven with `-Drbt.build.directory` pointing there. The immutable PS driver and exact commands are retained in the Maven control folder. Neither build replaces `target`.

Native observation remains qualified on this 64-bit Windows/NTFS host. Python protocol tests pass under Linux; full Linux native conversion and offline-machine deployment remain separate gates. Every new attempt needs a fresh metadata/intermediate namespace. The new C: file `C:\Users\BlackMoon\AppData\Local\bst-rbt-planetiler\mmap-registry-clean-9g-20261025-v1\node-prefix.bin` is a temporary additional nine-GiB proof artifact, not shared-data relocation. All source inputs and published maps remain intact; all proof workers are terminal.
