# December 9 archive policy comparison

The December 9 publication merged four separately rendered MBTiles families into a PMTiles archive with 86,494,701 addressed tiles. The unified Windows candidate renders the selected layers together and writes PMTiles directly. Compare tile addresses and stored bytes first, then compare the decompressed layers on changed tiles. Archive metadata, compression and directory layout can change the file checksum independently of tile content.

## Source and policy evidence

The three historical OSM-reading families and the unified candidate bind the same 96,205,223,744-byte OSM snapshot. Its SHA-256 is `8ffa02a31a4035e22349ec0f2d1b95e4afe2ca62985cf436c90ba2b7261853ab`. The December 9 archive's recorded SHA-256 is `d5f4302bd9b9e139bab7459e359e837c107631b80cec3f7586aa203efe8cae1f`.

Both landcover preparations used Overture release `2026-11-18.0` with 128 matching raw Parquet pins. Both recorded 5,086,459 extraction rows and 66,330 overview rows. The prepared files have different digests, and the historical payloads were retired. Logical equality of all prepared features remains unverified.

| Policy | December 9 families | Unified Windows planet candidate |
| --- | --- | --- |
| OSM tag retention | `upstream` for core, landcover and cemeteries | `reference-2026-09` |
| Node coordinates and feature order | Imposm coordinates and Tippecanoe line and point order | Same |
| JTS graph keys | Uniform in the OSM-reading families | Legacy with a scoped retry for built-up topology failures |
| Multipolygon segments | `imposm-recovery` for core, `imposm` for landcover, `planetiler` for cemeteries | `planetiler` |
| Landcover rendering | Tippecanoe polygon and point grids, Imposm point placement and landcover tiny polygon reduction | Planetiler grids and point placement, tiny polygon reduction off |
| Landcover join | GEOS union and PostGIS simplifier in the landcover family | GEOS union and PostGIS simplifier |
| Water join | GEOS for oversized components in core | GEOS for oversized components with bounded recovery |
| Military rendering | Tippecanoe grid and labels, military tiny polygon reduction and Wagyu cleanup in core | Planetiler grid and labels, JTS cleanup |
| Raw building areas | PROJ in the buildings family | Java when raw building mode is selected |
| Bathymetry | Qualified GEBCO artifact | Same raw source and nine tiers, separately qualified with the current encoder |

The historical landcover reducer reports 1,254,115 dropped inputs and 1,581,072 changed rings on roughly 109 million attempted feature inputs. Test the grid, label placement and tiny polygon policies separately against identical landcover inputs. Compare shared reader policy changes against core and cemetery differences. A reader policy change requires regenerating the bound dam context. Compare military settings and Java/PROJ building area attributes independently.

## Qualification completed

- The rejected December 12 intermediate supplied diagnostics for 1,404 sampled addresses. Of those, 913 matched the December 9 stored payload, 12 were absent in both, and 479 changed. This sample found no one-sided addresses. Landcover polygons, small landcover polygons and landcover labels account for much of the observed change.
- The producer rejected that intermediate after 93 built-up topology failures. The scoped retry passed all 93 archived cases in replay.
- The packaged Windows Stockholm fixture selected all 63 layers. Producer-bound deep verification passed with zero errors across 51 addressed tiles. Fifty payloads matched the former workflow exactly. The change at z7/70/37 was confined to ocean geometry and covered about 0.090% of the tile area. Layer schemas, water and landcover matched. Two versus four raw planet-join workers showed the same result, and two runs at four workers produced identical archives.
- Monaco matched all 10 stored payloads. The GEBCO fixture matched all 50,602. After interruption of a managed GEBCO run following its seal, the verified retry recovered all 50,602 payloads and retired the checkpoint after QA. The direct plans produced no intermediate MBTiles.
- The managed OSM receipt avoided the 96.2 GB integrity reread. The SDK still performs its two ingestion passes when ingesting new input.
- The retained 6,000-component ABT transaction replay used 94 commits with the existing 128-update or 32 MiB batch policy, versus 12,000 commits. Median transaction time fell from 91.21 to 0.79 seconds with identical SQLite rows and successful rollback recovery. This measurement covers component transaction writes.
- The direct writer's bounded exact-byte repeat cache preserved the complete archive checksum in paired replays. Median wall time fell 6.4% on the 50,602-address GEBCO replay and 36.9% in a repeat-heavy replay. The native dispatch microbenchmark preserved all coordinate counts and isolated a benefit from typed invocation. Native binding and identity policy stayed as qualified.

## Full-planet acceptance still pending

1. Run the exact frozen Windows package and reviewed request with the verified source set, strict NGA coverage, qualified GEBCO and `"verificationMode": "deep"`. Retain the distribution and plan checksums, source receipts, attempt logs and resource evidence.
2. Compare every tile address and stored payload with December 9. Decompress changed tiles, count differences by zoom, then compare layer schema, feature counts, tags, order and geometry at fixed and stratified addresses.
3. Accept the new archive and update the mapbundle producer binding after accounting for material differences. Keep the prior archive and its runnable bindings for recovery.

These results qualify the named Windows fixtures. Native macOS qualification for this candidate was skipped. [Render workflow](render-workflow.md) · [Local inputs and offline sharing](reuse-and-share-sources.md)
