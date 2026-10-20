# Planetiler RBT

A development implementation of the Releasable Basemap Tiles schema using Planetiler. The target is the supplied RBT MBTiles and five TileServer GL styles, excluding contours.

Implementation and visual parity are incomplete. Start with the [handover and phased plan](development-docs/README.md), then the [execution log and working commands](development-docs/execution-log.md). Large inputs and generated maps stay outside Git under `test-data/` and `test-output/`.

Run `scripts/Test-Repository.ps1` after provisioning the pinned portable toolchain. The small tests do not require the planet or downloaded auxiliary datasets. Real regional builds require prepared sources, as documented in the execution log.
