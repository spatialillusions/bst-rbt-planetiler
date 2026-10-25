# Raw DISDI preparation and managed-adoption handover

**Current DR-08 assembly result:** [The actual Washington regional 59-layer family merge](europe-completion-and-us-basemap-operations.md) passes complete source payload/count conservation and eight-worker full QA, with 53 populated layers, 17,261 tiles and zero errors. All 30 regional style pairs/five repeats execute with complete family footprints. The full-family merge is no longer pending; targeted absence, park/route residual attribution and broader DR-09 source/native/context gates remain open. This is a US regional control, not an entire-USA build.

25 October 2026. A fresh converter input can now be prepared **directly from the authenticated FileGDB**, without the old curated/curved GeoPackage. All **1,656 records** match the previously native-qualified linear adapter's complete ordered FID/typed-field/null/CRS/WKB fingerprints. The raw-derived build preserves **all 18,919 military tile payloads and the entire archive SHA256** from [the complete original military-family qualification](military-labels-and-family-qualification.md). Subsequent [military-only grid qualification](military-scoped-grid-qualification.md) completes DR-05. [Managed source/native publication operations](military-managed-core-operations.md) now complete DR-06–07, actual US core/cache/rejection and independent family-consumer controls. Full-US family merging and broader context/style/scale gates remain open.

## Source, conversion and publication

The supplied FY24 MIRTA ZIP has **3,723,148 bytes**, SHA256 **`c8f15d5de307528ec4f7d2648181e5182c89ecd33d337a0e1a128817ce084e83`**. `config/disdi-source-preparation.json` freezes its upstream baseline, 52 FileGDB members, GDAL 3.13.3, four-degree arc approximation, expected layer/count/schema/fingerprint identities and finite size budgets. The existing auxiliary `prepared.json` must agree. Four bounded readers compare **every extracted member byte with the SHA-authenticated ZIP**, including size/CRC/SHA checks, exact member inventory and unchanged source identities.

`scripts/prepare-disdi-source.py` starts two independent GDAL processes for the two source layers, preserving FIDs and fields while projecting to EPSG:4326 and converting curves to linear geometry. Both workers explicitly select the pinned GDAL/PROJ data directories. This is necessary: the first diagnostic without these settings produced readable parts but failed during assembly. The script never sets the suggested polygon-organizer skip options; the existing many-part warning is preserved and no geometry is skipped.

One GeoPackage writer assembles the bounded two-layer package with the same unknown geometry declaration as the qualified adapter. Separate workers then verify every ordered feature/schema fingerprint. Single-writer assembly is fixed at 831 point records + 825 installation polygons, not an unbounded planet operation. Existing raw data and every old adapter stay read-only. The 831 point records are retained for completeness; the military SQL uses the 825 polygons and derives its labels from them.

Only a complete, verified package gets a `gdal-raw-linearized-disdi-v2` receipt. Its canonical UTF-8 signature binds source/configuration/helper/runtime pins, output/work paths, worker/deadline and arc settings. The receipt records exact output bytes/SHA, source ZIP/preparation identities, all 52 verified members and both full feature fingerprints. It does **not** claim that the old curved GeoPackage was its preparation input. GeoPackage container timestamps can change a repeated container SHA; feature identities and final tile conservation are the acceptance checks.

The new Java consumer accepts this kind alongside the unchanged legacy linear receipt. It verifies actual package size/SHA, known raw parent, locked configuration/GDAL/member count, arc policy, both exact source fingerprints and the canonical preparation signature. Unknown kinds, changed data, fingerprints, configuration or signatures fail. Old frozen profiles reject the new receipt kind; select a newly qualified artifact rather than falling back to stable `target`.

## Reproduction and evidence

Use fresh paths, the pinned GIS environment and the aggregate Windows job guard:

```powershell
.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 4096 --seconds 600 --receipt test-output/disdi-raw-NEW.resource.json -- .tools/geo/python.exe scripts/prepare-disdi-source.py --output-directory test-data/prepared/adapters/disdi-raw-NEW --work-directory test-output/disdi-raw-NEW --threads 2
```

The output and work paths resolve beneath their configured data roots; existing/external targets are rejected before preparation. On this machine the roots are physically under `D:\geodata\projects\bst-rbt-planetiler`. Raw shared data remains reusable; logs, parts, per-worker process records and source snapshots are under project outputs. Every stage has an inherited aggregate memory cap, native-child cleanup, finite deadline and 2-GiB combined scratch/output bound. Four hash workers and two conversion/verification workers are bounded; there is no per-feature subprocess pool.

Actual first complete preparation: `test-data/prepared/adapters/disdi-raw-linear-v1/selected.gpkg`, **12,718,080 bytes**, SHA256 **`7cad44cd776e39b5868a861ee3b0d459aecb2ddc2f757d06029712c15f64f242`**. Its receipt and `test-output/disdi-raw-preparation-v1/` prove the full input/authentication/feature checks. Preparation takes **3.515 seconds / 131,231,744 peak committed bytes**, under 4 GiB. This small fixed auxiliary source is not a planet performance benchmark.

Qualified isolated profile: `test-output/parallel-stages-development-v42-raw-disdi/profile.jar`, SHA256 **`c7ef79cad043db14930f34f6766d8dfdf6e6dc8fafbedfe6578522b2f0109b6d`**, all **262 Java tests** pass with zero skips. Standard Maven profile: `test-output/disdi-raw-maven-v1/profile-v1.jar`, SHA256 **`aab1fe8a7b47aa818823d165a30a767b264fa69ac0373d245d6808ab6d9b6114`**, also **262 tests / zero failures/errors/skips**. Stable target and all previous frozen profiles remain unchanged.

All **135 Python** and **50 Node** tests also pass. New Python controls authenticate ZIP/extracted bytes, reject CRC/path escapes, check canonical UTF-8 signatures and exercise the actual CLI's external-output rejection before source reads. Their full logs, source pins and resource receipts are retained in `test-output/disdi-raw-tooling-v1/`.

Select this profile and use the same opt-in military flags from the preceding qualification, replacing only the DISDI source/receipt:

```powershell
$env:RBT_PROFILE_ARTIFACT = (Resolve-Path 'test-output/parallel-stages-development-v42-raw-disdi/profile.jar').Path
$env:RBT_HEAP = '2g'
# --disdi-path=test-data/prepared/adapters/disdi-raw-linear-v1/selected.gpkg
# --disdi-manifest=test-data/prepared/adapters/disdi-raw-linear-v1/selected.source.json
```

The complete executed bounded arguments, full QA and independent comparison are in `test-output/disdi-raw-family-control-v1/`. Output `military-global-v36-raw-disdi.mbtiles` is **3,915,776 bytes**, SHA256 **`024005f45eef4e3433ec795fa3ee07fde41a81cf91d36bab8157910fbf00f409`**, identical to the accepted prepared-source military archive. Thus all **18,906 original polygons + 4,484 labels**, carriers and per-tile sequence are conserved. Prior source/style receipts remain separate: the unchanged payloads do not imply a new broader US/full-basemap visual acceptance.

The actual standard-Maven raw-source v37 build independently passes full QA and preserves every 18,919 payloads and the same complete archive SHA. Its commands/resources/comparison are in `test-output/disdi-raw-maven-family-v1/`. The final source receipt contains no old curated/linear adapter data-file pins. All jobs in this checkpoint are terminal; no managed core, Europe or planet job has been launched by this preparation.

## Why core-controller adoption is still gated

The earlier direct military pilot required global `--polygon-grid=tippecanoe --point-grid=tippecanoe`, affecting other core layers too. DR-05 supplies qualified military-only grids; DR-06–07 now add the explicit `--military-mode=original` managed recipe, raw-source/capability/runtime signature and strict actual native publication checks. Legacy remains the default and still rejects unexpected native work. The actual managed Washington archive is byte-identical to its direct qualified control, preserving every observed non-military payload; six of the 52 non-military layers remain absent there.

Keep default recipes and previous country artifacts intact. New controller/helper code pins require fresh work; historical frozen signatures are not rewritten. Managed cache/rejection/family-consumer checks are now verified, while actual new US 59-layer family merging, broader US controls and larger-area admission remain separate work.

## Junior phases, commands and acceptance criteria

- [x] **DR-01:** Verify the complete frozen raw archive/member inventory and explicit source layer/count selection. Preserve every source byte; no old curated adapter is a conversion dependency.
- [x] **DR-02:** Convert the two complete FileGDB layers in bounded separate GDAL processes, assemble through one writer and verify all ordered FIDs/typed nulls/schema/CRS/WKB against the complete native-qualified fingerprints. Publish a fresh signed versioned receipt only after all checks pass.
- [x] **DR-03:** Add Java raw-receipt support without changing the legacy kind. Test actual changed data, source/configuration/runtime/member/fingerprint/signature rejection; pass complete isolated and standard Maven suites.
- [x] **DR-04:** Run the real raw-derived full military family, complete QA and every-payload/archive conservation against the fully qualified family. Preserve failures and source/process/resource records.
- [x] **DR-05:** Introduce explicitly recorded **military-only grid selection** with unchanged global/default behavior. Layer-aware SDK/profile/reducer/clipper/cleaner/label checks, original boundary/wrap cases, both renderer private APIs/strict fingerprints/spool/native integration, both 267-test builds and both complete military archives qualify. Direct full-core default and non-military conservation pass; [exact commands, absent-layer scope and evidence](military-scoped-grid-qualification.md). Managed checks below remain open.
- [x] **DR-06:** Explicit opt-in parameters, early packaged capability checks, complete selected raw-source identity/inventory/forwarding and content-bound source/configuration/runtime signatures qualify. Actual stale-profile/changed-source/worker and ignored-mode rejection pass. Legacy defaults and old frozen producers are preserved; new controller code requires fresh work/signatures. See [managed operations](military-managed-core-operations.md).
- [x] **DR-07:** Strict native publication verifies actual helpers/kernel/profile, every call/hash/sequence/operation, complete closed sessions and worker/process/aggregate ceilings. Real 393-call US and zero-work Stockholm controls pass; legacy rejection remains. Runtime snapshots and session/call receipts are independently verified by the final-family consumer.
- [ ] **DR-08:** **Managed 54-layer US generation, full QA, direct complete-archive conservation, cache/rejection and independent family-consumer checks are complete.** Actual new US 59-layer family merge/provenance remains pending, alongside targeted controls for absent layers. Preserve the regional-context qualification; the verified US core is not the complete basemap assembly.
- [ ] **DR-09:** Complete the broader US road/shooting/border/context/style cases, country/largest-task and Europe gates before the planet. Use the [US plan](us-regression-and-large-area-verification.md) and [country-to-planet plan](country-to-planet-validation.md); this auxiliary-source proof does not replace them.

Retain the first raw probe's missing-GDAL-data/assembly failure; the fresh v2 probe preserves exact features. The first Python negative-control setup used unresolved Windows temporary short paths and correctly failed containment; its original test source is retained, and the corrected test resolves its owned temporary root. No feature, field or comparison assertion was weakened. [Frozen evidence](evidence/disdi-raw-source-20261025.json) indexes the terminal source, build, consumer, negative-control, full-family and resource artifacts.
