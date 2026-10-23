# WSL readiness, original Imposm results and duplicate-member pilot

**Later continuation:** [Original land-cover SQL operations](native-landcover-sql-operations.md) extends the tiny oracle through unchanged schema/land-cover SQL and captures independent native output views. It also fixes a geographic ring-start normalization omission exposed at z11; original export/Tippecanoe and broader adoption remain open. [Shared-Java building recovery](shared-java-building-recovery.md) is complete and the manager has committed new owners after resuming. Earlier import-only/no-resume statements below describe their original phase, not current blockers.

23 October 2026. This supersedes the pre-restart “no distro” snapshots. Windows restarted successfully and **Ubuntu 26.04.1 LTS runs under WSL 2**, WSL 3.0.3 / kernel 6.18.54.1. The existing distribution is at `C:\WSL\Ubuntu`, using Linux ext4, with ample free space for bounded cases. Another Linux workload was present, so the distro was not stopped, moved or globally reconfigured. PostgreSQL caches and case work are inside Linux, not `/mnt/d`. Large future oracle runs still need a deliberate D:-backed storage arrangement and aggregate memory/disk budgets. No planet import was launched.

## Findings and scope

The same frozen raw PBF now runs through **original ABT mapping/command generation and the normal original Imposm read/cache/write/deploy import into PostGIS**. This is stronger than a kernel test, but **cartographic SQL, auxiliary ingestion, Tippecanoe and final tile bundling are not executed**. ORACLE-03 remains open for those stages; no full ABT/RBT parity is claimed.

ABT `7117cab284c90e975eacc3908c583587b3024748` generates `-srid 4326`. Imposm `3d25f252a2d7627e1a2600b281c46cc8ec183698` uses its geographic uint32 coordinate cache, a **strict 1e-6-degree** closing threshold in this CRS, original member occurrences and ring joining, followed by `buffer(0)` only when the assembled polygon is invalid. Actual source references: `abtv2-tools/abt/importer/importer.py`, Imposm `cache/binary/serialize.go`, `writer/relations.go`, `geom/ring.go`, `geom/multipolygon.go` and `geom/geos/geos.go`. Keep these stages separate when diagnosing a mismatch.

### Two independently established converter omissions

Input: the original **1,354-byte** duplicate-edge PBF, SHA `6dafe8433f3030382b57117a5a3e98d23eaa744ccb7efdb9b9991368ade97544`, **114 nodes / 14 ways / two relations**, no missing references. Native results:

| Relation | Original imported mapping | Geometry | Points | Geographic area, m² |
|---|---|---|---:|---:|
| 21369761 | `natural=wood` | Valid, nonempty Polygon | 81 | 3,385.5409577328246 |
| 21409253 | `landuse=orchard` | Valid, nonempty Polygon | 26 | 18,540.261890742928 |

The original direct assembler with its original coordinate codec produces **exactly the same EWKB bytes** as the normal database import. Repeated normal imports at one/two workers and a fresh clean-source native executable retain the same rows/bytes. Both are rejected by the ordinary Planetiler path; they must **not** be waived as source defects.

Independent expected geometry and complete raw node/member sequences are checked in as `src/test/resources/fixtures/landcover-duplicate-edges-imposm.json`. They come from the actual original database output, not Java-produced geometry. Original input-manifest expectations remain frozen in their historical state; this separate expected-result fixture records what execution resolved.

### All 54 global failure cases checked

New `config/abt-landcover-assembly-fixtures.json` freezes the already audited **1,350,419-byte** complete recursive subgraph, SHA `6c074c653544890ee318f89ba56701fb52863d6df8f9414da0ca5af6ee8052fb`, with **181,457 nodes / 2,590 ways / 55 relations**. Fifty-four are targets; one is a nested dependency. The source is retained under ignored `test-output/source-audits/global-landcover-v1`; recreate it using the recorded exact parent and IDs if needed.

Original assembly accepts the same two targets and rejects **52** at ring preparation. The normal original import writes those two target rows, consistently with the component. The Java broad and targeted pilots reduce processing failures **54 → 52** on these same bytes. These diagnostic outputs remain rejected, and **no source exception is added automatically**. Individually record input-hash/ID/error-scoped reviews for the remaining 52 before any family publication. A missing database row alone would not have established the reason; the separate original assembly results and complete graphs supply that evidence.

## Phases and status

- [x] W1: successful Linux launch, distribution/kernel/filesystem/resource observations and post-reboot confirmation.
- [x] W2: checksum verification of the unchanged staged PBF/manifest inside Linux; six staging regressions also pass under Linux Python 3.14.
- [x] W3: build pristine pinned Imposm and an explicitly separate original-component adapter, with native library/build/package identities.
- [x] W4: execute original ABT mapping/command generation and normal private-database import on the tiny fixture and all 54 raw source-failure subgraphs.
- [x] W5: repeat at one/two workers, verify fresh clean native build gives the same target rows and reject deliberately corrupted staged bytes before database creation.
- [x] W6: retain independent expected geometries and a gated Java duplicate-member fix, with complete-PBF integration and full archive QA.
- [x] W7: complete Stockholm default/targeted whole-archive controls; all **1,843 tile blobs / 178,387 features** unchanged, including feature sequence. Prior ordinary baseline also remains byte-identical.
- [ ] W8: more duplicate-bearing raw relations, holes, roles, near gaps, large/polar/dateline geometries and same-input original regional imports. Validate each newly affected source geometry, including precision and ordering.
- [ ] W9: explicit adoption decision/default policy and managed-family option/receipt integration. Defaults remain ordinary Planetiler.
- [ ] ORACLE-03/04: shared auxiliary contracts, actual cartographic SQL/export/Tippecanoe and complete matched-source tile comparisons. Source-import agreement is not the complete tile-family gate.
- [ ] ORACLE-05–07: older/newer upstream discovery/adoption and bounded integration automation.
- [x] Building-job helper-pin reconciliation and resume completed separately, with a verified full backup and unchanged frozen profile. New owners have committed after the 527-owner recovered checkpoint. The cancelled non-resumable land-cover attempt remains stopped.

## Implemented Java modes

`--multipolygon-segments=planetiler|imposm-duplicates|imposm` is recorded in `.build.json`.

- **`planetiler` is the default.** Original duplicate-member dropping, segment behavior and source repair remain unchanged.
- **`imposm-duplicates` is the focused pilot.** Preserve repeated way-member occurrences in the reader. Only relations containing duplicate way references use original endpoint tie choices/identity deduplication and the final invalid-geometry `buffer(0)` pilot. Ordinary relations retain the old path.
- **`imposm` is the broader diagnostic.** Apply the alternate joining/repair to every relation. It changes **227/1,843** Stockholm tiles despite equal feature counts. It is not adopted and must not be conflated with the focused fix.

The new `RbtImposmSegments` port preserves caller arrays and bounds its input/output at two million node references. Original Go source/license/provenance are retained in `vendor/imposm`; the license is packaged in the JAR. The pinned pristine SDK `OsmReader.java` is now vendored and checksum-checked before an explicit overlay preserves duplicates in the pilot. The default source path remains exhaustive-byte identical in the real control.

The focused tiny PBF now completes with **zero processing/SDK/source/partial-ring losses**, **five tiles / five land-cover features / zero QA errors**, without a source waiver. Raw reconstructed source geometry matches the original imported polygons, including point counts, with a declared `1e-14` normalized-world-coordinate tolerance for projection round-trip floating arithmetic. This tolerance is submicrometre scale in normalized Mercator; it does not replace tile-level or geographic accuracy checks.

**Limits:** this is not a full Imposm geometry implementation. Ordinary SDK containment/area sorting, repair retries and gap handling still exist; native EPSG:4326 gap/containment behavior, GEOS/JTS differences, equal-area ordering and long/dateline rings need further original controls. Broader same-input source and tile evidence is required before default adoption or claims of global equivalence.

## Reproduce from the Windows checkout

Dependencies in the installed Ubuntu: Go **1.26.8**, GEOS **3.14.1**, LevelDB development library, PostgreSQL **18.6**, PostGIS **3.6.2** / PROJ **9.7.1**, and Python modules `pydantic`, `yaml`, `requests`, `typing_extensions`, `boto3`, `tqdm`, `psycopg2`, `typer`, `bs4`, `pyproj`. Resolved package/library identities are retained in the runtime build/execution receipts; use those to distinguish dependency drift from upstream source drift. Current availability alone is not a frozen dependency lock.

`scripts/wsl/build-imposm-oracle.sh REPO FRESH_LINUX_BASE` fetches the **immutable manifest commits**, verifies pristine tracked source and builds with vendored Go dependencies. It compiles the normal executable before adding the separate adapter. It does not install packages or change WSL settings. Use an ext4 parent with at least 20 GiB free; build logs and hashes are retained. Examples of both the initial and clean reproduction runtimes are retained locally; use fresh paths for repetition.

```powershell
wsl -d Ubuntu --exec bash /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/build-imposm-oracle.sh `
  /mnt/d/GitHub/bst-rbt-planetiler /home/blackmoon/rbt-oracle-NEW
```

First copy/verify a tiny staged bundle using `scripts/wsl/verify-oracle-inputs.sh REPO FRESH_LINUX_CASE`, whose parent must exist. For the 54-case manifest, use the existing generic Python stager with `--manifest config/abt-landcover-assembly-fixtures.json --case landcover-global-assembly-failures` on Windows, copy its bundle to a fresh Linux directory, and verify against the same manifest inside Linux. Original frozen manifest SHA remains `1d2445b7e42454cff467ff03cab49f82eeb080440d7517ccf5cda417f8797681`; the separate 54-case manifest SHA is `8fe3f0cdb061c85c450eead5a415962e7531c7c232c57f1efcbb5dc4fba11c3f`.

Run as the ordinary Linux user:

```powershell
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-imposm-oracle.py `
  --runtime /home/blackmoon/rbt-oracle-NEW/runtime `
  --staged /home/blackmoon/rbt-oracle/cases/landcover-duplicate-edges-v1 `
  --work-directory /home/blackmoon/rbt-oracle/runs/FRESH_CASE --workers 2
```

The runner validates manifest/input/source revisions and native build metadata before import. It uses the original `ImposmManagement` mapping generator and `ImportImposm.cmd`; creates a fresh private PostgreSQL 18 cluster on Linux ext4 with no TCP listener and a private Unix socket; captures target rows, versions and complete EWKB; verifies source/binary/mapping immutability; and stops only that identified private server. It retains failed receipts/logs. Corrupt input is rejected before a database is created. Success is not accepted if private cleanup fails.

Per-case limits: ten minutes, 2 GiB work, 10 GiB free reserve, one–four Imposm workers (two by default), Go 512 MiB soft heap target, PostgreSQL 64 MiB shared buffers / 4 MiB work memory. Imposm opens COPY connections per mapping table, so the connection limit is derived from the 38 tables, not just the worker count. These are configured case bounds, **not a measured total native-RAM guarantee or a global performance benchmark**. WSL still has its existing host-level memory settings.

To run the component executable, pass `RAW.pbf EXPECTED_SHA FRESH_REPORT.json 4326 imposm-cache`. It uses the original vendored PBF parser, coordinate codec, projection where applicable, `PrepareRelation` and `Build`. It preserves duplicate occurrences and records graph/member/results plus positive closed-square and negative open-line controls. It does not execute mappings/cache lookup/database insertion. Keep its receipt distinct from normal-import evidence.

For a Java tiny control, build normally and use `Run-Rbt.ps1`/`Measure-Rbt.ps1` with the unchanged raw duplicate PBF, `--tag-compatibility=upstream`, both land-cover layers and `--multipolygon-segments=imposm-duplicates`. Use fresh outputs; run `ValidateArchive` before consuming successful output. Diagnostic all-54 output must remain rejected until its source cases are individually reviewed.

## Evidence and remaining recovery

[Retained evidence](evidence/wsl-imposm-oracle-20261023.json) identifies actual native receipts, native/Java artifacts, fixture/report hashes, full controls and limitations. The final Java suite passes **169 tests**, Windows Python **53**, Node **39**, Linux staging **six**, and the original Go geometry/projection packages pass. No failed experiment is silently relabelled: broad-pilot Stockholm differences and failed native development receipts remain under ignored case work.

All earlier pause/restart snapshots are historical. WSL now works, building recovery/resume is verified, and land cover needs fresh work/output for a future global run. Preserve those files and the 52-case review gate. Do not restart the old non-resumable land-cover attempt in place.
