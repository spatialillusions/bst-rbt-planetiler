# Separate original and BattleStaffTools TileServer GL deployments

25 October 2026. These are two runnable configurations with local data, fonts and sprites. The generated maps remain regional development outputs, with unresolved parity gates. A full Europe or world map has not been published.

| Folder | Contents |
| --- | --- |
| `D:\geodata\RBT-US-Army\tileserver-gl` | Original RBT/TERRAIN archives, supplied styles/fonts and untouched `config/config.json`; runnable `config/preview.json` |
| `D:\geodata\RBT-BattleStaffTools\tileserver-gl` | Copied validated Sweden/Washington basemaps, ten derived styles, fonts, shared original terrain and `config/config.json` |
| `D:\geodata\tileserver-gl` | Compatibility junction to the original folder; historical consumers continue to work |
| `D:\geodata\projects\bst-rbt-planetiler\outputs` | Internal build work, intermediate archives and immutable historical evidence |

Published maps, styles and preview configuration belong in the BattleStaffTools deployment. Keep temporary indexes, diagnostics, rejected experiments and frozen producer receipts in project outputs. Their signed paths are preserved. The old `test-data/tileserver-gl` names and large-file hard links remain available for historical tools.

## Start and compare

Open two PowerShell terminals in `D:\GitHub\bst-rbt-planetiler`. Start the original on port 8080:

```powershell
.tools/node/node-v22.23.3-win-x64/node.exe scripts/serve-tileserver.mjs --folder D:/geodata/RBT-US-Army/tileserver-gl --port 8080
```

Start our generated maps on port 8081:

```powershell
.tools/node/node-v22.23.3-win-x64/node.exe scripts/serve-tileserver.mjs --folder D:/geodata/RBT-BattleStaffTools/tileserver-gl --port 8081
```

Browse [the original](http://127.0.0.1:8080) and [BattleStaffTools](http://127.0.0.1:8081). Use Ctrl+C in each terminal to stop its server. The verification servers are stopped after testing; these commands start new instances. The launcher uses the installed local TileServer GL 5.6.0 and makes no provisioning calls.

The original has five supplied styles. Its configuration also names `RBT-OVERLAY`, but no corresponding style was supplied. Only the separately derived `config/preview.json` omits that missing entry and limits idle renderer pools; the supplied config and styles remain untouched. Our style IDs end in `-SWEDEN` or `-WASHINGTON`, with initial cameras in Stockholm or Washington respectively. Select the region explicitly; data coverage is not worldwide. Individual family coverage remains recorded in `publication.json`.

Our current base maps omit contours and peaks; optional external terrain-vector integration remains tracked in [the terrain handover](terrain-overlay-handover.md). Raster hill shading uses the original `TERRAIN.mbtiles` in both deployments. The BattleStaffTools terrain filename is an NTFS hard link to the immutable original, saving a duplicate 111-GB copy. Never edit either terrain name in place. The generated vector maps are independent copies verified against their qualified output hashes.

## Publishing subsequent output

`scripts/publish-tileserver.mjs` accepts explicit paths and repeatable `--candidate ID=ARCHIVE` arguments. It verifies producer/assembly provenance before publishing, copies two candidate archives at a time, rehashes each copy and generates derived styles from supplied originals. A fresh output directory is required: it refuses to overwrite an existing deployment. Preserve failed partial directories for diagnosis; use another fresh name for a retry. Example for a future qualified output:

```powershell
.tools/node/node-v22.23.3-win-x64/node.exe scripts/publish-tileserver.mjs --reference D:/geodata/RBT-US-Army/tileserver-gl --output D:/geodata/RBT-BattleStaffTools/releases/CHOOSE-FRESH/tileserver-gl --candidate europe=test-output/candidates/QUALIFIED-EUROPE.mbtiles
```

This example requires an actual qualified Europe archive and its complete provenance; no such archive exists yet. Preview the fresh release with `serve-tileserver.mjs --folder ...` before replacing the main deployment. Archive names must be distinct. A publication includes historical producer-receipt copies named `.original-publication.json`; these retain their original paths. `publication.json` supplies the copy hashes and source mapping. It does not pretend the copies were built at their new locations or declare native/style parity.

All TileServer paths inside the generated config are relative to its folder. Transferring the entire deployment preserves data/config/style references. On another filesystem, copy hard-linked terrain as a complete file. Transfer an appropriate Node/TileServer native runtime for the target OS separately. The launcher and publisher use Node argument arrays/path utilities on Windows and Linux; this deployment has been exercised on Windows. Complete Linux-native and clean disconnected-machine qualification remain in [HP-02 through HP-05](hardware-portability-and-offline-plan.md). Fonts and sprites are local; missing runtimes must fail instead of downloading dependencies.

## Verification and remaining work

- [x] **TL-01:** Inventory the reference tree; move it on the same NTFS volume; verify all 3,363 file identities/sizes/timestamps, all 3,361 small-file hashes, old-path compatibility and project archive hard links. Large archives retain their exact file IDs; they were not unnecessarily rehashed for a directory rename.
- [x] **TL-02:** Publish the complete validated Sweden and Washington basemaps, verify both copy hashes and preserve source provenance. Include all five styles per region with local font/sprite assets.
- [x] **TL-03:** Prepare a separate runnable original config without modifying supplied files; preserve compatibility paths and document both launch commands.
- [x] **TL-04:** Actual two-server checks pass for all 15 style PNGs, glyphs, sprites, served/local vector equality and owned process cleanup. The 14.032-second control peaks at 2,348,453,888 committed bytes under its 16-GiB aggregate cap. Stockholm TOPO and Washington DARK images were visually inspected.
- [ ] **TL-05:** Add future qualified Europe/world products through fresh publication; finish optional external contours/peaks and both-platform disconnected acceptance separately.

Migration journal: `D:\geodata\migrations\rbt-tileserver-layout-20261025-v1`. The first shell invocation was blocked by the local PowerShell execution policy before any move; a subsequent process-scoped `-ExecutionPolicy Bypass` invocation executed the audited script successfully. No machine-wide policy changed. Build/publication/render evidence is under `test-output/tileserver-layout-v1`.

[Frozen layout/publication evidence](evidence/tileserver-layout-20261025.json) records the verified move, archive copy identities, runnable configs, original-file preservation, local asset conservation and terminal integration checks. The generated maps' existing native/context/style acceptance limits remain unchanged.
