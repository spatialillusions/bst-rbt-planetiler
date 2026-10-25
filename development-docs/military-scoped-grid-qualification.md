# Military-only grid qualification and next adoption phases

25 October 2026. The opt-in military recipe now works with **both global grids left at `planetiler`**. Its complete archive preserves all **18,919 military tile payloads and the whole archive SHA256** from the original-qualified family. Actual old/default, new/off and new/on 54-layer Washington builds also pass complete QA: every observed non-military layer payload is unchanged. This completes **DR-05** in the [raw-source adoption plan](disdi-raw-source-and-adoption.md). Managed controller/source/native-pool publication adoption remains **DR-06–08**; broader US and scale gates remain open.

## Implementation and defaults

`--military-grid=planetiler|tippecanoe` defaults to `planetiler`. `militaryGrid` records the actual selection in the build manifest. The option only selects original polygon/point grids for `us_military_installations_polygon` and `us_military_installations_label`. Existing global `--polygon-grid` and `--point-grid` behavior, including existing land-cover/cemetery callers, is preserved.

Layer-aware checks cover SDK source/final rounding, military rectangle clipping, tiny-reducer signed-area decoding/orientation/simplification, original polygon import keys, point import keys/order, Wagyu checks and label transport metadata. Old public/global helper overloads remain available. Native cleanup and original label handling still require their own explicit options; selecting a grid does not silently enable them. Land-cover reduction still requires its global original polygon grid.

The original point filter now recognizes the original z0 antimeridian copies before raw buffer eligibility. Actual SDK tests emit the wrapped east/west copies; private world32 coordinates/source order are removed before final output. A separate executable built from pinned original C++ functions checks **71 cases** across z9–13: both axes, minimum/maximum buffer boundaries ±1 world32 unit, exact boundary inclusion, both world wraps and Jim Creek's pre-rounding rejection. No candidate code supplies its expected counts.

Original source revision is `4f2621186acfec33b63ddf636f665623c0fef2dd`. `tile.cpp` is obtained from that exact Git object in the pristine WSL oracle, and compared with the retained working file. The probe compiles unchanged original point-clipping overloads and world-wrap block, with a bounded driver replaying every ancestor. The fixture `src/test/resources/fixtures/military-point-eligibility-original.json` records source/extraction/compiler/driver/binary hashes. Local reproduction sources, executable and resource receipt are in `test-output/military-scoped-point-oracle-v1/`. This synthetic clipping fixture adds no external geographic source data.

## Build qualification

Both isolated and standard Maven builds pass **267 tests**, zero failures/errors/skips. The suites include every captured final native military renderer control, existing original land-cover controls, real pipeline integration and command/carrier/group/order spool conservation. Python/Node maintained code is unchanged; its previous **135/50** qualification remains separate and was not rerun for this Java/SDK change.

| Artifact | Location | SHA256 |
| --- | --- | --- |
| Isolated profile | `test-output/parallel-stages-development-v44-scoped-military-grid/profile.jar` | `bb92451b548232dad8c69f7643f6fcdb613237d5d0e790a33121c01e4f49cc77` |
| Maven profile | `test-output/military-scoped-maven-v1/profile-v1.jar` | `5f4a5c1cc32215f301a2b8f564ee83ec65a922b5a7fb2b2e2356cfc5f4c2df57` |
| Isolated SDK renderer class | Within isolated profile | `5806563c07d3ef2c219f7f198acb5ef3e1310ee25cc57cdf71b2d5f41ec605e1` |
| Maven SDK renderer class | Within Maven profile | `4cb096f3cb42444d2a034273d377ff550cb5057d617f1cc01c81915c097b15bf` |

Complete `javap -private` output independently matches the preceding qualified renderer for both build variants; there are no new nested renderer classes. These two exact hashes extend the existing strict allowlist. Unknown hashes still reject. The first v43 full-suite attempt is retained: its focused tests pass, but the finish adapter rejects the new unqualified fingerprint. After API verification and the explicit allowlist addition, fresh v44 and Maven suites pass. Stable `target/` and all earlier frozen profiles remain unchanged.

## Complete military family

Actual isolated and Maven builds use the raw-derived DISDI package/receipt from [DR-01–04](disdi-raw-source-and-adoption.md), two shared bounded native workers, global grids `planetiler` and military grid `tippecanoe`. Both yield **3,915,776 bytes**, SHA256 **`024005f45eef4e3433ec795fa3ee07fde41a81cf91d36bab8157910fbf00f409`**:

- `test-output/candidates/military-global-v38-scoped-grid.mbtiles`
- `test-output/candidates/military-global-v39-scoped-maven.mbtiles`

Both pass full four-worker QA: **18,919 tiles / 23,390 feature instances / zero errors**. Independent complete comparisons preserve every compressed tile payload against the previously qualified archive, including all **18,906 polygons + 4,484 labels**, numeric carriers and feature sequence. Therefore the existing 35 byte-identical military-only style pairs retain their exact archive input; this checkpoint does not claim a new full-basemap visual acceptance. Original compressed exporter bytes remain a separate matter, as described in the preceding family qualification.

To reproduce a fresh direct family build, initialize the pinned toolchain and native DLL as in the [Wagyu operations](military-wagyu-operations.md), then use fresh paths:

```powershell
$env:RBT_PROFILE_ARTIFACT = (Resolve-Path 'test-output/parallel-stages-development-v44-scoped-military-grid/profile.jar').Path
$env:RBT_HEAP = '2g'
.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 8192 --seconds 1800 --receipt test-output/military-scoped-NEW.resource.json -- powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Measure-Rbt.ps1 -RunId military_scoped_NEW --layers=us_military_installations_polygon,us_military_installations_label --osm-path=src/test/resources/fixtures/complete-river.osm.pbf --output=test-output/candidates/military-scoped-NEW.mbtiles --bounds=world --minzoom=9 --maxzoom=13 --threads=4 --render-threads=8 --jts-graph-keys=uniform --nodemap-type=sortedtable --nodemap-storage=mmap --tag-compatibility=upstream --polygon-grid=planetiler --point-grid=planetiler --military-grid=tippecanoe --tiny-polygon-reduction=military --military-cleaner=wagyu --military-labels=tippecanoe --geometry-native-workers=2 --disdi-path=test-data/prepared/adapters/disdi-raw-linear-v1/selected.gpkg --disdi-manifest=test-data/prepared/adapters/disdi-raw-linear-v1/selected.source.json
```

This command intentionally selects only the two auxiliary military layers. Its small complete fixture satisfies the OSM entry point; it is not the OSM input for a full basemap. Use full QA and complete archive comparison as recorded in `test-output/military-scoped-family-v1/`, rather than accepting an exit code alone. Select the Maven artifact separately for the second build path.

## Direct complete-core conservation

Three actual 54-layer runs use the same complete-member Washington PBF: **278,085,082 bytes**, SHA256 `1b90957c5909003728a9f840511dd757b36d0c388ac38670078dc89a57341c38`. Processing bounds are `[-77.7,38.4,-76.3,39.5]`. This is the existing regional parent with declared processing context, not global relation/context closure. Both profile versions receive fresh, independently verified dam indexes bound to their exact profile/source/mappings/graph mode. Each index contains **418 targets / 722 envelopes**. All consumed auxiliary files/receipts, including full global NGA contexts and the selected raw DISDI override, are inventoried and pinned.

All runs use uniform graph keys, eight OSM/render/join/finish/water/QA workers, an 8-GiB heap, a 16-GiB aggregate cap and two shared native slots. Uniform mode remains explicit and experimental; this grid work does not change its default.

| Run | Tiles / instances / QA errors | Elapsed / peak aggregate commit | Whole archive SHA256 |
| --- | --- | --- | --- |
| Old qualified v42, military default | 1,506 / 2,759,050 / 0 | 86.641s / 5.02 GiB | `55c61ace5d0d4a175ea0fdb741bc3a84c6539fa844a2336a4a0a6331797c721c` |
| New v44, military disabled | 1,506 / 2,759,050 / 0 | 85.141s / 4.65 GiB | `55c61ace5d0d4a175ea0fdb741bc3a84c6539fa844a2336a4a0a6331797c721c` |
| New v44, military fidelity enabled | 1,506 / 2,759,050 / 0 | 86.641s / 4.68 GiB | `11ed5383de2bb2187c1de351b9a86fd42c6430b35122d160162b2b4151e67f33` |

The first two archives are byte-identical. A four-worker opaque-layer comparison independently checks **all 23,195 layer payloads**. Enabled versus disabled preserves **all 22,869 non-military layer payloads**, without canonicalizing geometry, dictionaries or commands. **46 of the 52 non-military core layers** are active. The six absent layers are `adm0_label`, `adm0_line`, `culvert_point`, `glacier_polygon`, `grain_point` and `grain_polygon`; no observed-feature claim is made for them. Only the two military layers may change in this control.

Disabled runs have the exact unopened pool summary `{completedCalls: 0, workers: 0}`. Enabled mode completes **393 Wagyu calls**, with two closed, non-failed sessions, original kernel identity, 2-GiB per-process ceilings and complete hashed call receipts. Every call is military `wagyu-clean`, in recorded sequence, with no non-grid coordinates. This diagnostic independently verifies actual execution; the existing managed controller still rejects native work until DR-07 is implemented.

Commands, source inventory, dam proofs, per-run memory/QA/native evidence and both complete comparisons are in `test-output/military-scoped-core-v1/`. The elapsed numbers are regional diagnostics. Some bounded helper work overlaps; no performance improvement or planet capacity claim follows.

## Next developer tasks and verification

- [x] **SG-01 / DR-05:** Implement and record the military-only grid, qualify both SDK/build variants, original boundary/wrap fixtures, complete military archives and direct unaffected-core conservation.
- [ ] **SG-02 / DR-06:** Add explicit opt-in managed parameters and packaged capability checks before costly source reads. Preserve old recipe defaults/signatures. Inventory the exact selected raw manifest/package, forward their paths, and sign all actual options, native helpers/configuration/DLL/GIS runtime identities. Test stale profiles, changed source/configuration, ignored options and cache rejection before launching a large PBF.
- [ ] **SG-03 / DR-07:** Add strict native publication verification for the selected military recipe. Reuse the observed 393-call diagnostic as a positive control and the exact unopened schema as the legacy negative control. Verify actual request/helper/kernel identities, per-call hashes/counts/operations/sequence, closed non-failed sessions, process/worker ceilings and aggregate memory. Legacy native work must still reject. A region without eligible military geometry may legitimately make zero calls.
- [ ] **SG-04 / DR-08:** Execute the complete managed 54-layer US control with fresh profile-bound dam/source context, valid cache reuse, changed-pin/ignored-option rejection and final family/assembly provenance. Repeat every unaffected-layer payload check. The direct control here closes its algorithm regression subtask; it does not close managed publication/cache acceptance. Add targeted source cases for the six absent layers where applicable.
- [ ] **SG-05 / DR-09:** Continue US road/shooting/official-name/border/context and full-style cases, then country/largest-task/Europe and planet capacity gates. Use the existing [US verification plan](us-regression-and-large-area-verification.md) and [scale plan](country-to-planet-validation.md). Do not infer whole-planet correctness or resource bounds from this regional run.

[Checked-in evidence](evidence/military-scoped-grid-20261025.json) binds **3,197 frozen artifacts** in `test-output/military-scoped-handover-v2/artifact-manifest.json`. The first handover index correctly stops on the unopened legacy pool's missing `failed` field; fresh v2 verifies that exact zero-worker schema separately and requires complete failure/session evidence for enabled mode. The failed first index and its source/resource receipt are retained. Executed diagnostic drivers are immutable; copy them to fresh namespaces for new experiments. All jobs from this checkpoint are terminal; no new Europe or planet build was launched.
