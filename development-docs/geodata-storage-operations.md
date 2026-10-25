# Shared geodata storage and compatibility paths

**Current preview layout:** [separate original and BattleStaffTools deployments](tileserver-layout-and-publication.md) move the original tree into `D:\geodata\RBT-US-Army\tileserver-gl`, retaining the old root as a compatibility junction. Published generated maps/styles/configuration now live in `D:\geodata\RBT-BattleStaffTools\tileserver-gl`; immutable build work/evidence remain in project outputs. The earlier migration receipts below remain historical.

25 October 2026. Geodata belongs under `D:\geodata`; code, portable tools and compiled artifacts remain in the checkout. Shared datasets may be used by several repositories. **Migration and post-move qualification are complete.** All 61,011 original files pass size/time/identity checks, except the three deliberately shared hard links; 27,518 small receipt/code hashes and all 5,331 indexed historical artifacts pass. The exact regional control preserves 2,181 tile payloads and 1,149 native operations. All 231 Java / 119 Python / 45 Node tests pass. Duplicate reclamation frees **375,398,744,064 allocated bytes**, about 375 GB, without removing shared data or the project paths.

| Location | Purpose |
| --- | --- |
| `D:\geodata\OpenStreetMap` | Shared versioned planet/country PBFs already supplied by the user |
| `D:\geodata\RBT-US-Army\tileserver-gl` | Original RBT/TERRAIN archives and supplied preview assets |
| `D:\geodata\RBT-BattleStaffTools\tileserver-gl` | Published generated basemaps, derived styles and local preview assets |
| `D:\geodata\tileserver-gl` | Compatibility junction to the original US Army folder |
| `D:\geodata\Contours` | Optional external contours/peaks; no dependency for base conversion |
| `D:\geodata\Mapterhorn`, `D:\geodata\Hexgraphs` | Other shared user datasets; unchanged by this migration |
| `D:\geodata\projects\bst-rbt-planetiler\inputs` | Project source receipts, selected inputs, extracts and prepared indexes |
| `D:\geodata\projects\bst-rbt-planetiler\outputs` | Generated archives, work/scratch, comparisons, logs and evidence |
| `D:\geodata\Overture` | Shared directory alias for this project's existing versioned Overture inputs |
| `D:\geodata\RBT\auxiliary` | Shared directory alias for the existing RBT auxiliary source collection |
| `D:\geodata\migrations\bst-rbt-planetiler-*` | Audited move journal and verification; original duplicate names now hard-link shared files |

`test-data` and `test-output` remain directory junctions in the repository. Existing commands and historical absolute paths continue to locate the same data through those aliases, including the older C: checkout alias. The files remain excluded from Git. There is no cross-drive copy: root relocation is an NTFS same-volume directory move.

The selected planet and original RBT/TERRAIN archives use NTFS hard links to the verified copies in the shared folders. Their project-local names and adjacent source receipts remain available. Hard links refer to one physical file: editing any link edits the shared data. Keep versioned raw inputs immutable, download replacements to new filenames and create previews/styles in fresh output directories. Hard-linked duplicate names are not independent backups.

## Migration and verification

- [x] Inventory both locations and confirm no generating workers are active before mutation.
- [x] Complete `scripts/audit-geodata-storage.py`: all 3,364 compared files match byte-for-byte and SHA-256, using three bounded workers. Complete TileServer GL inventories agree. Guarded duration 521.578s, peak aggregate commit 87,752,704 bytes, below 4 GiB.
- [x] Add junction-aware Python evidence-name mapping and canonical Java output checks. Resolve real allowed roots before comparing containment; unrelated shared directories remain forbidden write targets.
- [x] Pre-move qualification: all **231 Java tests** and four actual Windows junction tests pass. Frozen profile `test-output/parallel-stages-development-v17-storage/profile.jar`, SHA `da9057a53530146b924e6a54c5709ebe4f1ab0b61dca47f99222ec3acad46cc7`. Geometry algorithms/options are unchanged; the experimental ocean correction remains off.
- [x] Preview and apply `scripts/Move-GeodataStorage.ps1` with the complete audit report. Same-volume directory moves and repository junctions succeed; source backups remain until qualification passes. Shared aliases `Overture` and `RBT/auxiliary` are created without changing the raw source collection.
- [x] Verify old/new path identity, four large archives through read-only SQLite metadata, all historical diagnostic artifacts through their old paths, all 512 raw building objects through the actual Java registration consumer, canonical Java report writing and parallel native rendering.
- [x] Run all 231 Java / 119 Python / 45 Node tests after relocation, plus the real six-native-worker regional generation and complete source/native/payload comparison. Generation is 36.047s / 2,501,013,504 peak committed bytes under 16 GiB. This is a preservation control, not a storage speedup claim.
- [x] Reclaim only the three specifically byte-audited duplicates using `scripts/Reclaim-GeodataDuplicates.ps1` after successful qualification. The 375,398,744,353 logical duplicate bytes become hard links, including the retained migration names. Allocated free-space gain is 375,398,744,064 bytes. No recursive deletion occurs, and the retained names are explicitly not independent backups.

## Completed receipts and current profile

[Checked-in evidence](evidence/geodata-storage-20261025.json) indexes the terminal audit, migration, conservation, tests and duplicate-reclamation reports. Local journal: `D:\geodata\migrations\bst-rbt-planetiler-20261024T234011Z\migration.json`; post-move file proof is `verification.json` beside it, and duplicate disposition is `deduplication.json`. The preflight snapshot is `D:\geodata\migrations\bst-rbt-planetiler-preflight-20261025.json`. Executed migration/audit sources are retained in the journal's `executed-sources` directory; this source snapshot was captured after execution and before later maintained-script hardening.

Current qualification: `test-output/geodata-storage-qualification-v1/verification.json`. Regional proof: `test-output/geodata-storage-regional-v1/native/verification.json` and `comparison.json`. Keep the failed first Java launcher (missing GIS DLL search path) and Python run (two country checks rejected canonical external data paths). Corrected launch environment and country containment handling pass the complete suites; checks were not skipped or weakened.

For current managed parallel builds use the **explicit-mode v21 profile** from [graph-key operations](graph-key-mode-operations.md), defaulting to `--jts-graph-keys=legacy`. Its regional/native conservation is complete. The v17 artifact remains the historical storage qualification; updated managed controllers require the explicit graph-mode capability. Stable `target/` and older profile JARs remain unchanged. Direct launches can select the qualified artifact explicitly:

```powershell
$env:RBT_PROFILE_ARTIFACT = (Resolve-Path 'test-output/parallel-stages-development-v21-graph-mode/profile.jar').Path
```

Managed parallel producers still require staging that exact JAR as `frozen-profile.jar` in a fresh work directory. Profile-bound dam/source contexts must match the selected profile as before. Do not assume every old frozen native entry point supports newly canonicalized paths; old JARs remain historical reproducer artifacts. Current controls prove the maintained profile works with both the repository aliases and physical storage paths.

Read-only source audit, before any move:

```powershell
.tools/geo/python.exe scripts/run-windows-large-job.py --memory-mib 4096 --seconds 2400 --receipt test-output/geodata-storage-audit-NEW.resource.json -- .tools/geo/python.exe scripts/audit-geodata-storage.py --output-directory test-output/geodata-storage-audit-NEW --threads 3
```

Preview the exact migration; add `-Apply` only for the inspected, complete audit:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/Move-GeodataStorage.ps1 -Audit test-output/geodata-storage-audit-NEW/verification.json
```

The move script journals each directory/file operation outside the moved roots. On failure, inspect that journal and actual link targets before recovery; do not blindly rerun against a partially completed layout. It never removes source backups. Old full-file and tile/source signatures remain historical records and are not rewritten to hide relocation. Existing receipts remain readable; tools with literal canonical-path cache identities may require a fresh explicitly qualified run or a separately audited namespace transition. A changed cache identity must fail visibly, rather than bypassing content/signature checks.

Historical generated diagnostic scripts can embed repository-layout assumptions in `__file__.resolve()` or signed paths. Preserve them as evidence. For a new execution, use the maintained tool in `scripts/` with fresh paths and explicit source/profile bindings; do not edit archived scripts/manifests in place. The old shared-Java/building migration tools are narrow one-time transitions, not general storage migration tools.

Existing signed producers/controllers and frozen profile JARs are retained. New conversions use the junction-aware profile. Source attribution, the 59-layer contract, terrain optionality, resource limits and planet admission gates are unchanged.
