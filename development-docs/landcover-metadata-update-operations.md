# Land-cover first-level metadata update

23 October 2026. The cancelled planet diagnostic spent substantial time in deferred joins. The first dissolve pass was decoding every stored source WKB, serializing it again and updating the RTree even when geometry had already reached that zoom. This change removes that redundant Java geometry work while preserving the geometry and spatial bounds.

## Implementation and verified behavior

`SpatialStore.updateAttributes` uses one prepared statement to change only JSON attributes. It preserves the original WKB, source identity, double-precision envelopes and RTree rows, retains exact promoted float serialization, rejects an absent FID, and uses the existing 10,000-write commit threshold. SQLite may still rewrite row pages containing geometry; this is not a claim that all geometry-page I/O disappears.

`DeferredLandcover.finish` reads the stored double-precision envelope when `_currentZoom` already equals the requested level. The source insertion and every subsequent geometry update reject empty shapes. Later cascade levels still decode, area-filter, simplify, reject empties and synchronize geometry/bounds exactly as before. Cell arithmetic, grouping order, union kernel, simplifier and limits are unchanged. Per-level diagnostics now distinguish `sourceMetadataOnlyUpdates` from `sourceGeometryUpdates`.

- [x] A regression control verifies exact WKB/bounds/index/source-ID preservation, repeated metadata updates, exact float serialization, absent-FID rejection, and that a subsequent real geometry change still updates the RTree. A sentinel coordinate-update trigger proves attribute-only writes bypass that trigger.
- [x] All **170 Java tests pass**, including existing multi-level dissolve, cross-cell reconciliation and native geometry controls.
- [x] Complete Stockholm control: **1,843/1,843 compressed tile blobs**, all **178,387 features** and feature sequence unchanged; full QA has zero errors. Complete MBTiles file SHA also equals the immediately preceding default baseline.
- [x] Complete Tokyo control: **118/118 compressed tile blobs**, all **28,803 features** and feature sequence unchanged; full QA has zero errors.
- [x] First-level metadata-only counts are **23,017 Stockholm / 27,134 Tokyo**, with zero geometry updates at that level. Lower-level real geometry updates remain active.
- [ ] Measure controlled large-input/global deferred-join time, process memory and I/O before claiming an end-to-end speedup.
- [ ] Resolve the separate 52 upstream-rejected source reviews, two recovered duplicate-member cases, managed-family mode identity and global union capacity before a fresh whole-family attempt.

Frozen tested profile SHA-256: `5df2c74c7ab31e0db227cb5cf69ae6bbc0a6daf3f642bd9155b56c86eadc416c`. [Evidence](evidence/landcover-metadata-controls-20261023.json) binds source/baseline/output/profile hashes, full QA, all-tile controls, per-level counts and measured resource receipts. Observed regional totals are 67.16 seconds / 74.94 seconds, with concurrent building work; these are observations rather than a controlled speedup result.

## Reproduce and continue

Build through `scripts/Build.ps1`; freeze the resulting profile before measurements. Use fresh outputs and the documented exact Stockholm land-cover PBF / Tokyo base PBF and bounds from the evidence. Run the same ordinary JTS/default-segment land-cover-only commands with a 2 GiB heap and four threads. Run `ValidateArchive` on every complete archive, then `scripts/compare-generated-archives.mjs --require-sequence` against the recorded pre-change baseline. Require zero losses/QA errors, no missing tiles, equal sequence and every tile blob byte-identical.

The original building manager continues with its separate frozen artifact and 21 pinned helpers/inputs. These Java source changes do not replace that artifact. The old non-resumable global land-cover work remains preserved and stopped; a future attempt requires fresh work/output and the existing publication gates.
