# Opt-in RBT cache-aware resource launcher

25 October 2026. The previous goal turn was **progress**: it implemented and qualified the asynchronous cache manager. This turn implements a separate enforcing launcher and binds policy evidence to its owned SDK process. **Managed Europe adoption, actual node-lookup replay, hot-region coverage and planet acceptance remain open.**

## Implemented launcher

Run `scripts/run-rbt-cache-launch-v1.py --request <request.json> --receipt <fresh resource.json>` using the pinned GIS Python on Windows. Receipts must be fresh generated paths under `test-output`. The request schema is `rbt-cache-launch-v1`; copy a tested request from `test-output/rbt-cache-launch-native-v3/parks.request.json` or the Maven control below into a fresh namespace. Do not reuse an executed request/work directory.

The request declares an approved profile path/SHA, `sourceMode` (`osm-path` or `fixture`), primary input path/SHA, fresh generated `workRoot`, converter `options`, pinned path-bearing `sources`, `additionalPins`, `nodeMap` (`array`, `sparsearray` or `sortedtable`), `heapMiB`, `memoryMiB`, `seconds`, `minimumFreeBytes` and `maximumWorkBytes`. Exact supported option names live in `OPTIONS`/`PATH_OPTIONS` in `scripts/lib/rbt_cache_launch_v1.py`. Unknown fields and options reject before launch. This deliberately does not provide arbitrary Java/config/command/classpath/registry/cache-evidence arguments.

The launcher constructs the entire Java invocation: the pinned Temurin resolver, approved profile then exact SDK JAR, `RbtMain`, owned output/temp/native directories and mmap node storage. It strips inherited `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS`, `CLASSPATH` and prior registry settings case-insensitively. It generates its own token/empty registry directory and records the actual command, removed environment keys and registry settings. The producer keeps its eight-GiB default registration threshold. Crash/replay files remain inside the owned work directory; core dumps are disabled for this fresh invocation.

Approved artifacts are the isolated `6f5f6a64...` and Maven `7830805b...` registry profiles from the [producer qualification](mmap-registry-producer-handover.md). Both execute successfully through this launcher. Upgrades require source/renderer/registry/context qualification and an explicit allowlist update; a caller-supplied digest alone cannot approve another profile.

Node-cache admission is derived internally from the selected SDK store. Array/sparsearray admit `planetiler/node.db`; sortedtable admits `node.db/values` and 63 exact `keys-N` names. There is no arbitrary file/directory admission input. Actual NT mapping names, owner PID/birth/job, read-only permissions, file identity, fresh-file birth, writer exclusion, clean preparation, claims and registry generation are checked through the qualified components.

The request must list consumed external data/provenance and sidecars in its source/additional pins. The launcher also inventories repository configs, mapping YAML, native helpers, resource modules, interpreter, JDK release/executable, SDK and the actual request. Primary `.source.json`, when present, is included. Before success it rejects auxiliary data/provenance paths reported by the converter but absent from that pin set. Complete family/context/sidecar coverage remains the managed caller's existing inventory/acceptance responsibility; this resource receipt is not a substitute for it.

Source/runtime files retain read-only sharing leases. Initial/final full SHA audits use four cancellable daemon readers, with a 120-second **stall** deadline refreshed only by actual byte/file progress. The overall launch deadline never advances. The main loop keeps host/disk/deadline/code-identity checks active during these audits; no executor exit hook can block shutdown on a stuck read. File flush/sampling and metadata disk scans are also off the guard loop. A final post-exit disk scan verifies the last committed output bytes against the work quota.

The work root currently resolves beneath the project's generated-output tree on D:. Its command retains the lexical repository alias so the qualified profile puts finish-render/native spools inside that root. **C: scratch redirection is not adopted yet.** Existing diagnostic geometry-failure capture can still write under the shared generated failure directory; its small bounded failure artifacts are outside this owned-work quota. Complete per-volume accounting and C: alias qualification remain adoption gates.

## Resource decisions and cleanup

The unchanged kernel helper sets the requested aggregate commit cap; the host envelope retains **16 GiB host + 10 GiB concurrent reservations**. Requests over 16 GiB use the existing exclusive heavy slot. Ordinary admission requires at least eight GiB available RAM. The independent **two-GiB absolute floor**, **16-GiB physical-minus-system-commit headroom**, **16-GiB system-commit-limit headroom**, **eight-GiB verified cache lower bound** and **two-second evidence age from sample start** remain explicit in the opt-in candidate policy. Existing launchers retain their original guards.

`FreshEvidence` accepts only the live manager's own observation. It validates process identity, unchanged healthy registry, active claims and retained validated lease handles. During a refresh it may retain the previous sample with its **original** timestamps; it never extends sample age. Retirement, generation changes, released resources or failure clear authority. Pending/missing/stale evidence cannot authorize a low-availability exception. The launch uses an explicit 50-ms refresh delay; hot-region/early-stop coverage and overhead under large-build load still require qualification.

The monitor joins its own aggregate job before creating Java; descendants inherit ownership from creation. A nested kill-on-close job is assigned to the approved Java process immediately after creation and supports whole-tree termination without killing the monitor before its receipt. The parent job still owns any descendant created before that assignment. Terminal checks require no remaining nested processes and only the monitor in the parent job. A blocked cache operation is cancelled without prematurely releasing claims; failures terminate owned Java work and the monitor exits, closing remaining handles/daemon work through process teardown.

Malformed requests reject before resource execution; accepted requests preserve complete/failed resource receipts. No partial archive is published automatically. Keep independent full archive/source/native/style validation and family publication gates after a successful resource receipt.

## Actual qualification

**296 Windows Python tests / 20 launcher tests under Linux/WSL pass**, with actual zero exits. Java source/profile bytes are unchanged: the prior two 290-test Java paths and 18 archive controls remain retained, not rerun under another claim. Five new complete archives pass full four-worker QA and equal prior baseline bytes:

| Profile / input / store | Tiles / instances | Whole archive SHA |
| --- | --- | --- |
| Isolated parks / sortedtable | 10 / 94 | `7734ba9000addc3421eb0b9f852924eefa95ed04af09c85ae8677a16db7ee613` |
| Isolated precision / sortedtable | 2 / 4 | `caa11f7a1cfa5842a129b0babc4f5cc505f84e5e7d4f1704f38780f1ee36f7b1` |
| Isolated mixed 57-layer fixture / sortedtable | 22 / 854 | `b0f7a1521d4ba598de1c97ad4acfc79d1a9b80880bef2b88331df5020deec8e2` |
| Isolated parks / sparsearray | 10 / 94 | same parks SHA |
| Maven parks / sortedtable | 10 / 94 | same parks SHA |

Injected invalid Java environment options are stripped in all four isolated controls; they would prevent ordinary JVM startup if forwarded. Every positive ends with healthy idle registry, complete initial/final pins, closed manager, zero nested descendants and one parent-job process. The small sources remain below the eight-GiB registration threshold, so these runs use real **normal-availability decisions**, not cache exceptions. Their four-GiB job peaks range **1,285,300,224 to 1,355,386,880 bytes**; measured maximum guard call is **16 ms**.

Seven contained negative controls pass: wrong source SHA (before Java launch), owned-work quota, disk-free floor, overall deadline, constrained aggregate commitment, policy rejection and cache-operation timeout propagation. The last two inject a fault into an actual owned approved Java launch through the test driver; the production CLI has no such switches. They prove terminal cleanup/propagation without changing host counters or inducing host pressure.

The same larger raw fixture completes under a four-GiB cap with **653,963,264-byte peak**. With a **536,870,912-byte configured cap**, Java fails a native allocation and exits one; the raw job peak is **538,222,592 bytes**. Preserve both facts: this Windows peak counter is not an exact proof that instantaneous charge never exceeds the configured cap. The first harness incorrectly asserted peak <= cap and is retained as failed V2; fresh V3 checks the exact configured limit, actual allocation failure, larger-cap positive and terminal cleanup. Crash/replay paths are now owned outputs.

An independent native nested-job control verifies real child/grandchild identities and inventories all members. Windows also creates an owned `conhost.exe`: **three nested processes / four including the monitor**, followed by **zero nested / one parent process** after termination. Two earlier harnesses assumed exactly two members and are retained as failures; the final control checks the entire actual inventory and termination. No process outside the private jobs is targeted.

## Actual nine-GiB evidence, expiry and refresh

The real-node prefix is copied to a fresh C: proof file, full source/target SHA `9689449adb3e569c4663064961004a67121b3e024ce67487250ec57d816c4120`, and mapped using the actual instrumented SDK. The pinned fixture's sampled coordinate checksum remains **13054287689058026402 unsigned**. The manager observes all **2,359,296 unique pages / 9,663,676,416 bytes** in an initial **0.625s**, with unchanged target page-fault counts.

The new collector mints evidence from actual retained claims/leases, then a hypothetical seven-GiB-available host input passes the pure policy. After **2.1 seconds of real elapsed time** without resampling, the original timestamp is unchanged and the same hypothetical low-availability decision rejects as stale. Four distinct completed sample starts then exercise refresh: **40 decisions retain fresh evidence during pending refresh**, **46 hypothetical decisions allow**, and **20 reject while evidence is still expired**. No timestamps or resident-page counts are forged. Retirement clears collector authority, closes leases before claims and ends with all nine views retired, child zero and unchanged full data SHA.

Actual available RAM stays above **43,459,964,928 bytes**. Inner 512-MiB peak is **212,627,456 bytes**; outer two-GiB control completes in **28.032s**, peak **225,071,104 bytes**. The mapping fixture is explicitly pinned qualification code; it is not a production CLI main class. **No actual low-memory production exception or full-build speedup is claimed.**

## Handover phases

- [x] **EL-01:** new approved-command/recipe launcher, versioned source, environment sanitization and actual PID/birth/job binding.
- [x] **EL-02:** retained aggregate caps/reservations/heavy slot, asynchronous audits/disk bounds, deadlines, terminal cleanup and evidence factory.
- [x] **EL-03:** both approved artifacts through actual CLI, five byte-identical complete archives/full QA, seven rejection receipts and actual nested descendant termination.
- [x] **EL-04:** 296 Windows tests, 20 Linux launcher tests and actual nine-GiB collector/real-time expiry/refresh/retirement control.
- [ ] **EL-05:** hot-prefix/cold-tail and cold-prefix/hot-tail coverage, early-stop sampling and guard/Java parser/node-lookup performance replay on the actual same-way trace. Do not reopen retained stores through writing factories or treat raw prefix sampling as lookup proof.
- [ ] **EL-06:** complete managed core option/input inventory integration, fresh profile-bound dam/source contexts, per-volume/C: scratch accounting and recorded JVM memory-return qualification. Keep evidence continuity under unrelated registry changes explicit.
- [ ] **EL-07:** fresh complete Europe core + land cover + 117-owner building export + cemetery assembly, all 59 families/full QA/native/context/styles, then planet admission/capacity/output acceptance. Full Linux native/offline-machine conversion remains separate.

[Frozen evidence](evidence/rbt-cache-launcher-20261025.json) retains sources, exact requests/commands, accepted/rejected controls, failed harnesses and raw snapshots. Primary namespaces are `test-output/rbt-cache-launch-native-v1/v2/v3`, `rbt-cache-launch-maven-v1`, `rbt-cache-launch-python-v1`, `rbt-cache-attestor-native-v1` and `rbt-cache-child-job-native-v1/v2/v3`. Do not edit or rerun executed artifacts in place. Shared input data, stable target, published maps and all 21 legacy global-building pins remain unchanged; all qualification workers are terminal.
