# Planetiler RBT

Country-scale work follows [Sweden, Europe, then planet](development-docs/country-to-planet-validation.md). [Sweden input preparation](development-docs/country-input-operations.md) is running from the frozen local planet; full-country output remains pending.

A development implementation of the Releasable Basemap Tiles schema using Planetiler. The target is the supplied RBT MBTiles and five TileServer GL styles, excluding contours.

Implementation and visual parity are incomplete. Start with the [handover and phased plan](development-docs/README.md), then the [execution log and working commands](development-docs/execution-log.md). Large inputs and generated maps stay outside Git under `test-data/` and `test-output/`.

Run `scripts/Test-Repository.ps1` after provisioning the pinned portable toolchain. The small tests do not require the planet or downloaded auxiliary datasets. Real regional builds require prepared sources, as documented in the execution log.

Java is shared with `bst-rbt-vectorvector`: Eclipse Temurin **25.0.4.1+1** is installed
account-wide at `%LOCALAPPDATA%\Programs\Eclipse Adoptium\jdk-25.0.4.1+1`.
User-level `JAVA_HOME`, `JDK25_HOME` and `PATH` select it in new terminals.
Run `. ./scripts/Use-Toolchain.ps1` in an existing PowerShell session.
Provisioning reuses the matching shared JDK instead of downloading another copy;
other machines can still provision the pinned portable JDK when none is installed.
The toolchain lock remains the version and checksum authority.
