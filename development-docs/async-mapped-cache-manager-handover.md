# Asynchronous mapped-cache manager

25 October 2026. This implements the background preparation/sampling and lifecycle portion of PR-05. **An enforcing resource launcher is still required.** Existing launchers and memory guards remain unchanged; observations from this manager cannot authorize a cache exception.

## Behavior and ownership

`scripts/lib/windows_mmap_cache_manager_v1.py` accepts an already-owned process, the private job handle, registry identity and an explicit list of node files from a fresh build recipe. The future launcher must approve and pin the actual Java executable, profile/SDK classpath, command, JVM environment, source/context recipe and work directories before creating it. Arbitrary CLI registries or cache dictionaries are never authority.

The manager matches actual Windows mapped names to those exact admitted files. Other registered files, such as external-sort buffers, supply no evidence. It waits during pass1 while no admitted mapping exists or a node writer still holds a sharing lock. Claimed batches must be active; the existing strict consumer verifies their PID, birth, token, revision and geometry.

Preparation and residency sampling run in one daemon thread per operation. Claims are published first. The existing fresh-file NTFS preparer checks ownership, identity, writer exclusion and flushes the file before retaining a read-only duplicate. The sampler validates every selected mapping and deduplicates file pages. The main polling loop performs no flush, scan or blocking join.

Every background result requires an unchanged producer snapshot. A changed healthy generation invalidates its observation and cancels the operation. Retirement keeps claims until the operation returns and all file leases close. Only then are claims removed, permitting SDK unmap/delete. Errors poison the manager; its old observations cannot be reused. A new observation refresh replaces the old observation rather than extending its age.

`close()` is nonblocking and returns `False` while a cancelled operation still owns resources. Calling it repeatedly after completion is safe. Do not treat `False` as successful cleanup.

## Deadline semantics

A Windows file flush can block in the kernel. Closing its handle from another thread is unsafe. Cancellation therefore takes effect after the native call returns; it does not interrupt that call. `BackgroundOperation.poll()` raises on the explicit deadline and sets cancellation without releasing claims early.

The enforcing launcher must treat such a timeout as fatal, stop only the owned Java tree, preserve a failed receipt and exit the owning process. Process exit closes pending handles; the daemon cannot keep the Python interpreter alive. Do not continue a build, release a live operation's claims or wait indefinitely merely to obtain a clean-looking terminal receipt. Keep the kernel aggregate commit cap, host/concurrent reservations, exclusive heavy slot, ordinary physical floor, disk guards, code/input pins and overall deadline active throughout preparation.

## Verification and next phases

- [x] **AM-01:** implement nonblocking preparation/sampling, exact admitted-file matching, generation cancellation and lease-before-claim release.
- [x] **AM-02:** deterministic protocol/ownership/error/deadline tests on Windows and Linux; actual SDK nine-GiB and array-cleanup controls. Results and evidence are recorded below when frozen.
- [ ] **AM-03:** implement the separate opt-in enforcing launcher. Construct the Java command and fresh work roots itself; approve profile/SDK/runtime identities and recipe-derived node files. Reject altered classpaths, Java-option environment injection, stale/external evidence and changed source/context pins. Produce terminal receipts for passing, memory-cap, policy, disk, process-exit and deadline cases.
- [ ] **AM-04:** qualify fresh policy attestations only inside that launcher, with the two-second age measured from sample start. Use real host counters for real decisions; hypothetical seven-GiB inputs remain contained test fixtures. Unknown or pending evidence must deny an exception.
- [ ] **AM-05:** qualify hot-region sampling coverage and overhead, actual same-way Java node lookup replay, C: scratch admission, updated profile-bound contexts and a fresh complete Europe build. Preserve all native/context/style/59-family/planet acceptance gates.

The observation budget is explicit and bounded. Its default twelve-GiB scan can undercount cold-prefix/hot-tail distributions; it is not a complete inventory or a guarantee of eight GiB of eligible pages. The existing observer also selects only one alias per file page. Qualify sampling priority and early-stop coverage separately; never extrapolate pilot residency into a counted lower bound.

The enforcing launcher also needs continuous evidence-age controls: a completed observation does not become newer when read or refreshed. During a refresh, the launcher may retain an earlier observation only while its original start remains within two seconds, the registry generation is unchanged, every required lease/claim remains held and the owned process is still valid. Otherwise deny the exception. The manager's one-second default refresh delay is a diagnostic setting; combined with a long scan it can create evidence gaps. Qualify a shorter explicitly recorded refresh cadence, sufficient early-stop sampling speed and expiry-under-load tests before adoption.

The Java converter/profile is unchanged from the [registry producer qualification](mmap-registry-producer-handover.md), which retains both 290-test Java builds and 18 byte-identical complete archive controls. Full Windows Python regression and actual native lifecycle controls are required for this new manager. Linux mocked protocol tests do not establish Linux native conversion or disconnected deployment.

## Qualified results

The final source passes **276 Windows Python tests** with actual resource-wrapper exit zero, and **15 manager tests under Linux/WSL** with native exit zero. The focused tests cover claims, exact file admission, writer-sharing waits, failed/missing registry states, cancellation, fatal operation deadlines and cleanup order. A source snapshot preserves the earlier 275-test/14-manager-test version; the added startup-marker rejection is verified in fresh V2 controls.

The actual SDK nine-GiB V2 control uses a fresh C: copy of the same real node prefix, source/target SHA `9689449adb3e569c4663064961004a67121b3e024ce67487250ec57d816c4120`. Records come from the actual SDK hooks, not fixture-emitted view metadata. The pinned fixture's page-aligned coordinate checksum is **13054287689058026402 unsigned**; this is a sampled checksum, not a per-value/full-database lookup proof.

All **2,359,296 unique pages / 9,663,676,416 bytes** are observed in **0.625s**, with unchanged target fault counts. The main loop performs **53 guard polls during background work**; its longest manager poll is **0.016s**. Actual available RAM remains above **45,066,407,936 bytes**. The inner 512-MiB job peaks at **211,935,232 bytes**; the outer two-GiB receipt completes in **24.031s**, peak **224,763,904 bytes**, including copying/hashes/warming/cleanup. No low-memory exception or drive-speed/whole-build improvement is inferred.

The manager claims the actual producer group, acquires the clean lease asynchronously, samples and then observes revision **3 retiring**. It closes the lease before releasing the claim; the SDK exits zero and finishes at revision **4 idle**, all nine views retired. No claim is left over; the prefix file's complete digest stays unchanged.

Two additional native SDK array controls exercise retirement cancellation and a **150-ms preparation deadline**. A barrier delays return of a real acquired clean lease; it does not stall the actual Windows flush or induce host pressure. Both controls retain claims and the existing file while preparation remains live, then close the lease before SDK unmap/delete. The deadline case raises and poisons the manager. After the test releases its barrier, both SDK workers exit zero and end at revision four, with no remaining claim. This verifies manager cleanup, not the future production launcher's required fatal-stop behavior. The combined outer receipt completes in **2.516s**, peak **305,897,472 bytes** under two GiB.

[Frozen evidence](evidence/async-mapped-cache-manager-20261025.json) records exact current sources, both initial and refreshed controls, terminal receipts, full regression outputs, original building pins and snapshot digests. New temporary copies are under `%LOCALAPPDATA%/bst-rbt-planetiler/mmap-manager-9g-20261025-v1` and `v2`; shared geodata and published maps remain intact. All qualification workers are terminal. The previous goal turn's producer commit and this manager both constitute implementation progress; no complete Europe or planet output is claimed.
