# Selective dam dependency preparation

## Sweden input/profile context verified, 24 October

The [repaired Sweden input](country-member-completion-operations.md) now has a fresh matching index: `test-data/prepared/dam-context/sweden-v2.sqlite`, **1,208,320 bytes**, SHA `9843561b593118273cb65e96460b6a19664db4d571acfc84243f45b1e7738bf5`, **7,810 targets / 13,519 envelopes**. Identity binds country SHA `312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e`, frozen profile `cc5ed155f81435167952e5b3c92e14d02f10f7332c348d2f1870c0a76d496183`, the pinned SDK/mappings/review config, `reference-2026-09` tags and `imposm` node coordinates. This index is country-parent context, not the global context described historically below.

Native filtered targets are `test-data/extracts/sweden-dam-targets-v1.osm.pbf`, **620,866 bytes**, SHA `4d5a86dcb9074f70edb87c801db35a2563051ef020f57642bc0b2cd51ff3eaa6`; node and all target-member checks pass, including zero ignored-area gaps. Filtering completed in **20.03 seconds** inside an 8-GiB aggregate job (literal peak committed-memory counter **2,324,086,784 bytes**). Index preparation then completed in **11.53 seconds**, 2-GiB Java heap inside a 4-GiB aggregate job (literal peak **1,824,821,248 bytes**). It uses the verified filtered target input, full parent identity and world target bounds. Its complete target/SDK/partial-ring audit passes with no unresolved failures or omissions. Measurements include concurrent building work and are not an isolated ABT benchmark.

The actual read-only Java consumer passes index identity/SQLite integrity, a real target and envelope query, rejection of an absent target and rejection of wrong source/profile identities. It verifies that the index SHA remains unchanged. Probe source/classes, compile log (empty source path and implicit SDK compilation disabled), command/resource records and consumer log are retained under `test-output/dam-context-runs/sweden-v2`. [Country evidence](evidence/sweden-member-completion-20261024.json) binds these artifacts.

Exact index launch arguments are recorded in that directory's `command.json`; native context work is `test-output/dam-context/sweden-v2`. Use fresh output/work names when reproducing. The first `sweden-v1` launch was stopped after a launcher JSON-serialization error before native context work/output existed; its logs/resource/error record remain preserved. The successful v2 command serializes strings before launching and does not overwrite that attempt.

Use `--dam-context=test-data/prepared/dam-context/sweden-v2.sqlite` only with the exact parent/profile/settings above. A profile/source change requires a fresh matching context. Successful context preparation does not yet prove emitted dam layers or their original-ABT/style fidelity.


Latest matching context after [ABT mapping/rank corrections](cemetery-reference-assessment.md): **global-v4.sqlite**, 78,659,584 bytes, SHA `993b09c5cb84a74bddae142ce4f2809a7d8bfa517ea003a4893b227cd1ea3874`, 492,556 targets / 866,838 envelopes. Its required profile is `97d77d3fac477dc79bba17fd34c4283b5f08f85b8850248e726544cfd2cf0ddc`; the old v3 context below belongs to another profile. Whole target audit passes with zero unresolved/SDK failures and the same precisely reviewed Rogers omission/Bogatići partial. `test-output/global-dam-context-v4-consumer-proof.log` verifies current source/code/review identity, retained Rogers lines and Bogatići closed pieces, absence of the invalid Rogers area and unchanged SQLite SHA. Preparation used a 2 GiB heap/four workers with a 144 GiB free/concurrent-job reserve and explicit 2 GiB work/index guards; it completed in 45.1 seconds under concurrent building work. Full global emitting/geometry/reference gates remain open.

Updated 23 October 2026. Implements part of P9-03/P9-04 in the [phased plan](implementation-plan.md). This is an optional, regionally verified stage; global acceptance and final RBT parity remain open. The three dam layers remain partial in the layer register.

Latest status: native tools run again after the user's Smart App Control change. All 133 Java, 17 Node and 19 Python tests pass without exclusions. The native Stockholm filter and full-versus-filtered context/tile controls below pass. The global target PBF and reviewed global index are complete; full global dependency collection/output still requires capacity validation. The anticipated extra 4 TB storage/32 GB RAM is not yet assumed available.

Accepted global index: `test-data/prepared/dam-context/global-v3.sqlite`, 78,716,928 bytes, SHA `4b223bc64b0063cfa5c81b9317f9bb1577b34c2e1fc3dd9e835fdb90c17287e5`; **492,735 targets / 867,171 envelopes**. Frozen profile: `681cab185e7c2358a98b0f2c82b76620a8efdafe53d50b74fa4549f64d490f68`. The 2 GiB/four-worker preparer completed in about 86 seconds including the complete parent SHA scan, under concurrent building activity. The receipt contains zero unresolved target failures, zero SDK geometry losses, one diagnosed source omission (Rogers area) and one reviewed partial geometry (four closed Bogatići rings). This is preparation evidence, not end-to-end RBT speedup or layer parity. `test-output/global-dam-context-consumer-proof.log` confirms source/code/review identity checks, both Rogers line targets, the retained partial polygon, absence of an invented Rogers area, and unchanged index SHA.

Global target filtering has now completed: `test-data/extracts/global-dam-targets.osm.pbf`, 32,511,269 bytes, SHA `b3a6e17a6a17c398d65569793a6882928b339bd77ad5d5aab7a28fadb75a4c51`, from the complete 65,583,403,236-byte base PBF. All node/member checks pass, with zero missing required or ignored area members; 3,708 area relations and 331,196 ways are retained. The subsequent global index uses frozen artifact `0933613b49fbcc7edc83d5ecc6f1a79d7e979ac068af7c27bef2fce80b39cce2`, 2 GiB heap/four workers, work `test-output/dam-context/global-v1`, intended output `test-data/prepared/dam-context/global-v1.sqlite`, log `test-output/global-dam-context-v1.log`. At the latest observation Java PID 5220 was processing the verified target input (2,111,430 nodes). Index completion and full global dependency generation remain pending.

The preceding first-index snapshot is now terminal: `global-v1` rejected relation 20572924's unclosed polygon, and published no index. Its [object-specific source proof](source-difference-register.md) confirms complete references plus independently invalid rings. The preparer now collects at most 1,000 target-failure examples into `work/target-geometry-audit.json`, including exact source IDs/classes/tags/cause chains, SDK losses, partial-ring diagnostics and frozen identity. It completes the audit pass when possible and rejects publication if anything remains unresolved. A small actual-source regression verifies the rejected receipt and absence of a published index. New global audit work is `global-v2`, log `test-output/global-dam-context-v2.log`; keep v1 evidence. These audits are diagnostics, not omission acceptance; no source exception was enabled by this change.

## Behavior and reason

The regional implementation of [022_dam.sql](../vendor/rbt-schema/carto_sql/022_dam.sql) stages all mapped water polygons, waterways and roads with recognized surfaces. That is unnecessarily expensive when only a small fraction can influence a dam. Its five-million-record limit remains enforced; increasing it does not establish planet capacity.

The new `PrepareDamContext` pass reads the complete target scope before dependency collection. It writes a small SQLite RTree index of conservative query envelopes:

- Every mapped dam polygon, line and point contributes a water-query envelope expanded by 0.005 degrees, covering both polygon intersections and the SQL water-line distance test.
- Polygons without a recognized own surface contribute their complete polygon envelope for road queries.
- Lines without a recognized own surface contribute the envelope of the actual 20-metre geography buffer used by the existing join.
- `dam`, `weir`, `sluice_gate` and `flood_gate` are recognized through both `waterway` and `water` mappings. Mapping precedence and tag retention still apply; the preliminary native filter is deliberately a superset.

The emitting profile's optional `--dam-context=FILE` retains entire road/water geometries if their envelopes overlap an indexed query envelope. The final exact spatial predicates remain unchanged. Envelope false positives are allowed; dependencies are never cut to a target box or output tile boundary. Raw dams are always retained and individually checked against indexed target IDs. An absent target or failed context query is fatal, escaping the SDK's per-feature recovery.

The default remains all-dependency regional collection. No context is silently inferred from output bounds.

## Frozen identities and budgets

The index contains the complete parent PBF SHA, mapping-folder/base-mapping SHA, coordinate mode, tag-retention mode, profile artifact SHA, SDK SHA and source-review-config SHA. A review applies only to the exact complete parent source, relation ID and ID-specific diagnostic; unknown failures still reject. Reviews are taken from the same configuration used by the emitting profile. Changed review configuration requires a matching new context. The receipt includes the full source-geometry audit, diagnosed omissions and reviewed partial rings. Open requires a complete receipt, matching SQLite identity, full content SHA and SQLite quick-check. The index SHA is checked again after generation. Each worker has a read-only connection with a 2 MiB page cache; the builder has a 16 MiB page cache and an explicit SQLite page limit.

Defaults are five million targets, a 2 GiB index-page budget and a 1 GiB unpartitioned target-input limit. The latter prevents accidentally starting this SDK pass on the full 65 GB base input; the configurable input cap cannot exceed 4 GiB. Input, index, SDK node/sort scratch and journal headroom are separate capacity requirements. The emitting profile still enforces its dependency-row limit. No planet memory/disk claim follows from these defaults.

Use fresh generated work/output paths. The index must be outside the context stage's work directory. SDK temporary cleanup is restricted to `work/sdk-temp`; source deletion/download are disabled. The SDK receives the target PBF and an internal empty stage archive, rather than confusing the parent source/index paths with its source/output arguments. Failed work is preserved; choose a fresh path for an unrecoverable context preparation. The context SQLite plus its `.source.json` receipt form the usable artifact; an unreceipted SQLite file is not accepted.

## Verified regional controls

All runs below use the same frozen profile `976da597f2bcd0c7df3513e04cdad43fcc8a3c5fb427e091d5bfca6498ae73ea`, exact same PBF, 2 GiB heap, four workers and output zooms 9-13. Context preparation used the complete regional PBF, independent of output bounds.

| Control | Indexed targets / envelopes | Stored records, all dependencies | Stored records, selective | Every output tile | Whole-archive validation |
|---|---:|---:|---:|---|---|
| Stockholm | 66 / 109 | 156,159 | 584 | All 103 byte-identical; IDs, attributes, paths and sequence match | Both archives pass: 240 tile-features, zero errors |
| Tokyo | 601 / 985 | 341,286 | 7,698 | All 343 byte-identical; IDs, attributes, paths and sequence match | Both archives pass: 2,363 tile-features, zero errors |

Both candidate generations have zero processing failures, zero SDK geometry failures and no diagnosed source omissions. Stockholm skipped 155,575 dependencies and retained 518; Tokyo skipped 333,588 and retained 7,097. Stored totals also include raw dam targets. Context files are 40,960 / 131,072 bytes. These are controls against our all-dependency implementation, not against the supplied RBT reference. Source preparation and global-job contention prevent an end-to-end performance claim.

Evidence under `test-output/`:

- `comparisons/data/{stockholm,tokyo}-dam-context-v2.json`: complete generated-archive controls with sequence required.
- `validation/{stockholm,tokyo}-dams-{all,selective}-v2.json`: full scans of all four archives.
- `candidates/{stockholm,tokyo}-dams-{all,selective}-v2.mbtiles.build.json`: source, artifact and dependency diagnostics.
- `performance/{stockholm,tokyo}-dams-{all,selective}-v2/metrics.json`: generation measurements including concurrent machine activity.
- `test-data/prepared/dam-context/{stockholm,tokyo}-v2.sqlite.source.json`: preparer receipts.

Unit fixtures additionally check both hemispheres/polar buffers, exact 0.005-degree boundary inclusion, whole long-road retention, split-road aggregation, area-echo suppression, label decisions, concurrent queries, changed input/content identities, missing-target rejection, target budgets and missing required/inner references. Existing expected join outputs remain asserted independently of the new control.

## Reproduction with a newly built profile

Run from the repository root. Build and run available checks first. Preserve the frozen artifact between preparation and generation; rebuilding a profile requires a new matching context. Replace `FRESH` in every generated path.

```powershell
Set-ExecutionPolicy Bypass -Scope Process -Force
. ./scripts/Use-Toolchain.ps1
$damJar=(Resolve-Path target/planetiler-rbt-0.1.0-SNAPSHOT.jar).Path
$damSha=(Get-FileHash $damJar -Algorithm SHA256).Hash.ToLowerInvariant()
$damFrozen="$rbtRepoRoot/.tools/rbt-run-artifacts/$damSha.jar"
if(-not(Test-Path -LiteralPath $damFrozen)){Copy-Item -LiteralPath $damJar -Destination $damFrozen}
if((Get-FileHash $damFrozen -Algorithm SHA256).Hash.ToLowerInvariant() -ne $damSha){throw 'Frozen profile changed'}
$env:RBT_PROFILE_ARTIFACT=$damFrozen
$env:RBT_HEAP='2g'
$damCp="$damFrozen;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar"

java -Xmx2g --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow `
  -cp $damCp org.releasablebasemaptiles.rbt.PrepareDamContext `
  --osm-path=test-data/extracts/stockholm.osm.pbf `
  --output=test-data/prepared/dam-context/FRESH.sqlite `
  --work-directory=test-output/dam-context/FRESH --threads=4

# Repeat with a fresh output and without --dam-context for the control.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Measure-Rbt.ps1 `
  -RunId FRESH_SELECTIVE --layers=dam_polygon,dam_line,dam_label `
  --osm-path=test-data/extracts/stockholm.osm.pbf `
  --bounds=17.4,58.9,18.9,59.8 --minzoom=9 --maxzoom=13 --threads=4 `
  --dam-context=test-data/prepared/dam-context/FRESH.sqlite `
  --output=test-output/candidates/FRESH_SELECTIVE.mbtiles
```

Validate both entire archives with `Test-Archive.ps1`; compare with `compare-generated-archives.mjs --require-sequence`. Use the same frozen artifact for both generations. Newer artifacts will have different hashes from the evidence above.

## Global target-input preparation and environment recovery

`scripts/prepare-dam-targets.py` filters a complete parent PBF with the two expressions in [dam-target-filters.json](../config/dam-target-filters.json), retains referenced objects, checks nodes and all required/ignored area and waterway members, and records parent/target SHA identities. Its source-selection receipt deliberately claims zero complete output layers. Only `PrepareDamContext` accepts it as a target superset, after verifying both filter keys, all member reports and their input SHA. Keep using the complete parent PBF for the actual basemap build.

The preparer has output, context/sort, free-space and pending-download budgets. Charge simultaneous jobs with `--additional-reserved-gib`; the current building job reserves up to 64 GiB output plus 16 GiB scratch independently of its 64 GiB free-space reserve. Do not assume the current capacity snapshot will still fit tomorrow.

The managed launcher is `scripts/Start-DamTargets.ps1`; it records PID/logs in `test-data/download-logs/dam-targets-run.json`. The first global run started at `2026-10-23T05:12:49Z`, manager PID 7036. Preflight free bytes were 180,729,184,256 against 158,913,789,952 required, including 80 GiB charged for building output/scratch growth and a separate 64 GiB reserve. Inspect actual process identity, `native-run.json`, both logs and the final output receipt; launch alone is not completion. Do not edit its pinned Python/checker/filter/toolchain files during this run.

Example intended sequence, **not yet a successful global control**:

```powershell
.tools\geo\python.exe scripts/prepare-dam-targets.py `
  --input test-data/extracts/global-base.osm.pbf `
  --output test-data/extracts/FRESH-dam-targets.osm.pbf `
  --work-directory test-output/extraction/FRESH-dam-targets `
  --maximum-output-gib 2 --maximum-context-gib 1 `
  --reserve-free-gib 64 --additional-reserved-gib 80

# After the native target receipt passes, use the same frozen Java setup above:
java -Xmx2g --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow `
  -cp $damCp org.releasablebasemaptiles.rbt.PrepareDamContext `
  --osm-path=test-data/extracts/global-base.osm.pbf `
  --target-input=test-data/extracts/FRESH-dam-targets.osm.pbf `
  --output=test-data/prepared/dam-context/FRESH-global.sqlite `
  --work-directory=test-output/dam-context/FRESH-global --threads=4
```

Initially on 23 October, Windows Application Control rejected launching the pinned `osmium.exe` (WinError 4551); Code Integrity event 3077 named this exact executable. At that point the small Stockholm native-filter integration had not executed and remained unverified. The same policy blocked `xerces-c_3_3.dll` in the optional GEOS regression and native pyosmium imports in two existing Python integration tests. The initial failure logs and environment-event snapshot remain preserved. No policy setting, executable rename or toolchain pin was changed by the implementation.

The preceding paragraph is the initial failure history, now resolved. After the user reported changing Smart App Control, Osmium 1.19.1, GDAL 3.13.3/GEOS 3.14.1 and pyosmium imported/executed successfully. The complete unexcluded `Test-Repository.ps1` passes all 132 Java/17 Node tests and vendor/generated-rule/PowerShell checks (`dam-context-full-repository-checks.log`); all 19 Python tests pass (`dam-context-python-final-tests.log`). Preserve the old failure as `stockholm-dam-targets-v1-blocked.log` and use `stockholm-dam-targets-v1-restored.log` for the successful filter.

Stockholm's 80,672,793-byte parent filters to 5,531 bytes, SHA `78e9c6a91a8b5a38dc163763a285643fea6e5d3be0cf297f79ad9003510df397`, with complete node/member checks. Full-input and filtered-input v3 indexes match every target ID (66), query envelope (109) and identity. Both use frozen profile `0933613b49fbcc7edc83d5ecc6f1a79d7e979ac068af7c27bef2fce80b39cce2`. The full-baseline versus native-filtered selective v3 archives match all 103 tile bytes; both whole archives pass (240 tile-features, zero errors). Reports: `comparisons/data/stockholm-native-dam-targets-v3.json`, `stockholm-native-dam-control-v3.json`, and `validation/stockholm-dams-native-{all,selective}-v3.json`. This proves the actual SDK consumes the filtered input while the emitting profile continues to use the complete parent.

The native fixture additionally verifies `water=` dam/weir/flood-gate targets, all outer/inner multipolygon members, exclusion of unrelated roads/places, exact retained node/way/relation IDs, cache reuse and insufficient-capacity rejection. The current guard was also exercised against the actual 65,583,403,236-byte unfiltered global input: context creation rejects before creating work/output (`dam-context-global-input-guard.log`).

## Remaining acceptance tasks

- [x] Implement indexed dependency selection with source/rule/artifact identity checks and fatal missing-target detection.
- [x] Prove complete Stockholm and Tokyo tile-byte equality with all-dependency controls and whole-archive QA.
- [x] Run the native dam-only filter end to end; compare full-input and filtered-input target sets and emitted tiles, including native member-retention fixtures for multipolygons with holes and `water=` targets.
- [ ] Exercise output-boundary and antimeridian crossings in encoded fixtures; retain entire dependencies and target geometry.
- [x] Prepare and verify the complete global target index with simultaneous building capacity reserved and object-specific source decisions retained.
- [ ] Measure complete global selected-dependency counts and prove emitting-stage output within the full node/sort/store budget; index preparation alone does not complete this gate.
- [ ] Resolve wide-feature geography-buffer cases using a PostGIS oracle; current wide-geometry rejection remains explicit.
- [x] Re-run the full, unexcluded repository suite in the intended environment; restore all native test gates.
- [ ] Compare the three dam layers with RBT, accounting for source dates, before final layer approval.
