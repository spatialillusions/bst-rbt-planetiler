# Planetiler RBT

**Planet prerequisite:** finish and verify the complete Europe basemap, resolve outstanding ABT fidelity issues, and close the [mandatory acceptance gate](development-docs/abt-parity-before-planet.md) before starting planet generation. The user authorizes proceeding to planet after that evidence-backed gate closes.

**Europe v4 has stopped** on stale cache evidence; no complete Europe core is accepted. [Terminal findings and next sampling gate](development-docs/cache-refresh-cadence-handover.md). User-directed [scratch cleanup](development-docs/artifact-retention-and-cleanup.md) reclaims about **725 GiB on C: and 285 GiB on D:**. [AGENTS.md](AGENTS.md) makes cleanup part of future terminal runs. Source data, candidate/reference maps and useful evidence remain.

**Capacity qualification updated:** the last Europe attempt stops on stale cache evidence; no complete Europe archive is accepted. New selected-view sampling, bounded larger query batches and explicit start-based refresh pass five minutes of loaded native controls with a measured **1.688-second** worst evidence age under the unchanged two-second policy limit.

The new launcher/controller preserves the complete regional core and 59-layer archive byte-for-byte. **871 Windows tests / 174 Linux helper tests**, actual CLI controls, cached reuse, independent publication checks and all 21 original global-building pins pass. [Qualification and remaining phases](development-docs/cache-refresh-cadence-handover.md), [frozen evidence](development-docs/evidence/cache-cadence-qualification-20261026.json), [current checkpoint](development-docs/current-checkpoint.md), and [historical status](development-docs/readme-status-history-20261026.md). Europe/planet output and remaining ABT fidelity are unproved.

A development implementation of the Releasable Basemap Tiles schema using Planetiler. The base converter targets the supplied RBT MBTiles' 59 non-contour layers and five TileServer GL styles. External contours and mountain peaks are an optional extension.

Implementation and visual parity are incomplete. Start with the [handover and phased plan](development-docs/README.md), then the [execution log and working commands](development-docs/execution-log.md). Large inputs and generated maps stay outside Git. Shared data lives under `D:\geodata`; this project's prepared inputs and outputs use `D:\geodata\projects\bst-rbt-planetiler\inputs` and `outputs`. Repository paths `test-data/` and `test-output/` remain compatibility links. See [storage layout, migration and recovery](development-docs/geodata-storage-operations.md).

Current managed parallel builds require the [explicit graph-key mode profile](development-docs/graph-key-mode-operations.md). `--jts-graph-keys=legacy` is the default; `uniform` is an experimental correction under country validation. The actual build and dam context record the selected mode.

The supplied `D:\geodata\Contours\contours.mbtiles` contains `contours` and `peaks` vector layers at zooms 9–13. Its generator is in `D:\GitHub\bst-rbt-vectorvector`. Investigate using these layers to approach the reference RBT contour appearance, with mountain peaks as an additional feature. Contour generation stays in that project. The base conversion must remain usable without this file: terrain integration must be opt-in, accept a configurable source path, and introduce no mandatory contour dependency.

The preferred first deployment approach is to serve this archive as a **separate optional vector source** in TileServer GL. Generate derived config/styles in a separate output folder, preserving the supplied input styles and assets. Point contour display layers at the external source and add peak symbols with optional name/elevation labels, theme-matched contour colors, and zoom/rank/collision controls. Without an overlay, generated styles must omit its source and display layers. Preserve the original themes' contour visibility; enabling contours in additional themes should be an explicit choice. Only DARK and TOPO currently display contours.

A **single final MBTiles file** remains an optional packaging alternative after base conversion. Reuse the regional composition work, preserve existing layer payloads and each layer's extent, and include contour/peak attribution. Planet-scale composition still needs bounded parallel processing, complete source/output QA and conservation checks. Separate-source rendering avoids that large merge during development and lets terrain update independently. Regional composition and peak-marker previews already exist; neither final global packaging nor the separate-source deployment workflow is complete. Track implementation and verification in the [terrain handover](development-docs/terrain-overlay-handover.md), including the new separate-source phase.

Run `scripts/Test-Repository.ps1` after provisioning the pinned portable toolchain. The small tests do not require the planet or downloaded auxiliary datasets. Real regional builds require prepared sources, as documented in the execution log.

SDK renderer changes also have a [qualified isolated overlay and standard Maven build recipe](development-docs/military-clipping-and-build-handover.md). Maven uses explicit source roots, a bounded test heap and optional `rbt.build.directory` for fresh output outside `target`; original artifacts remain available for comparisons.

The opt-in [complete military-family qualification](development-docs/military-labels-and-family-qualification.md) now matches all 18,906 original polygons and 4,484 labels, including numeric carriers and feature order. All 35 military-only image pairs are byte-identical across the five supplied styles. It shares the bounded native worker pool; raw-source/controller adoption and broader US/scale acceptance remain open.

The [direct raw FileGDB preparer](development-docs/disdi-raw-source-and-adoption.md) reproduces that complete military archive from verified raw data, without the curated adapter. The [qualified military-only grid](development-docs/military-scoped-grid-qualification.md) preserves the entire military archive with global grids unchanged and passes 267 tests in both build paths. [Managed original military core operations](development-docs/military-managed-core-operations.md) now verify raw-source/runtime/native publication, actual Washington generation, cache/rejection controls and independent family inspection; all 143 Python tests pass. Full-US family merging, broader context/style and Europe/planet scale gates remain open.

Java is shared with `bst-rbt-vectorvector`: Eclipse Temurin **25.0.4.1+1** is installed
account-wide at `%LOCALAPPDATA%\Programs\Eclipse Adoptium\jdk-25.0.4.1+1`.
User-level `JAVA_HOME`, `JDK25_HOME` and `PATH` select it in new terminals.
Run `. ./scripts/Use-Toolchain.ps1` in an existing PowerShell session.
Provisioning reuses the matching shared JDK instead of downloading another copy;
other machines can still provision the pinned portable JDK when none is installed.
The toolchain lock remains the version and checksum authority.
