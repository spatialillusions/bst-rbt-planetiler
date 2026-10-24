# Global building family publication, 24 October 2026

The independent global building family has completed generation, assembly, a full archive scan and atomic publication. This closes the building-generation operation. Original RBT fidelity and a complete planet basemap remain separate acceptance gates.

| Result | Value |
| --- | --- |
| Archive | `test-output/candidates/global-buildings.mbtiles` |
| Bytes | 43,950,268,416 |
| Producer output SHA-256 | `6fd5ff53b029dd7d69cbf5d677d685f166dd0e8c3bece18443cfe8a90cc08330` |
| Ownership cells | 1,024, including 569 explicitly empty cells |
| Tiles | 4,542,765 |
| Feature instances | 2,752,230,373 |
| Full-scan schema/geometry errors | 0 |
| Content | `building_polygon`, z11–13 |
| Frozen profile SHA-256 | `de890d0a1863816a3d999c6f08b4e440efc1fb8aa40bd9bef452ad6b86163715` |
| Publication UTC | 2026-10-24 15:34:37 |

Feature instances include tile/zoom duplicates. They are not a unique building count. The archive deliberately reports `partial-development`, `parityAccepted=false`; the other 58 base layers and terrain are absent.

## Completed verification

- [x] Recover and verify committed owners after the documented interruptions and hardware relocation.
- [x] Complete all 1,024 owners and verify their signed evidence/payloads during supported assembly.
- [x] Scan every assembled tile; retain zero-error validation and successful exit receipts.
- [x] Hash the assembled archive and atomically publish it with its supported build manifest.
- [x] Independently check publication manifest, QA report, ownership metadata, profile/signature and all 21 frozen pins. See [publication evidence](evidence/global-building-publication-20261024.json).
- [x] Verify all 1,024 successful owner metric artifacts and their hashes.
- [x] Cross-check the 12 already-exported Sweden owner records against the published global database. Their signed counts/evidence/payload digests remain identical; no subset re-export is necessary.

The independent audit uses short read-only SQLite queries and the producer's freshly recorded output digest. It does not repeat the 44-GB archive read immediately after publication while country work is starting. The full producer scan/hash and signed receipts are retained.

## Resource interpretation

Every successful owner used a 4g Java heap. Across the 1,024 owner metric files, maximum sampled aggregate working set was **7,337,488,384 bytes** and maximum sampled aggregate private memory was **5,317,136,384 bytes**. Sampling was every two seconds; shared pages can be counted more than once. These are observed process aggregates, not an enforced whole-job peak or proof of full-basemap memory requirements.

Summed successful owner-generation elapsed time is **48,477.266 seconds**, approximately 13h28m. It excludes failed attempts, pauses, downloads, assembly and final QA. Final QA took **5,180.486 seconds**, approximately 1h26m20s. Do not present the sum as uninterrupted end-to-end elapsed time.

The original Overture selection contains 512 files / 276,863,520,053 bytes from release `2026-09-23.1`. Preserve the frozen native PROJ-area profile and source inventory. Historical text in the source manifest mentions GeographicLib; it does not override the recorded executable profile or its native-area evidence.

## Operator handover

1. Use the published path and `.build.json`, not the retired `.partial.mbtiles` path. Keep owner artifacts and legacy source-path junctions until a separately reviewed migration updates their signed evidence.
2. Use the supported independent-family inspection/assembler when composing Sweden or the planet. It verifies family ownership, payload conservation, coverage and supported receipts. Do not replace entire base tiles with building tiles.
3. Continue the already-published Sweden subset; its verification validates its copied context and does not require reopening the historical global parent path.
4. Preserve the producer's final QA/hash/publication evidence. Re-run an archive hash/scan when its identity changes or a later supported gate requires it, rather than repeatedly scanning this file during unrelated work.

## Remaining acceptance

- [ ] Compare building fill/ordering at owner boundaries and the dateline against original RBT controls.
- [ ] Complete Sweden's remaining families, supported merge and 59-layer/five-style ledger.
- [ ] Finish original native US/source cases and regional fidelity gates.
- [ ] Qualify Europe and the complete planet basemap under the current 64-GiB machine budget.
- [ ] Compose supplied contours/peaks through the separately documented terrain process.

Successful publication released the serialized coordinator to Sweden core v4 and then land-cover v3; both have now passed full QA/publication and the coordinator is terminal. A separately frozen water-worker profile also passes country water conservation in core v5, with two ocean residuals tracked before full-profile promotion. These changes do not alter the original published family artifacts.
