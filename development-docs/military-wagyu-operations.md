# Original military polygon cleanup: implementation and verification

**Later complete-family result:** [Military label/family qualification](military-labels-and-family-qualification.md) now closes WK-06: all **18,906 polygons + 4,484 labels** match the original with exact carriers/sequence, and all 35 military-only five-style PNG pairs are byte-identical. Both build suites pass 261 tests. Earlier label residuals below describe the preserved polygon-only checkpoint; source/controller and broader US/scale adoption remain open.

25 October 2026. The opt-in original Wagyu backend closes the tested military polygon geometry gap: **all 18,906 original polygon instances match**, with no previously matching instances lost from the old baseline, raw pilot or parent-clipped JTS pilot. Complete QA passes **18,919 tiles / 23,391 instances / zero errors**. Labels, raw FileGDB ingestion, managed-controller adoption, broader US visual/context tests and Europe/planet admission remain open. This continues [the clipping/build handover](military-clipping-and-build-handover.md), MC-05; it does not adopt the pilot as the default.

## Why cleanup needed an original kernel

The original `tile.cpp` comment calls this Clipper cleanup, but the pinned `clip.cpp` actually uses **Mapbox Wagyu**, positive-fill union. JTS snapping/fixing removes some vertices retained by that operation. Raw clipping and DP equality alone therefore did not reproduce final polygons.

The backend vendors 52 pristine source/header/license files from Tippecanoe **`4f2621186acfec33b63ddf636f665623c0fef2dd`**, with per-file hashes in `vendor/wagyu-provenance.json`. `scripts/build-wagyu-kernel.py` verifies them, extracts the original area/remove-noop/decode/cleanup/coalesce functions, and compiles `native/wagyu-kernel.cpp` using the existing checksum-pinned Zig 0.15.2 Windows x64 compiler. Successful geometry arithmetic is unchanged. The original fatal `/tmp/wagyu.log` branch is replaced with a rethrow through the C ABI; the worker/Java failure path retains diagnostics and input instead of assuming a Linux filesystem.

Native cleanup retains the original scale-by-16 attempt and whole-input retry at scale one when fractional intersections occur. It retains original large-group recursive coalescing at 100,000 commands. The transport preserves source ring order and invalid/self-intersecting inputs: no GEOS parsing, pre-snapping, JTS fixing or normalization precedes Wagyu.

After tiny reduction and integer DP, military polygons round directly to integer output coordinates and use original cleanup. Tile-side cleanup runs again **only when multiple features were coalesced**, matching the original `coalesced` condition. Repeating it on singletons was a real implementation error: intermediate v21 improved to 18,877 matches but lost 11 JTS matches and left 29 residuals. Correcting that condition produces v22's complete polygon match. Keep the failed controls and intermediate outputs; no test tolerance was relaxed.

## Parallelism, bounds and identity

`--military-cleaner=wagyu` is explicit and requires `--tiny-polygon-reduction=military --polygon-grid=tippecanoe`. Default `jts` retains its earlier behavior. The new mixed worker adds operation 3 to the existing framed protocol, retaining the original union and MakeValid implementations. All three operations share `NativeGeometryWorkers`; there is no new per-renderer pool.

`--geometry-native-workers=1..8` bounds the process pool. Each native worker has a **2-GiB process commit limit**, the existing **120-second request timeout**, **64-MiB WKB input/output budgets**, and a **2,000,000-vertex Wagyu ceiling**. Integer coordinates are limited to absolute 2^25. Input counts/types/closure/integer values, output validity/type/vertices, receipt sequence/bytes/hashes and DLL/config/helper identities are checked. A worker failure poisons the shared pool and aborts peers; it cannot silently fall back or skip geometry. Java planning includes native reservations, including serial GEOS services if combined with the pool.

The actual v22 run uses eight source/render workers and **two shared native workers**, reaches two concurrent calls, completes **17,927** native requests and closes both processes normally. Generation takes **23.878 seconds**, aggregate job peak committed memory **1,496,334,336 bytes**, under an 8-GiB outer job with a 2g Java heap. This small complete auxiliary-family run is slower than JTS's 8.903-second control; it is a fidelity improvement, not a planet speedup claim. Both timings overlap bounded qualification work and are diagnostic.

`config/wagyu-kernel.json` pins the provenance, extracted functions, driver and DLL. Qualified stripped DLL SHA256 is **`b3ea04abcadd6722aa5ba8929640300ddd78c061ffab48aae031d7f22f4f6558`**. Fresh builds v7 and v8 are byte-identical. Installed native code and licenses live under `.tools/wagyu-kernel-v1`, in the checkout. All compile caches/logs, native receipts, source data and generated archives stay under project inputs/outputs in **D:\geodata**, through the repository junctions. See [storage operations](geodata-storage-operations.md).

## Reproduce and verify

Use the pinned Windows GIS Python, JDK and Zig toolchain. On an unprovisioned machine, initialize the existing toolchains and use `scripts/build-tiny-polygon-oracle.py --download` for the checksum-locked compiler/source setup, as described in [tiny-polygon operations](tiny-polygon-reduction-operations.md). Build the DLL before running the new integration tests. A normal base conversion does not need the DLL unless this backend is selected.

```powershell
.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 8192 --seconds 900 --receipt test-output/wagyu-build-NEW.resource.json -- .tools/geo/python.exe scripts/build-wagyu-kernel.py --output-directory test-output/wagyu-build-NEW --install
```

Use fresh output/receipt names. `--install` refuses an existing namespace; omit it when independently rebuilding an already installed qualified DLL. Do not overwrite a frozen DLL in use. Installation includes the upstream Tippecanoe, Wagyu, geometry.hpp and variant licenses. A changed compiler/source/binary must use a deliberately qualified new lock/namespace, never an edited acceptance hash alone.

Actual qualified isolated profile: `test-output/parallel-stages-development-v36-wagyu-coalesced/profile.jar`, SHA256 **`0c5532dfa447f0bf6c13fc5f2a96f26294db8250d5533856360759c2070c8d49`**. It passes all **254 Java tests**, zero failures/skips. The actual standard Maven build in `test-output/military-wagyu-maven-v2/` also passes **254 tests**, zero failures/errors/skips; `profile-v1.jar` SHA256 **`9b69264db7c132112dffca93b7e2a4551f81bfc20130567ab01496f661a7c5fd`**. The frozen stable `target` is unchanged. These differently packaged/debugged JARs are not claimed byte-identical.

The real standard-Maven v25 military build passes complete QA and preserves **all 18,919 v22 compressed tile payloads**, including the complete archive SHA256. Commands/resources and the independent comparison are in `test-output/military-wagyu-maven-output-v1/`. The final maintained builder's v10 repeat also reproduces the pinned DLL; it snapshots its executed script/config/provenance/driver and resolves the install destination before checking `.tools` containment.

Use `military-wagyu-comparison-v2/run.py` and its complete command/resource receipts to reproduce the paired controls with fresh paths. Select the isolated artifact through `RBT_PROFILE_ARTIFACT`, a 2g heap, world bounds, z9-13, both military layers, the explicit grid/reduction/cleaner options above, and the verified **`disdi-linear-v3`** GeoPackage/manifest. Its source SHA256 remains `2e5da04794f8a30eeb91f109c98cff740675c2e1558e01f2369a7bab642a1856`. The OSM fixture is only a launcher requirement; these auxiliary layers do not consume OSM. Do not substitute a different source version or claim the default curved/raw source is qualified.

| Zoom | Original polygon instances | Final canonical matches | Previously matching lost |
| --- | ---: | ---: | ---: |
| 9 | 628 | 628 | 0 |
| 10 | 1,043 | 1,043 | 0 |
| 11 | 1,869 | 1,869 | 0 |
| 12 | 4,102 | 4,102 | 0 |
| 13 | 11,264 | 11,264 | 0 |
| Total | **18,906** | **18,906** | **0** |

Final archive `test-output/candidates/military-global-v22-wagyu.mbtiles` is **3,932,160 bytes**, SHA256 **`246a0f2ba2aab7528eedc1b9779e55f9c309397eeff4bc58a5fec777857b5200`**. The comparison checks every tile, feature ID, attribute, numeric carrier and canonical polygon path, retaining all vertices except consecutive duplicate points and ignoring ring origin/direction/part order. All polygon per-layer sequences agree. This is not a claim that encoded geometry commands, compression or whole MBTiles bytes equal the original.

Pilot-off v24 preserves **all 18,926 earlier compressed payloads** and the full earlier archive SHA256 `14a7f6547a2bfdebb3ed423973fefce7aeb38e9ddbd5e5ea984480d6fb79c293`. Explicit JTS v23 preserves **all 18,919 parent-clipped payloads** and full earlier archive SHA256 `f55958608455f5dc8015de725c753858a44e4fc391664af784a176bdf30e4bd2`. Full four-worker QA passes all three outputs. Baseline/raw/JTS complete delta reports preserve **all** previous exact polygon matches; v22 recovers the remaining 291 JTS residuals.

Independent regression fixtures retain 189 actual original scaled/cleaned streams across 175 tiles, backed by the observer's conservation of all 18,906 original payloads, and both formerly lost final tiles. Python verifies every ordered cleanup command, invalid-input WKB transport, budgets/receipts and wrong-DLL rejection. Java verifies the two actual original final outputs, concurrent mixed operations through exactly two bounded processes, and all earlier renderer/geometry contracts. Original native fixtures and attribution are documented in `src/test/resources/fixtures/README.md`.

The complete **131 Python tests** and **50 Node tests** also pass, with zero skips. Python's full run and source pins are retained in `test-output/wagyu-tooling-v1/`; Node's aggregate resource receipt is `test-output/wagyu-node-tests-v1.resource.json`. Earlier failed compile probes remain available, including Windows newline extraction, unsupported linker flag, a static archive mistakenly named DLL, and path-dependent PE debug identity. The maintained builder now checks file magic and pins the stripped reproducible binary; those earlier probes were never installed.

## Junior handover checklist

- [x] **WK-01:** Identify original Wagyu positive-fill operation; preserve source/license and compiler identities; compile bounded Windows component.
- [x] **WK-02:** Compare all 189 actual original cleanup streams; retain per-tile ordered multisets and original exporter conservation.
- [x] **WK-03:** Add opt-in shared-pool backend, integer WKB transport, identity/budget/failure checks and actual concurrent lifecycle tests.
- [x] **WK-04:** Correct singleton/coalesced cleanup condition; both isolated and standard Maven suites pass 254 tests. Retain failed v34 test setup/exception controls and intermediate v21's complete losses.
- [x] **WK-05:** Run complete family QA and native/baseline/raw/JTS comparisons. All 18,906 polygons match; all old matches and both disabled/JTS archive payloads are preserved.
- [x] **WK-06:** [Complete original label qualification](military-labels-and-family-qualification.md) restores the 2,118 integer/2,366 float carriers, removes the extra raw-buffer occurrence and reproduces original coincident source order. All 4,484 strict original labels and sequences now match; complete family/data/style controls pass.
- [ ] **WK-07:** Qualify raw FileGDB/GDAL-compatible source preparation and explicit controller/signature/capability support before adopting this backend in managed builds. Never bypass a frozen profile/source/helper check.
- [ ] **WK-08:** Complete broader identical-input US/style/context and largest-task/memory gates from [US verification](us-regression-and-large-area-verification.md), then [country-to-planet validation](country-to-planet-validation.md). Sweden has no qualifying US military inputs; its earlier success does not establish these gates.

Whole military-family/release parity remains false because labels differ. Contours/peaks remain optional and separate. No new Europe or planet job is admitted by this qualification.

[Checked-in evidence](evidence/military-wagyu-20261025.json) indexes immutable build, source, native, candidate, comparison and resource artifacts. Its full local manifest is under `test-output/military-wagyu-qualification-v1/`. All jobs from this qualification are terminal.
