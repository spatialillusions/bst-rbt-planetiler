# Automatic workers, Windows/Linux and offline operation

**Latest qualification:** fresh automatic core/land-cover/cemetery producers and the versioned portable JDK resolver pass current controls; the complete Python suite is now **170 tests**, Java is **268 tests in each build path**, with 13 additional Linux JDK/owner-helper controls. [Europe source publication/cache is terminal and successful](europe-source-publication-20261025.md), with automatically selected 16 native I/O threads. The initial evidence section below remains a historical checkpoint. Complete Linux conversion, adoption in remaining controllers and clean disconnected-machine acceptance remain open.

**Compatibility correction:** portable discovery now lives in `scripts/lib/java_toolchain_portable.py`, explicitly imported/signed by fresh parallel core/family producers. The original `java_toolchain.py` is restored byte-for-byte because the completed global building archive pins it; a regression test and actual owner export verify compatibility. Do not edit frozen helper bytes for new behavior. [Current proof/storage alias fixes](europe-completion-and-us-basemap-operations.md) also verify all 21 parent pins, fresh automatic core/cache/archive conservation and Linux tests. Earlier module paths below describe the initial checkpoint; full Linux/offline deployment remains open.

25 October 2026. These are implementation requirements for future work: support both Windows and Linux, keep source acquisition separate from conversion, and make a disconnected installation reproducible from transferred data and matching runtime packages. This does not establish complete Linux/offline support today.

## Implemented automatic worker selection

`scripts/lib/hardware_policy.py` uses only the Python standard library and makes no network requests. Windows and Ubuntu/WSL detection and the policy tests have been executed. The current Windows host has an Intel i5-13600K, 14 physical cores, 20 logical processors and 63.6 GiB usable RAM. WSL currently exposes the same 20 processors but approximately 31.1 GiB RAM; its memory budget must be chosen independently.

Preview without building or downloading anything:

```powershell
.tools/geo/python.exe scripts/hardware-plan.py --heap 8g --job-memory-mib 16384
```

```sh
python3 scripts/hardware-plan.py --heap 8g --job-memory-mib 16384
```

Fresh runs of `build-country-core-parallel.py` and `build-independent-family-parallel.py` now default their worker options to `auto`. Each accepts explicit integer overrides. The core also accepts `--water-union-threads`; the independent family has no water stage. For example, add `--threads 20` to override only the source budget. Omitted options and explicit `auto` mean the same thing. Old frozen controllers/outputs retain their recorded settings; use fresh work/output directories when adopting this version.

The effective CPU budget is the minimum of logical processors, process affinity and a detected CPU quota. Linux discovery resolves mounted cgroup v1/v2 CPU/memory controllers and their visible ancestors. Process affinity reflects an applied CPU set; quotas can be fractional. Windows queries process affinity and the current job's CPU/memory limits. Available memory is bounded by physical availability and detected container/job limits. On machines with multiple Windows processor groups, the affinity query is conservative for the queried group; whole-machine group-aware optimization remains unqualified. Hidden ancestor job/container restrictions can still require an explicit smaller budget. The operating-system enforcement layer remains authoritative.

Policy `hardware-worker-policy-v1` deliberately chooses stage-specific pools:

| Operation | Automatic rule | Current host, heap 8 GiB / job 16 GiB |
| --- | --- | --- |
| Planetiler source | Approximately 80% of effective CPUs, at least one, maximum 32; additionally at most one per 256 MiB heap | 16 |
| Join / finish-render / water | Approximately half the effective CPUs, maximum 8; additionally at most one per 512 MiB heap | 8 each |
| Native core | At most two, reduced for CPU/memory limits | 2 |
| Native land cover with GEOS/PostGIS | At most six, approximately one per three effective CPUs, reduced for memory limits | With heap 8 GiB: 3 at job 16 GiB, 6 at job 32 GiB, if free memory permits; remeasure on real inputs |
| Full archive QA | At most eight effective CPU workers | 8 |
| Small-file provenance hashing | At most four effective CPU workers | 4 |
| Native OSM I/O recommendation | At most sixteen effective CPU workers | 16 |

The native reservation is conservatively `heap + max(4 GiB, native workers * 2 GiB) + 2 GiB overhead`. It must fit the declared job budget, detected memory limit and available memory after a 2-GiB planning reserve. A single native worker can retain two separate legacy native processes. Insufficient space fails before large source hashing/generation; the policy never silently increases the job cap or changes the heap. Explicit counts remain bounded (1–32 for ordinary workers, 1–8 for native workers); explicit native counts must fit the same memory calculation. Explicit CPU overrides may deliberately oversubscribe affinity/quota and require measurement.

These are versioned starting heuristics, supported by the [actual 8/16/20 trials](europe-admission-and-thread-budgets.md), not a universal optimum or measured Europe/planet capacity. They do not change any geometry algorithm. Pools have different lifetimes; their counts are not a promise that every stage uses every processor. Defaults for heap, disk and whole-job admission remain explicit existing budgets.

While holding its work lock, a controller creates `WORK/hardware-plan.json` exactly once. It records the platform, effective resources, requested overrides, policy version and selected counts. The plan and helper bytes are hashed into the build signature and the plan is retained as publication evidence. Cache reuse recomputes the recorded policy against the **recorded** hardware, without retuning from transient free RAM. Changed requests or changed/tampered policy selections reject. A new computer or a new tuning experiment uses a fresh work/output namespace. Actual build arguments, native sessions and complete parallel QA must still match the selected settings. Existing host reservation, process ownership and kernel limit checks remain in force on a fresh generation.

The standalone tool's `io_threads` is a recommendation only. The active Europe source controller retains its explicit `--io-threads 16` and every pinned byte. Other existing preparers, building/merge controllers and legacy launch wrappers have not yet adopted this policy. Do not pass `auto` to a legacy integer-only wrapper.

## Platform and network audit

| Component | Current position | Required work |
| --- | --- | --- |
| Hardware planning | Standard-library Windows/Linux; real WSL smoke and tests pass | Maintain platform and limit tests; add a physical Linux CI/control host |
| Java profile / SDK | Pinned artifacts already local | Qualify complete matching outputs with a Linux JDK; preserve platform provenance |
| Python JDK discovery | Validates pinned Temurin release on environment, portable and PATH candidates; returns `Path` on both OSes | Transfer/install the matching OS/architecture JDK; no arbitrary system-Java fallback |
| Job enforcement and measurements | Windows Job Objects / PowerShell measurements verified | Linux aggregate process-tree/cgroup enforcement, owned cancellation, timeout/OOM cleanup and equivalent receipts |
| GEOS / GDAL / osmium | Windows environment lock and DLL paths | Matching Linux lock/runtime, platform-neutral library resolution and source/geometry qualification |
| Wagyu | Vendored original code, Windows DLL and compiler recipe | Linux shared-library build/exports/ABI, version/hash manifest and the same independent C++/archive tests |
| Launch/build tooling | Several `.ps1`, `.exe`, `.cmd`, semicolon and Windows path assumptions | Portable Python orchestration, path-separated classpaths and small OS adapters; no shell-string business logic |
| Data locations / receipts | Shared geodata layout, but many receipts sign absolute drive paths | Logical data roots and an audited relocation contract that preserves immutable historical evidence |
| Offline source conversion | Local prepared snapshots exist; end-to-end disconnected operation not yet qualified | Complete dependency bundle, missing-input preflight, clean-machine no-network conversion/QA/preview |
| Offline source-code build | `scripts/Build.ps1 -Offline` passes Maven `--offline` to install-file and build | Transfer a complete Maven repository and toolchain; qualify a fresh isolated offline build; Linux build launcher still pending |
| Original ABT oracle | Small original fixtures work in WSL | Export/import its separate native/database runtime and caches if disconnected oracle tests are needed |

Maven's [3.9.11 CLI reference](https://maven.apache.org/ref/3.9.11/maven-embedder/cli.html) defines `--offline`. Missing cached artifacts must fail, not trigger provisioning. This option covers Maven dependency resolution, not an independently enforced network sandbox. `Build.ps1` still defaults to its previous online-capable mode. `Initialize-*`, source-download scripts and live upstream refreshes belong to a connected preparation workflow and must never run implicitly in a disconnected conversion.

The [Linux kernel cgroup documentation](https://www.kernel.org/doc/html/latest/admin-guide/cgroup-v2.html) and [Windows process-affinity API](https://learn.microsoft.com/en-us/windows/win32/api/winbase/nf-winbase-getprocessaffinitymask) define the limits inspected by the planner. Detection is a planning input, not aggregate resource enforcement.

## Handover phases and acceptance checks

### HP-01 — Portable automatic concurrency

- [x] Discover Windows/Linux CPU affinity, CPU quota and memory constraints without network or additional packages.
- [x] Version stage-specific heuristics, support explicit overrides and reject invalid/native-memory-oversubscribed requests.
- [x] Adopt and sign frozen plans in the maintained parallel core/independent controllers. Keep old completed producer evidence intact.
- [x] Test nested cgroup v1/v2/namespace limits, fractional CPU budgets, memory pressure, explicit counts, frozen cache stability and changed/tampered requests on Windows and Linux.
- [x] Complete actual automatic core/family generation, full archive equality, complete QA, cache and changed-request controls; record evidence below.
- [ ] Adopt automatic I/O in a new version of the maintained extractor. The completed Europe supervisor already selects it automatically, but the underlying legacy extractor still uses explicit settings. Preserve source/cache identity and qualify full byte equality/member audits in a fresh namespace.
- [ ] Adopt the policy in fresh building/export/merge/validation/adapter controllers, with an operation-specific memory/I/O ceiling. A scan of existing explicit worker defaults is the inventory; do not mass-rewrite frozen historical runners.
- [ ] Remeasure the chosen pools on Europe before any world-generation admission. Test lower/higher counts on the same frozen inputs and compare every output, not selected tiles.

### HP-02 — Portable runtime boundary

- [ ] Define a Python execution interface for launch, process-tree ownership, aggregate committed-memory admission, host-free guard, timeouts, measurement and terminal proof. Keep Windows and Linux implementations separate.
- [ ] Linux implementation: use an enforceable cgroup/container limit when available; explicitly reject unsupported enforcement instead of accepting an unenforced large run. Handle ancestor limits, CPU quota and OOM accounting. Do not fabricate Windows Job Object flags in Linux receipts.
- [ ] Select native libraries by OS/architecture from a platform runtime manifest; replace DLL and executable assumptions in shared logic. Package a locked Linux GIS environment and a Linux Wagyu library. JDK identity must remain pinned.
- [ ] Qualify owned cancellation, no orphan writers, aggregate child memory, deadlines, concurrent admission and recovery after an interrupted stage on both OSes.
- [ ] Run original native geometry controls, full Java/Python/tooling suites, same-PBF core/land-cover/cemetery fixtures and US military controls on both systems. Explain native/version/order differences before accepting any changed output.

Exit: the same portable command produces a fully validated regional archive on Windows and Linux with equivalent signed resource/source evidence. WSL hardware discovery alone does not meet this gate.

### HP-03 — Relocatable data and artifact identities

- [ ] Add explicit roots for shared raw geodata, project prepared data, outputs, runtime and temporary files. Use `pathlib`/argument arrays; never embed `D:` or a user's home directory in new conversion logic.
- [ ] New manifests use content identities plus root-relative logical paths. Validate that each resolved path remains under its selected root; reject traversal, ambiguous aliases and case-colliding names on transfer.
- [ ] Keep old receipts byte-for-byte. A separate relocation receipt maps each old identity to its verified new location, with source receipt hash, size/hash and platform/runtime identity. Make consumers verify this mapping explicitly; never relax provenance to basename matching.
- [ ] Test a Windows drive change, a Linux mount path, paths with spaces and symlinks/junctions. Changed source bytes or an incorrect mapping must reject before generation. Cached products whose runtime/controller identity changed require fresh work.

Exit: a fresh conversion/QA can consume the same verified data after relocation without editing input receipts or source code. Completed historical process paths remain historical facts.

### HP-04 — Prepare a disconnected bundle on a connected host

- [ ] Define a versioned inventory with role (runtime/build/preview/oracle), OS/architecture, version, size, SHA256, license/attribution, logical destination and dependency relationships. Include only the roles the target needs; record optional terrain separately.
- [ ] Inventory the raw OSM snapshot and its checksum; all configured ABT auxiliary snapshots and their manifests/credits; raw and prepared NGA/admin/hydrographic/DISDI and other catalog inputs; Overture building selections if building conversion is requested. Include all shapefile sidecars, GeoPackage databases and required prepared indexes. A PBF alone is insufficient.
- [ ] Include qualified profile and SDK JARs, matching JDK, locked Python/GIS/osmium runtime, GEOS/Wagyu libraries and runtime manifests. Include source/schema/config/helper bytes that receipts hash. Rebuild tooling (Maven/cache/compiler/vendor sources) is required only if the target builds software; runtime conversion must not depend on it.
- [ ] For building software, transfer the populated `.tools/maven-repository`, pinned build tools and their archives/checksums. Include plugin and test dependencies, not just top-level JARs. Use a fresh offline verify to prove closure.
- [ ] For preview, include matching Node/native renderer dependencies, TileServer GL runtime, five local styles, sprites, glyph/font ranges and licenses. Audit remote style/glyph/sprite URLs and replace them with local derived assets. Preserve supplied source styles.
- [ ] For optional terrain, include the separately versioned `contours.mbtiles`, its receipt/attribution and the optional generated style configuration. Base conversion must succeed without it.
- [ ] Create bounded parallel file validation and a small missing-dependency report **before** expensive planet hashing or any output. No fallback download. Transfer tools by OS/architecture; a Windows DLL/environment is not a Linux runtime.

### HP-05 — Clean offline acceptance and recovery

- [ ] Transfer to clean Windows and Linux test installations with different paths. Disconnect/block network for the test process in an isolated environment, without changing the working host's active jobs.
- [ ] Run dependency preflight, fresh regional conversion, native controls, full archive QA and local preview. Verify no external asset requests, DNS/network attempts or implicit package installation. Record the network restriction and process evidence.
- [ ] Compare complete decoded layers/feature order/types/extents and same-runtime archive bytes against the connected baseline. Run all five styles with local fonts/sprites, including no-terrain and optional terrain/peak cases.
- [ ] Exercise missing/modified input, absent runtime/cache dependency, incompatible OS/architecture, insufficient RAM/disk, interrupted generation and cache/resume. Each must stop clearly and preserve auditable partial evidence.
- [ ] Publish a transfer manifest, exact commands, expected outputs and platform-specific recovery notes. Mark offline support complete only after both target-platform runs pass.

## Verification evidence

Final checks pass **159 Windows Python tests**, **13 Linux hardware-policy/JDK tests**, and all **267 Java tests / zero skips** in an isolated Maven offline build. Actual WSL execution restricted with `taskset -c 0-3` detects four CPUs and selects four source/two geometry workers. The final policy also tests namespace-child ancestor limits and avoids double-charging physical host reserve against a pre-existing job cap.

Actual managed Washington automatic generation takes 90.906s including controller/QA; all 1,506 tiles pass, all 393 native calls verify, and the entire archive remains SHA `11ed5383de2bb2187c1de351b9a86fd42c6430b35122d160162b2b4151e67f33`. Unchanged cache takes 5.406s and preserves the exact plan; changing requested threads rejects without altering plan/archive. The independent Stockholm cemetery family runs inside a real 8-GiB aggregate cap with a 2-GiB heap, choosing source eight/join-render four/native two/QA eight. Its automatic and explicit one-thread builds have **417 tiles / 2,165 instances / zero errors** and the same entire archive SHA `c85b502b7069ebd738ae478b0de51db9cfe2ca92ecf25a1f69a7cf0298d6e564`. Both cache/rejection controls pass. These are regression/concurrency controls, not new original-RBT parity claims or fair timing benchmarks under concurrent load.

The offline Maven profile hash remains `5f4a5c1cc32215f301a2b8f564ee83ec65a922b5a7fb2b2e2356cfc5f4c2df57`; stable target remains `cc5ed155f81435167952e5b3c92e14d02f10f7332c348d2f1870c0a76d496183`. No Java/SDK/geometry algorithm changed. Use `scripts/Build.ps1 -Offline -OutputDirectory test-output/CHOOSE-FRESH/maven-build` for an isolated Windows build with new output beneath `test-output`.

Completed controls are under `test-output/hardware-auto-core-v3`, `hardware-auto-family-v2`, `hardware-platform-v3`, `hardware-tooling-v1` (offline Maven) and `hardware-tooling-v2` (final Python). Earlier failed/intermediate controls are retained and superseded, never rewritten. The checked-in [frozen evidence index](evidence/hardware-portability-20261025.json) records completed reports, source/runtime identities and the terminal Europe audit observations.

The initial source preparation failed its member-publication gate; the separately bounded same-planet recovery and [completed publication/cache proof](europe-source-publication-20261025.md) now resolve it. All pinned bytes were retained throughout both runs. Full Linux native conversion, source-root relocation, adoption in remaining controllers and clean disconnected end-to-end acceptance remain open as specified above.
