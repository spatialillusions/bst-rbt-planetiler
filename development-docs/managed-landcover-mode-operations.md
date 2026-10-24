# Managed land-cover options and reproducibility

**24 October update:** [regional label/edge operations](regional-label-and-edge-fidelity.md) adds the eighth signed option, `--point-placement=planetiler|imposm` / `-PointPlacement`, default `planetiler`. Use `imposm` for the explicit updated original-ABT comparison. All eight fields must be present in new build receipts; older frozen profiles and helper signatures require fresh output/work pairs. The previous 23 October control results below remain historical evidence for their original seven-option artifact.

23 October 2026. `build-independent-family.py` and `Start-IndependentFamily.ps1` now expose the optional source/union/renderer combination used by the [original neighbourhood comparison](neighborhood-landcover-native-operations.md). This completes the argument/signature portion of NLC-11. It does not adopt experimental defaults or authorize an unverified global result.

## Settings and defaults

| Python option | PowerShell parameter | Unchanged default |
|---|---|---|
| `--tag-compatibility` | `-TagCompatibility` | `reference-2026-09` |
| `--multipolygon-segments` | `-MultipolygonSegments` | `planetiler` |
| `--landcover-simplifier` | `-LandcoverSimplifier` | `jts` |
| `--landcover-union` | `-LandcoverUnion` | `jts` |
| `--polygon-grid` | `-PolygonGrid` | `planetiler` |
| `--point-grid` | `-PointGrid` | `planetiler` |
| `--point-placement` | `-PointPlacement` | `planetiler` |
| `--tiny-polygon-reduction` | `-TinyPolygonReduction` | `off` |

All eight resolved values enter `signature.profileOptions`, the signature digest and the generation command. Before the runner signs a successful family receipt, the generated `.build.json` must report exactly those eight values. A missing field or an ignored option rejects the build. Use the newly verified compatible frozen profile; an older JAR without the new receipt fields cannot supply this proof.

The signature also pins the launcher, Java resolver/release/executable, all external OSM mapping files, profile, SDK and existing source/config/helper inputs. If GEOS union or the PostGIS-compatible simplifier is requested, it additionally pins the native worker, memory helper, GIS environment lock, Python executable/runtime DLLs and both GEOS DLLs. Native helper identity checks and process limits remain active. This is the existing Windows GIS environment, not a portable Linux managed converter implementation.

The measurement wrapper owns the unique native-repair directory and temporary paths. Its performance directory is already included in the family's scratch checks. Do not pass a second `--geometry-repair-directory`: `Measure-Rbt.ps1` deliberately rejects that override.

Land-cover reduction requires the land-cover family plus the Tippecanoe polygon grid. Cemetery reduction requires the cemetery family. A cemetery request cannot select the land-cover simplifier/union pilots. CLI choices reject unknown values. These checks execute before creating work/output directories.

## Reproduction

Keep the full-family source manifest and all node/member checks from [source preparation](landcover-family-operations.md). A neighbourhood-derived parent remains a neighbourhood context even when its family receipt correctly says it includes the complete selected parent. Do not relabel that as global or full regional union coverage.

For a fresh controlled source whose original oracle is available, the experimental command is:

```powershell
.tools/geo/python.exe scripts/build-independent-family.py `
  --family landcover --input PATH_TO_VERIFIED_FAMILY.osm.pbf `
  --output test-output/candidates/FRESH_MANAGED.mbtiles `
  --work-directory test-output/independent-families/FRESH_MANAGED `
  --expected-parent-sha256 EXPECTED_COMPLETE_PARENT_SHA256 `
  --bounds world --threads 4 --heap 2g --nodemap-type sortedtable `
  --tag-compatibility upstream --multipolygon-segments imposm `
  --landcover-simplifier postgis --landcover-union geos `
  --polygon-grid tippecanoe --point-grid tippecanoe `
  --tiny-polygon-reduction landcover `
  --maximum-output-gib 2 --maximum-scratch-gib 8 `
  --reserve-free-gib 64 --additional-reserved-gib 80
```

For the background PowerShell launcher, pass the corresponding parameters from the table to `scripts/Start-IndependentFamily.ps1`. It launches a hidden manager and records logs/identity. Inspect actual process identity and the final `.family.json`; launch success alone does not establish generation/QA success.

The runner freezes the current packaged profile on first use. It verifies generation provenance, processing/SDK failures, complete archive QA and unchanged inputs/pins before writing `validated-family-development`. Source exceptions, partial-source policy, visual/reference acceptance and release gates remain separate; a signed development family is not a release approval.

Repeating an identical completed request returns `CACHED` only after checking the signature, archive size/SHA and durable evidence hashes. A different mode changes the signature and rejects that existing output before generation. This script update also changes the helper pin relative to older receipts: preserve their archives/receipts and use a fresh output/work pair. Do not edit an old signature to make it pass or overwrite an earlier failure. The cancelled global land-cover job remains non-resumable in place.

## Verification and remaining work

- [x] Profile-option controls test the original seven-option combination, unchanged defaults, incompatible family/grid combinations and rejection of each missing/wrong build-receipt option.
- [x] The full Python tooling suite passes **63 tests**. Java is unchanged from the **191-test** verified artifact; Node remains unchanged from **39 passing tests**.
- [x] PowerShell's parser accepts the updated launcher. The managed end-to-end controls exercise the Python manager directly; a new background PowerShell launch has not been used as separate evidence.
- [x] Actual managed experimental generation matches direct generation from **exactly the same prepared PBF and frozen profile**, preserving all **29 compressed tile blobs**, features and sequence. Both use the seven experimental settings above.
- [x] The identical managed request reuses the checked archive. Changing only point grid rejects the cache, and the successful archive remains unchanged.
- [x] Actual managed default generation from the full existing Stockholm family input preserves all **1,843 compressed tile blobs / 178,387 features** against the earlier ordinary control, with full archive QA.
- [ ] Establish complete regional original-ABT comparison, broader source/visual coverage and measured aggregate resources before adopting modes or starting a new global land-cover attempt.

Successful controls and individual receipts are under `test-output/independent-families/managed-mode-controls-v2`. The prepared small input is filtered from the frozen neighbourhood graph; it has its own source SHA/parent receipt. Its direct-generation comparison proves managed forwarding/default/cache behavior. The independent original-ABT fidelity proof continues to use the separately pinned unchanged raw graph in the neighbourhood operations document. Do not merge those input identities.

The first control attempt is preserved at `managed-mode-controls-v1`: the measurement wrapper rejected a redundant repair-directory argument before generation. Removing that override and using fresh paths produced v2. [Evidence](evidence/managed-landcover-modes-20261023.json) retains both outcomes, successful receipt/file hashes and the live building-pin check. No live building helper/artifact pins were edited.
