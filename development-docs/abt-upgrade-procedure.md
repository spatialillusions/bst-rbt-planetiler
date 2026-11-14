# Updating this producer to a new ABT release

This is the maintained procedure for reviewing an ABT release, porting its changes into Planetiler and comparing the resulting maps against upstream ABT in WSL. Record each adoption in this repository so the next upgrade starts from a known accepted baseline.

## Upstream resources and local ownership

| Resource | Location and local record |
| --- | --- |
| ABT releases, source and history | [ABT releases](https://github.com/ReleasableBasemapTiles/abt/releases) and [ABT source](https://github.com/ReleasableBasemapTiles/abt). Record the resolved release commit. |
| Upstream schema, imports, cartographic SQL, exports and tile metadata | `rbt-schema/` at the selected ABT commit. Local schema snapshot is `vendor/rbt-schema/`, with original paths and hashes in `vendor/rbt-schema-provenance.json`. |
| Public styles and sprites | [RBT-Public current styles](https://github.com/ReleasableBasemapTiles/RBT-Public/tree/main/current-release/styles). Record the selected repository commit, style data-version compatibility and asset hashes. |
| Planetiler SDK and geometry dependencies | `vendor/planetiler-provenance.json`, `vendor/imposm-provenance.json`, `vendor/wagyu-provenance.json` and `config/toolchain-lock.json` |
| Local layer and source contracts | `config/layer-contract.json`, `config/auxiliary-sources.json`, `config/source-credits.json` and `development-docs/layer-porting-register.md` |
| Installed software and setup | [Dependency guide](dependencies.md), the repository's setup scripts and generated `dist/native/` configuration |
| Compiled producer | This repository's `dist/`, with its artifact checksum and source metadata |

ABT release version, schema version and style release version have independent identities. Record each explicitly. For the 2.2.0 migration the ABT commit is `9f1f2a3e90176be19f5b8acc398a1123bb140654` and the schema version is 2.1.0.

## Establish the baseline before updating files

1. Read the last accepted output's provenance and adoption record. Capture its ABT commit, schema, style commit, source snapshots, producer revision and binary, installed software and supported deviations.
2. Read the current vendored provenance and working-tree status. During an unfinished upgrade these can describe a candidate newer than the last accepted map. Record both identities when they differ.
3. Resolve the new release tag to a full commit and save the release notes, changed-file inventory and commit history. Record any local upstream patches and the commits they replace.
4. Preserve the accepted output and compact recovery metadata. Keep a source snapshot or curated commits for unique unfinished changes. Use an existing suitable checkout where possible and protect code used by running jobs.

The main review range starts at the upstream commit actually implemented in the producer. Also review the previous-release-to-new-release range to explain the published release chronology. A change backported locally can already be implemented even when it appears in the release comparison.

## Review commits and complete file changes

Use a pinned upstream checkout or mirror. Fetching tags supports the review while retaining the selected checkout revision. These WSL Bash commands illustrate the historical 2.2.0 review. Substitute the recorded old commit, target tag, checkout and owned review directory for each future release.

```bash
abt_checkout="$HOME/rbt-oracle/runtime/abt-7117cab284c90e975eacc3908c583587b3024748"
review=/mnt/d/geodata/Temp/bst-rbt-planetiler/abt-upgrade-review
old_sha=7117cab284c90e975eacc3908c583587b3024748
target_tag=v2.2.0
mkdir -p "$review"
git -C "$abt_checkout" fetch origin --tags
new_sha=$(git -C "$abt_checkout" rev-parse "$target_tag^{commit}")
printf '%s\n' "$old_sha" "$new_sha" > "$review/upstream-commits.txt"
git -C "$abt_checkout" log --reverse --format=fuller "$old_sha..$new_sha" > "$review/commits.txt"
git -C "$abt_checkout" diff --find-renames --name-status "$old_sha" "$new_sha" > "$review/changed-files.txt"
git -C "$abt_checkout" diff --find-renames --stat "$old_sha" "$new_sha" > "$review/diff-stat.txt"
git -C "$abt_checkout" diff --find-renames "$old_sha" "$new_sha" > "$review/changes.patch"
git -C "$abt_checkout" log -p "$old_sha..$new_sha" -- rbt-schema > "$review/schema-history.patch"
```

Inspect changes in imports, filters, SQL, export settings, layer metadata, scripts, build/configuration files, style resources, notices and source URLs. Follow renamed files and transitive helpers. The release notes provide context for the code review. Read intermediate commits when the final diff hides a corrected rule or an intentional revert.

## Map each upstream change to this implementation

Maintain a per-release change matrix with one row per meaningful change. Include these columns.

| Upstream evidence | Behavior and affected data | Local implementation | Verification | Disposition |
| --- | --- | --- | --- | --- |
| Commit and file/line or expression | Layer, geometry type, attributes/types/nulls, tags, precedence, zooms, ordering and source requirements | Java/Python/config/style path and method or rule | Focused fixture, matched upstream SQL/export case and visual case where applicable | Implemented, already present, explicitly deferred, or explained as inapplicable |

Use the current `RbtMain` entrypoint and its reachable profile/source/native helpers as the implementation map. Trace each changed import and export through its local source preparation, layer owner, rendering and archive merge. Check source selection, feature identifiers, lifecycle precedence, defaults, sorting, clipping buffers, simplification, precision, area calculations, hole handling and scale-dependent behavior.

Map deployment-specific upstream changes to their actual effect here. A PostgreSQL import maintenance fix can affect only the WSL reference build, while its resulting schema or geometry semantics can affect both implementations. Preserve upstream feature-ID rules where ABT uses them. Production recovery for other source objects should follow generic structural rules, with representative IDs retained as regression fixtures.

For every added source, document its provider, product/type, release discovery, download method, license, schema and preparation requirements. Wire optional acquisition and complete-readiness checks before generation. Reuse verified current raw downloads and remove superseded raw versions after successful replacement and active-consumer closure.

The 2.2.0 review identified additional Overture `base/land_cover` and Natural Earth bathymetry inputs. Overture buildings alone do not cover that input. Preserve the exact upstream extraction expressions and fields needed for low-zoom land cover and detailed urban processing.

## Implement and build the candidate

- Update the schema snapshot/provenance, layer contract and family ownership together. Port changed rules through the normal producer entrypoint and maintained preparation helpers.
- Update source acquisition/preparation and source credits with the same release contract. Append additional credits to the existing base attribution in metadata and styles.
- Select compatible RBT-Public styles, then record fonts, glyph ranges, sprites and their licenses. Apply our contour, terrain, peak and sea-ice additions reproducibly.
- Run focused tests for changed behavior and existing representative parser/native cases. Compile with installed Java, Python and Node through this repository's documented build/setup commands. Publish a source-identified candidate under this repository's `dist/`.
- Keep the existing accepted artifact and its source record available during qualification. Source integration, a passing unit suite, and matching rendered output are separate recorded milestones.

## Generate the upstream reference in WSL

### Reuse the existing infrastructure

The Ubuntu WSL2 environment already contains earlier reference infrastructure under `/home/blackmoon/rbt-oracle`. Its private `bin/imposm`, PostgreSQL/PostGIS, GDAL/OGR, upstream source snapshots and export runtime support small reference builds. Previous runs include `lc-stockholm-regional-one-v1` and `lc-stockholm-regional-two-v1`.

Preserve and reuse these repository tools with new release-specific manifests.

- `scripts/stage-abt-oracle.py` stages and verifies shared inputs.
- `scripts/wsl/run-imposm-oracle.py` drives original Imposm import, selected cartographic SQL and exports.
- `scripts/wsl/run-military-oracle.py` and `run-hydrographic-oracle.py` cover their selected upstream families.
- `scripts/wsl/export-landcover-oracle.py`, `export-military-oracle.py` and `export-hydrographic-oracle.py` execute upstream export paths.
- `scripts/wsl/build-imposm-oracle.sh`, `build-export-oracle.sh`, `scripts/lib/oracle_resources.py` and the relevant oracle configuration files define software/resource setup.

Inspect each runner's `--help`, manifest and actual source before invoking it for a new release. Existing manifests can still pin the earlier ABT commit. Record import-only, selected-layer, exported-tile and complete-regional runs according to what actually executed.

### Prepare a release-specific bounded run

1. Stage the new pinned ABT source and its required schema/import/export tools in a reusable software namespace. Keep earlier accepted source identities available.
2. Record the same OSM parent snapshot and bounded extract for both implementations. Preserve complete relation references, a sufficient processing buffer and an interior comparison extent. Retain whole intersecting source features where upstream processing needs their original extent.
3. Bind the same Overture release, auxiliary datasets, prepared-source semantics and extraction expressions. Record source dates and licenses. Include contextual features required by clustering, holes and cumulative operations.
4. Define case IDs, AOI/buffer, expected layer coverage, zooms, input limits, CPU, memory, disk, time and cleanup ownership. Use the shared heavy-job ownership mechanism and the finite WSL process/cgroup controls. Run performance-sensitive cases sequentially while the machine is otherwise idle.
5. Use `D:/geodata/Temp/<producer>/<run-id>` for disposable data. The maintained `prepare-workspace.py` helper provides a narrow metadata-enabled DrvFS mount and verifies PostgreSQL permissions, fsync, rename and free space. `run-abt220-reference.py` and `run-reference-unit.py` execute the current complete reference through that mount. Earlier specialized oracle runners retain their historical filesystem contracts. Reusable installed software stays outside disposable scratch.
6. Run the actual upstream import, cartographic SQL and export for the changed layers. Add new import/export adapters when existing selected-family runners lack coverage. Capture command lines, exit status, stage timings, source/tool versions and checksums, supported scope, failures and database shutdown.
7. Generate this producer's output from the identical comparison inputs. Keep candidate and reference archives and useful small intermediate diagnostics until the comparison closes.

The existing staged-input CLI can be inspected with these commands from Windows PowerShell.

```powershell
python scripts/stage-abt-oracle.py --help
wsl -d Ubuntu -- python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-imposm-oracle.py --help
```

The historical `--cartographic-sql` choices cover selected families. The maintained complete runner now covers all 36 ABT 2.2 cartographic SQL scripts and 63 exports, including the original Overture building pipeline. Use its release-pinned plan and the [matched WSL guide](wsl-abt-comparison.md). A future release can require additional source/model adaptations. Record the exact commands and executed coverage in its adoption evidence.

## Compare source semantics and rendered maps

Use Stockholm and Washington plus targeted examples for every changed behavior. For the 2.2.0 migration these include land-cover classes and zoom transitions, dense urban clusters across processing boundaries, agriculture/tropical cover, bathymetry bands, intermittent water, capitals, barriers, roads/rail and lifecycle features. Include high latitudes and dateline/boundary cases when the changed operations depend on them.

For each visual pair bind the same style commit, source-to-style mapping, camera, viewport, pixel ratio, zoom, fonts/glyphs, sprites, renderer build and layer visibility. Use BROWN, DARK, GRAY, LIGHT and TOPO where affected. Render representative zooms around rule transitions and inspect label placement, missing/extra features, classification, color/order, boundaries, holes and seams.

Retain paired images and compact difference summaries. Use feature properties, normalized geometry, coverage and topology to explain meaningful differences. Ring ordering, archive layout, compression and renderer rasterization can change bytes or pixels while preserving the intended map. Record observed differences and their disposition, including a concrete defect and fix where required. Test a corrected rule with its reproducer and regenerate only affected bounded cases.

Verify that the renderer works with installed Node before scheduling the reference run. The 14 November 2026 checkpoint found an older native MapLibre package missing its Node24 ABI137 addon. The matching official ABI137 addon is now installed and qualified through actual MVT/glyph/sprite controls. Use the [matched renderer guide](renderer-comparison.md) to reproduce setup and render paired archives. Schema/style parsing tests and genuine rendered upstream comparisons have their own evidence.

## Accept the upgrade and retain its record

Before promoting the candidate, close the change matrix, required source readiness, changed-behavior tests and bounded upstream/visual comparisons. Resolve meaningful regressions or record an explicit compatibility decision. Prepare the global RBT-only plan with current software/source pins, resource budgets, recovery behavior and useful performance logs. Global execution follows the user's explicit approval. Retain verified graph and contours according to the selected run plan.

Routine packaging finishes after custom ZIP publication and basic structure checks. Extensive archive readback, automatic extraction and consumer suites are explicit deep qualification options. Invoke consumer checks when their integration changes or they diagnose an actual problem.

Keep the following compact per-release record in this producer's maintained documentation/evidence and accepted output provenance.

- Previous accepted and new ABT commits/tags, schema versions, style commits and the review range.
- Commit/file inventory, semantic change matrix, local code/tests and explicit dispositions.
- Raw source catalog changes, exact snapshots, licenses and appended attribution.
- Producer source revision, distribution checksum and installed/native software identities.
- Exact WSL/candidate commands, manifests, matched inputs, actual executed scope and timings.
- Semantic reports, representative paired renders, meaningful differences and acceptance decisions.
- Regional/global output identities, recovery instructions and any deferred work.

Archive unique superseded code and useful compact failure evidence outside the checkout. Remove closed disposable databases, extracts, duplicate archives, caches and test output after the evidence is retained. Update this procedure and the layer/dependency records whenever a source locator, tool interface or verification method changes.

## Current 2.2.0 checkpoint

The 63-layer source contract and installed-runtime changes passed bounded implementation/native checks. The completed Stockholm and Washington upstream/native qualification passed 30 main paired views, eight targeted pairs and six centre-tile schema checks. Reference transport controls preserve original FGB null-property and unset-ID semantics. The retained review explains equal-priority NGA name ties and subpixel tiling differences. The global processing workflow remains held for explicit user approval. [Qualification evidence](evidence/abt220-migration-qualification-20261115.json)
