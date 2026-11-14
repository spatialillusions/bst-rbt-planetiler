# Running matched ABT comparisons in WSL

Use `abt-upgrade-procedure.md` for the release investigation and change mapping. This document covers the installed WSL adapter and matched-input preparation. Use the installed Windows Python, Node.js and Java. Each producer keeps its compiled output under its own `dist/`.

## Matched inputs

Run `scripts/prepare-matched-inputs.py plan SPEC` to inspect a `bst.abt220.neutral-input-plan/v1` specification, then `run SPEC --execute` to prepare it. `--resume` reuses completed commands within the same frozen input plan. The parent planet receipt must identify the verified canonical PBF under `D:/geodata/OpenStreetMap`. Overture files come from the completed acquisition receipts under `D:/geodata/Overture`.

The helper batches the regional Osmium extraction, completes referenced OSM objects, and checks references. Both implementations consume the resulting complete regional PBF. Building selections preserve whole footprints and nested source attributes. Land cover uses the upstream predicate and one union selection across the regions, preserving each original source row once. Both implementations consume the same selected land-cover file.

The caller owns the shared heavy-job lock and validates acquisition receipts before launching. The helper checks source file identities and sizes, limits elapsed time and output allocation, and preserves failed outputs for recovery. Run it through the pipeline's existing managed process launcher to bound the Windows process tree's memory. A completed stage writes each region's `matched-inputs.json` and the shared `result.json`.

Keep the workspace under `D:/geodata/Temp/bst-rbt-planetiler/<run-id>`. Keep the raw sources and compact accepted evidence outside Temp. A normal rerun must recreate missing intermediates.

## Installed WSL tools

The Ubuntu distribution needs PostGIS, PostgreSQL, OGR, Imposm, Tippecanoe, tile-join and the upstream ABT Python requirements. The late reference-plan builder records the exact installed tool hashes.

Install the pinned DuckDB CLI and signed spatial/httpfs extensions with the maintained helper. It downloads official assets over HTTPS, verifies the release CLI digest and uses DuckDB's normal extension signature verification.

```powershell
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/install-reference-tools.py --download-directory /mnt/d/geodata/Temp/runtime-install-20261114/duckdb-linux
```

The current CLI is installed under `/home/blackmoon/.local/share/bst-reference-tools/duckdb/1.5.6`. This is a reference tool installation. Windows producers use their installed native tools.

## D-drive PostgreSQL workspace

The normal `/mnt/d` mount lacks the Unix metadata needed by PostgreSQL. Provision a narrow metadata-enabled DrvFS mount for the owned run directory. Run the mount helper as WSL root, then run PostgreSQL and the reference worker as the ordinary WSL user.

```powershell
wsl -d Ubuntu --user root --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/prepare-workspace.py mount --windows-root D:/geodata/Temp/bst-rbt-planetiler/REFERENCE-RUN --run-id REFERENCE-RUN --uid 1000
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/prepare-workspace.py preflight --windows-root D:/geodata/Temp/bst-rbt-planetiler/REFERENCE-RUN --run-id REFERENCE-RUN --uid 1000
```

The mount appears at `/mnt/bst-abt220/REFERENCE-RUN`. The helper checks the exact source directory, metadata, mode 0700, fsync, rename and free space. The database uses loopback TCP and an empty Unix socket directory. Export `PGHOST=127.0.0.1` and the selected `PGPORT` in the server environment so upstream dblink SQL reaches this private cluster.

WSL can shut down when idle and discard the mount. Recreate the mount immediately before the attached reference invocation. The standalone Windows queue must retain ownership of that invocation while it runs.

## Reference execution

The mapbundle pipeline's `tools/pipeline/abt220_reference.py` late-binds a matched-input manifest, canonical auxiliary-source receipts, installed tools and the pristine upstream checkout into a `bst.abt220.reference-plan/v1` plan. Keep the pristine ABT checkout at the recorded release commit. The reference runner uses the upstream import definitions, processing SQL and export SQL.

Launch the maintained wrapper as the ordinary WSL user, passing paths visible through the narrow mount.

```bash
python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-reference-unit.py --plan PLAN.json --output /mnt/bst-abt220/REFERENCE-RUN/supervision --execute
```

The wrapper creates a user-systemd service with a 12 GiB memory limit, zero swap, two CPU cores of quota, 256 tasks and a four-hour deadline. The service checks the actual kernel cgroup values and captures CPU, memory peak and memory events before systemd releases the completed unit. Its whole process group is stopped on failure or timeout. The reference runner stops its private database during closure. Use `--resume` with the saved supervision directory to reconnect to the same invocation.

After terminal closure, unmount the run namespace with `prepare-workspace.py unmount` using the same mount arguments. Retain the source pins, terminal result, resource observations and diagnosed comparison differences. Retire the temporary database and derived archives after the comparison is resolved.

## Rendering and readiness evidence

See `renderer-comparison.md` for Node 24 addon installation, comparison-spec fields, local glyph/sprite handling and paired-image outputs. Both outputs use the same renderer, style, assets and camera. A 512-pixel zoom-8 view spans approximately 2.8125 degrees longitude. Buffer the input bounds enough to cover the view and relevant source context.

The adapter qualification passed a real private PostGIS create/query/stop cycle on the D-drive mount, actual kernel resource-limit checks and descendant cleanup. The renderer passed identical-image, changed-feature, read-budget and missing-glyph controls, plus all five style themes. Synthetic matched-input qualification checked whole geometry, nested attributes, union multiplicity and recovery.

The completed Stockholm and Washington upstream/native builds passed 30 main paired renders, eight targeted pairs and six centre-tile schema checks. The reference transport preserves original FGB null-property and unset-ID semantics. The review records three equal-priority NGA name ties and subpixel tiling differences. Both private PostgreSQL databases and kernel cgroups closed successfully. Qualified regional baselines and paired figures are published under `D:/geodata/Planetiler/history/abt220-comparison-20261114-v1`. [Qualification evidence](evidence/abt220-migration-qualification-20261115.json)
