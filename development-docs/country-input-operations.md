# Sweden input preparation and country handover

**Latest input is ready:** [Same-snapshot repair and publication](country-member-completion-operations.md) completed `sweden-processing-v2.osm.pbf` after the first extraction audit rejected missing river ways. Its exact 72-way supplement, full node/required-member checks, object-count/overlap verification and cache pass are recorded there. The rejected v1 work below remains historical evidence.

24 October 2026. Follow [Sweden → Europe → planet](country-to-planet-validation.md). This workflow implements the input-preparation portion of **SE-01**. It does not launch the Swedish tile build or accept a country archive. [Launch evidence](evidence/sweden-preparation-20261024.json) records this checkpoint; live records below supersede historical PID/count observations.

## Frozen selection and parent

`config/sweden-validation.json` pins the existing `test-data/openstreetmap/planet-260921.osm.pbf`: **94,983,340,321 bytes**, SHA-256 `bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed`. No newer OSM snapshot was downloaded. The existing completed fingerprint cache is accepted only if its resolved path, byte count, mtime and SHA match. A fresh parent hash can be requested with the Python preparer's `--rehash-input`; normal preparation does not rewrite the original input or cache.

The [Geofabrik Sweden outline](https://download.geofabrik.de/europe/sweden.poly) is frozen in `config/regions/sweden-geofabrik-20261024.poly`, SHA-256 `e43c9b349c79aefc5b561dea6f591118cf78a2e890945fa27f5122d03417d3d1`. It defines the country selection, not administrative source geometry. Recipe validation checks the actual outline's envelope and checksum.

| Extent | West, south, east, north | Purpose |
| --- | --- | --- |
| Processing | `9.75,54.5,25.0,69.6` | Surrounding source context, including neighbouring territory |
| Comparison | `10.5,55.0,24.25,69.1` | Country comparison rectangle; includes water/neighbouring fragments |
| Outline envelope | `10.54138,55.02652,24.22472,69.06643` | Sweden selection identity |

Extraction uses Osmium's three-pass **smart** strategy with `types=multipolygon,boundary,waterway`, retaining whole selected objects and required member ways/nodes. See [Osmium extract documentation](https://docs.osmcode.org/osmium/latest/osmium-extract.html). Node references and our mapped-area/waterway member rules are checked separately afterwards. Other relation types are not automatically guaranteed complete. Required member completeness does **not** prove global dissolve, ranking or containment closure: larger-context Sweden/Europe comparisons remain mandatory.

## Start and inspect

Run from the repository root after verifying that no current manager exists:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Start-CountryOsm.ps1
Get-Content test-data/download-logs/country-osm-sweden-validation-v1-run.json
Get-Content test-output/extraction/sweden-processing-v1/native-run.json
Get-Content test-output/extraction/sweden-processing-v1/extract.memory.json
```

The launcher opens a hidden Python manager and records stdout/stderr paths. Re-running the launcher detects an existing country manager rather than intentionally duplicating it; independently verify PID creation time and command line when investigating stale records. The run started **2026-10-24T09:12:06Z**, manager **6848**, memory worker **2548**, native Osmium **24056**. At the launch checkpoint these were live; this is not a standing assertion about later process state. Native detail is in `test-output/extraction/sweden-processing-v1/extract.stderr.log`; the launcher error file can be empty because each supervised stage has its own logs.

Osmium may spend a substantial period reading the 95-GB planet in its first pass with no additional progress messages. A missing staging PBF during early passes is normal. Inspect the process and receipts before diagnosing a failure; a tool-call timeout is not a failed extraction.

Default preparation budgets:

- **12 GiB aggregate committed memory** for each private native worker tree, enforced by a Windows job; no individual-process commit cap. This is distinct from resident RAM. The manager also polls for at least **8 GiB host available physical memory**.
- **16 GiB output**, **32 GiB work**, **4 GiB context database**, **6-hour overall deadline**. Admission requires output + work + reserved headroom. Polling guards can stop the owned job after a threshold is crossed; disk limits are not kernel quotas.
- **64 GiB free reserve + 80 GiB concurrent-job reserve**; admission required **192 GiB free** and observed approximately **1.88 TiB free**. This admits preparation only, not full country generation.

The private worker self-assigns to its job before creating the native child. The kernel confirms aggregate commit limit and `0x2200` flags (job memory and kill on close). Host samples and literal kernel peak counters are retained. A rejected allocation can make the reported kernel peak exceed the configured limit; do not relabel that counter as observed resident RAM. See [Windows job memory fields](https://learn.microsoft.com/en-us/windows/win32/api/winnt/ns-winnt-jobobject_extended_limit_information) and [limit flags](https://learn.microsoft.com/en-us/windows/win32/api/winnt/ns-winnt-jobobject_basic_limit_information).

## Completion and recovery

**24 October audit result:** the first native extraction finished, but country publication was rejected by the required-member audit. Preserved staging is **2,801,967,673 bytes**, SHA `5773ef9048ff33d4fb533cc12eb11566f40d76ad6b658187bdc73f8684f3af89`. Node references pass and mapped-area required missing count is zero; there are six missing members of unmapped/ignored area relations, which is not an all-relation-completeness claim. Waterway relation **8411603 (Merkys / Mieracanka)** lacks **72 required way members**. Native extraction itself succeeded in 2,061 seconds with an approximately 4.38-GiB kernel job-memory peak; the subsequent audit exited 1 for source completeness, not memory pressure. Do not resume/relabel this rejected staged input as ready.

The [Osmium smart strategy](https://docs.osmcode.org/osmium/latest/osmium-extract.html) guarantees selected direct-intersection relation completion, not arbitrary transitive closure of every retained relation. A separate native-tested diagnostic (`scripts/diagnose-country-member-gaps.py`) is recovering the exact missing ways/nodes from the **identical frozen planet**, without dropping the relation or refreshing OSM. Work: `test-output/extraction/sweden-member-completion-v1`, initial private memory worker **8380**, 8-GiB aggregate commit / three-hour deadline / 2-GiB work cap. Its `run.json`, live process and resource receipt are authoritative. The native tiny control verifies raw way/node tags and exact missing IDs and rejects a different parent fingerprint. This produces a dependency supplement only: a fresh merge, node/member audit and country publication receipt still must be implemented/completed.

The ordered stages are extraction → staged SHA/checkpoint → node references → disk-bounded area/waterway member verification → extended file information → final SHA/provenance publication. Each native stage has its own resource receipt and logs. The manager rechecks pinned helpers/tools/recipe after stages and before publication.

Successful publication creates:

```text
test-data/extracts/sweden-processing-v1.osm.pbf
test-data/extracts/sweden-processing-v1.osm.pbf.source.json
test-data/extracts/sweden-processing-v1.osm.pbf.area-check.json
test-data/extracts/sweden-processing-v1.osm.pbf.river-check.json
```

Verify the final manifest is complete, final bytes/SHA match, required member reports bind the exact output SHA with zero missing members, and all evidence files/resource receipts match their recorded hashes. Unchanged reruns verify these proofs before reporting `CACHED`.

There is **no mid-pass Osmium resume**. `extraction.complete.json` permits stage-boundary reuse only for the identical signature, verified staging SHA and intact extraction evidence. An unverified partial staging file, changed recipe/helper/tool/budget or mismatching final output is rejected. Preserve that work and choose fresh versioned work/output paths; do not delete a partial file to make a rejected run appear clean. The pending publication manifest handles the narrow final rename/sidecar recovery boundary. Never edit the country run's 14 pinned files while it is active. A local Git commit does not change their bytes.

Before stopping anything, inspect current ownership and process identities. Terminate only the country manager's verified owned tree; its current extraction then needs a fresh run unless the verified extraction checkpoint already exists. The separate global building coordinator must continue unless the user requests otherwise.

## Auxiliary and building readiness

Reproduce the read-only availability audit with a fresh output filename:

```powershell
.tools/geo/python.exe scripts/audit-sweden-readiness.py --output test-output/sweden-preflight-v1/source-readiness-repeat.json
```

The first audit completed at **2026-10-24T09:21:56Z**: **11 manifests / 26 files / 3,868,190,122 bytes**. Fresh SHA checks matched the selected Natural Earth, disputed-boundary and physical-centreline GeoPackages; all six administrative Parquets; hydrographic labels; global NGA populated-place TSV and disk index; and both OurAirports CSVs. Ocean and Antarctica ice-sheet extracted members matched their recorded sizes/ZIP CRCs, with fresh SHA values retained for subsequent identity checks. This verifies prepared file availability, not every adapter's geography, source rules or final layer output.

Keep the existing global snapshots. Do not add Sweden to the legacy regional configuration merely to obtain paths, because that invalidates unrelated frozen signatures. When implementing the country runner, pass the global NGA index and `test-data/prepared/adapters/hydrographic-label/labels.parquet` explicitly; validate all required source options in the build receipt. Antarctica can legitimately have no Swedish features, but must still be accounted for in the layer/source inventory.

All **12 z5 building owners** spanning `x=16..18`, `y=7..10` are transactionally committed. They contain **382,473 tiles across their whole ownership cells**, not solely Sweden. The audit issues one short indexed read and closes it immediately; do not hold a long read transaction on the live DELETE-journal assembly, since it can block the coordinator's commits. It also freshly verified the existing building job's **21 frozen pins**. The owner inventory does not copy or verify those tile payloads.

Before reusing these owners, implement a consistent owner export with profile/source identity, complete tile-digest verification and a supported family receipt. The current independent-family assembler accepts verified complete family/build receipts, **not the live partial building database or an unsupported whole-profile archive**. Do not bypass it. Alternatively use a properly admitted regional Overture input workflow; the legacy four-region preparer does not yet support Sweden.

## Next developer work

For the next fresh heavy generation stage, follow the [64-GB host memory policy](host-memory-budget.md): start with a 24-GiB Java heap and reserved native/concurrent/Windows headroom. This does not change this already running input preparation's 12-GiB signed limit.

1. Use the completed v2 input and its verified **SE-01** member proofs; retain the finite source-context limitation.
2. Use the completed fresh Swedish dam targets and matching `sweden-v2.sqlite` index with frozen profile `cc5ed155...`; see [dam operations](dam-context-operations.md). Existing global dam receipts bind another profile/source and cannot substitute.
3. Use the [completed and verified building owner export](building-owner-export-operations.md) and implement the supported country/core-family build/assembly provenance path. Create the **59-core-layer** checklist and account for each as populated, legitimately absent, or untested.
4. Admit and generate the complete Sweden candidate with full auxiliary sources and recorded context/settings. Continue exact Stockholm/Tokyo controls alongside it; no native country execution may bypass the current small-oracle limits.
5. Complete SE-03–06: whole-archive QA/source-loss audit, identical-input native controls, all five supplied styles, border/context comparisons and end-to-end memory/disk/runtime/recovery measurements. Resolve material failures before Europe.

## Verification at this checkpoint

**70 Python tooling tests pass** (`test-output/sweden-preflight-v1/python-suite.log`). New native controls cover complete required area/waterway members outside the extraction rectangle, source/cache drift and corruption rejection, bounds validation, aggregate job-memory refusal and orphan cleanup. Initial memory-test failures from an incorrect peak-counter expectation and missing hidden-process standard handles were corrected before the full passing run. Logs retain those attempts. Java/Node code is unchanged: their last verified suites remain **199 / 39**; no new Java/Node run is claimed.

Country extraction and all complete-country generation/QA/visual/capacity gates remain open. No Europe or new full-basemap planet build was started by this checkpoint.
