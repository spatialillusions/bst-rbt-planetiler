# Explicit graph-key mode and context qualification

**25 October completed country controls:** corrected core attribution, whole uniform land-cover archive/**81,016 native operations**, all-59-layer assembly and 70 Swedish style pairs are verified. Eight core source workers preserve the entire archive with a 14.9% elapsed reduction. [Current commands, receipts, coverage limits and remaining US/context/scale gates](sweden-basemap-visual-qualification.md). Default graph mode remains legacy; old running and pending-country phases below are historical, not current recovery instructions.

**Later country qualification:** [Complete Sweden core attribution](country-core-uniform-qualification.md) now passes 245 Java / 127 Python tests. All 25 changed tiles are accounted for; the uniform land-cover primary is running. The v22 qualifier produces the same entire v21 JAR. Default legacy and final style/global gates are unchanged.

25 October 2026. The ocean correction can now be selected and audited in managed builds. It remains experimental and **defaults to legacy**. [Native geometry attribution](ocean-correction-native-qualification.md) is complete for the observed 22 ocean changes; original ABT/full-country/style acceptance is separate.

## Implemented behavior

`RbtMain` and `PrepareDamContext` both accept `--jts-graph-keys=legacy|uniform`. They set the underlying graph property from this option before geometry processing. An externally supplied `-Drbt.experimental_normalized_graph_keys=true` no longer silently changes a default or explicit legacy main/context run. Direct reduced graph tests still exercise the property intentionally.

The actual main build manifest records `jtsGraphKeys`. `build-independent-family-parallel.py` and `build-country-core-parallel.py` accept the same option, include it in their signed profile options, forward an explicit child argument and verify the actual manifest/command. Both reject a profile lacking the packaged mode helper/main field before expensive source inventory. The independent controller requires an explicitly staged qualified profile; it no longer copies the stable historical target as a fallback. Existing legacy controllers and completed producer receipts are unchanged.

Dam context identity remains **`dam-target-envelopes-v1`** with exactly the existing identity fields for legacy mode. Uniform mode uses **`dam-target-envelopes-v2`** plus `jtsGraphKeys: uniform`. This is an identity version; the SQLite/receipt container format and `kind: dam-target-envelopes-v1` remain unchanged. The profile, source, mappings, coordinates, tags, SDK and review hashes remain mandatory. Same-profile/same-source contexts cannot cross modes. Old contexts still require their exact original profile; preserving the legacy identity shape does not make them compatible with a new JAR.

## Qualified artifact and terminal checks

Fresh isolated profile: `test-output/parallel-stages-development-v21-graph-mode/profile.jar`, SHA-256 **`a47bba2fbd993db75e1dd1ad661a01957946c79520040c650bdfd09660d66918`**. Its only changed JAR entries versus the storage-qualified v17/v20 profile are the main/context classes and new `JtsGraphKeys`; geometry implementation classes are unchanged. Stable `target/` is unchanged.

- [x] **242 Java tests**, zero failures/skips, including opposite external JVM property, explicit/invalid modes and real SQLite context mismatch rejection.
- [x] **127 Python tests**, complete suite with the primary idle, including missing mode/child argument, wrong actual manifest, changed signature and old-profile early rejection. The suite includes actual Windows aggregate reservation controls; none were waived.
- [x] Both actual managed regional family runs preserve **all 2,181 compressed tile payloads**, feature sequence and numeric carriers against the storage-qualified baseline. Every **1,149 native operation** and complete source/cascade accounting is conserved in each mode.
- [x] Both complete Sweden filtered-target context builds pass **7,810 targets / 13,519 envelopes**, with zero target/SDK/partial-ring failures. Full target identities and envelope multisets match across modes. SQLite insertion IDs and RTree packing are scheduling details and are excluded from geometry comparison.
- [x] Actual packaged Java and Python consumers compute identical identities for both contexts and reject the opposite mode. All runtime controls force the external experimental JVM property true, so the legacy path explicitly overrides it.
- [x] Existing **45 Node tests** were qualified during storage migration; maintained Node sources are unchanged in this implementation.
- [x] Full Sweden core uniform generation and complete native delta attribution. Final family/style/context adoption remains open; see the later country handover.

[Checked-in qualification evidence](evidence/graph-key-mode-20261025.json) indexes 726 immutable artifacts and the terminal inventory resource receipt. Terminal checks and frozen launcher/probe sources are under `test-output/graph-mode-runtime-v1/`. Full suites are under `parallel-stages-development-v21-graph-mode/` and `graph-mode-tooling-tests-v1/`. All generated data physically lives under the [shared geodata project outputs](geodata-storage-operations.md).

## Reproduce safely

Stage the exact profile in a **fresh** managed work directory. Add `--jts-graph-keys=legacy` for an ordinary preservation run or `--jts-graph-keys=uniform` for an explicit candidate. Keep existing family/source/kernel/worker/budget arguments; this option is not a different cartographic recipe. Do not pass only the old JVM property when launching a new main/context artifact.

For direct launches:

```powershell
$env:RBT_PROFILE_ARTIFACT = (Resolve-Path 'test-output/parallel-stages-development-v21-graph-mode/profile.jar').Path
# Pass --jts-graph-keys explicitly through scripts/Run-Rbt.ps1.
```

For a country core, build a matching context with the same profile and `--jts-graph-keys` before invoking the country controller. Use the full parent source identity and the already verified complete dam-target subset. Require world target bounds; emission bounds must not restrict context preparation. The actual pair of successful context commands, packaged Java probe and regional commands are retained in the runtime control directory; copy commands to fresh names instead of editing those records.

Context identity must match all three places: SQLite state, receipt identity and successful target-geometry audit. A renamed file, manually changed receipt or bypassed profile check is not a migration. The consumers deliberately reject mismatches.

## Country trial and recovery

Trial output: `test-output/candidates/sweden-core-v7-uniform.mbtiles`. Controller work: `test-output/country-core/sweden-v7-uniform/`. Launcher state and exact command: `test-output/graph-mode-country-v1/run.json` and `command.json`. Context: `test-output/graph-mode-runtime-v1/dam-uniform.sqlite`.

This trial uses 24g heap, four source workers, eight join/water/render/QA workers, two native workers and a **32-GiB aggregate job cap**, with 16-GiB host/10-GiB other reservations and the 8-GiB host free-memory guard. Admission additionally required at least 40 GiB free physical memory; 57,422,405,632 bytes were available. The trial is not resumable mid-generation. Preserve failure/partial output and choose fresh paths after any failure.

Do not infer that a job is live from `run.json` alone. Resolve its recorded controller PID against the actual process/creation identity and observe the native run/resource handle. Poll an existing live handle through an observation timeout; do not start another writer. A structurally published `.core.json` is the prerequisite for comparisons, not adoption evidence by itself.

## Remaining junior phases

1. Finish the current country trial. Require successful generation and complete parallel archive QA/source audits and verify the signed graph mode, context and measured resource receipts.
2. Compare every country tile/layer against retained core v6. Keep a complete list of changed opaque layer payloads and exact IDs/carriers/sequence diagnostics. Verify the full ocean layer against the independently validated corrected ocean archive; account for every additional non-ocean change.
3. Run the complete Sweden land-cover recipe with explicit uniform mode if this candidate is to be adopted across all families. Require every native operation and complete archive/payload conservation or independent attribution for every difference. Regional equality alone does not close this country gate.
4. Assemble all 59 base layers using the supported parallel family merger and validate complete per-layer payload conservation and full archive QA. Different family profile hashes remain explicit. Exclude contours from the base-generator acceptance; the optional external overlay remains a separate user-requested extension.
5. Run all five supplied styles over representative urban, coastal, mountain, lake/river, rural and US-specific cases. Preserve same-input original ABT controls and classify source-date/context differences separately. Complete the country acceptance ledger, largest-task/capacity and remaining CPU utilization work before Europe, then planet.

The graph-mode signing/context blocker is resolved. Full-country geometry adoption, original/style/context fidelity and planet capacity remain open.
