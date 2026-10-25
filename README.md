# Planetiler RBT

[Windows cache-policy counter qualification](development-docs/windows-cache-policy-counter-qualification.md) now passes 204 Windows Python tests, 20 policy tests on Windows/Linux, bounded live API controls and all 21 legacy building pins. The versioned candidate library leaves build launchers unchanged. Owned-file residency collection, an enforcing wrapper, actual Java C:/D: lookup replay and a complete Europe build remain open.

[C: versus D: storage measurements](development-docs/c-vs-d-storage-performance.md) favor C: for a future temporary node store: about 174k versus 88k IOPS in repeated queued 4-KiB reads. D: shows large variability and a low short write result. All follow-up checks and full source hashes pass; no production paths change. Per-volume scratch admission, actual Java lookup replay and the cache-aware memory policy remain gates before a new large build.

[Untagged OSM point processing](development-docs/untagged-osm-node-dispatch.md) now avoids unused tag copying and layer dispatch while retaining all way-coordinate nodes. Isolated and standard Maven builds each pass 281 tests and three actual archive comparisons with identical complete bytes. Representative regional performance/adoption remain pending.

[Measured filter optimization](development-docs/europe-cpu-profile-and-filter-optimization.md) preserves all 1,186,905 baseline predicate results and actual synthetic archive bytes, with 279 isolated Java tests passing. It targets a CPU hotspot found before the Europe baseline was stopped. Broader adoption and whole-build timing remain separate checks.

[Stock Planetiler Europe investigation](development-docs/stock-planetiler-large-build-investigation.md) measures array/mmap and sparsearray on this machine. Sparsearray reaches about 50 million ways with late rates of 42,000-47,000/second, then stops at the existing 8-GiB available-memory threshold as mapped cache grows. Its actual node file is 47.3 GB versus array's 113.6 GB. [Cache-aware resource-policy qualification](development-docs/windows-mapped-cache-resource-policy.md) is the next gate; no complete Europe core or planet is accepted. Monthly orchestration remains deferred to `D:\GitHub\bst-mapbundle-pipeline`.

[Shared Overture storage and monthly updates](development-docs/overture-storage-and-monthly-updates.md): raw releases now live physically under `D:\geodata\Overture`. The portable updater checks the latest release, reuses verified unchanged objects and resumes changed-file downloads; offline mode and automatic worker selection are included. Monthly planet builds will use the latest available sources with exact versions recorded for each build. The phased guide tracks the remaining automation and planet acceptance work.

[Europe family preparation and original-source checks](development-docs/europe-family-preparation-and-native-checks.md) now verify **444,642 cemetery tiles / 3,789,409 instances / zero errors**, the complete dam index, all 13 auxiliary groups and 117 committed building owners covering the processing rectangle. The **8.02-GB land-cover source** passes complete node/member checks and cache verification under 8 GiB. **171 Python / 271 Java tests in each build path pass**. Complete Europe composition and planet generation remain open.

[Two complete local TileServer GL configurations](development-docs/tileserver-layout-and-publication.md) now separate the original data in `D:\geodata\RBT-US-Army\tileserver-gl` from our published Sweden/Washington maps in `D:\geodata\RBT-BattleStaffTools\tileserver-gl`. The guide includes launch commands for ports 8080 and 8081. Internal build work and historical evidence remain in project outputs.

[Washington's complete family assembly](development-docs/europe-completion-and-us-basemap-operations.md) now verifies **17,261 tiles / 21,218,879 instances / zero errors**, all 59 base layers accounted for (53 populated), and 30 five-style image pairs. [Europe source publication and cache verification](development-docs/europe-source-publication-20261025.md) are complete, including the 21-way recovery and all required-member audits. **170 Python tests and 268 Java tests in both build paths pass**. Final native/context/style acceptance, Europe geometry and global output remain open.

[Automatic worker selection and the Windows/Linux/offline handover](development-docs/hardware-portability-and-offline-plan.md) now guide fresh parallel core/family builds. On this 20-logical-processor host, an 8-GiB heap/16-GiB job selects 16 source, 8 geometry/QA and 2 native workers, with explicit overrides and a signed frozen plan. Actual automatic core/family builds preserve complete archive bytes. Full Linux native conversion and clean disconnected-machine acceptance remain planned work.

The [complete Sweden development archive and visual gallery](development-docs/sweden-basemap-visual-qualification.md) now cover all 59 base layers and 70 image pairs across the five supplied styles. Original/US/source-context and scale acceptance remain open.

Country-scale work follows [Sweden, Europe, then planet](development-docs/country-to-planet-validation.md). See the [current checkpoint](development-docs/current-checkpoint.md) for validated outputs and remaining acceptance gates.

[Higher-thread controls](development-docs/europe-admission-and-thread-budgets.md) preserve the entire archive in actual 8/16/20-thread core trials. The approximately 40-GiB Europe input now passes node/member/order/count verification, independent publication consumption and cache reuse after same-planet dependency recovery. Europe geometry generation requires separate admission.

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
