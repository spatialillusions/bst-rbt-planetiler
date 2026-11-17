# Planetiler RBT

This producer implements ABT 2.2.0 schema 2.1.0 with 63 vector layers. The qualified source includes generic multipolygon recovery, regional building selection before preprocessing, land-cover overview layers from zoom 0, buildings from zoom 11, and the release-pinned bathymetry and Overture land-cover adapters.

## Build and install

Java entrypoints for NGA snapshots, administrative layers, hydrographic labels and Overture land-cover extraction are described in [Java source preparation](development-docs/java-source-preparation.md).

Use installed Java 25, Python 3.13, Node 24 and Maven. Install the Python GIS dependencies through `scripts/Initialize-Geo.ps1`, then build with `scripts/Build.ps1`. The GIS setup writes the qualified native configuration and official matching geodesic header under `dist/native`.

```powershell
./scripts/Initialize-Toolchain.ps1
./scripts/Initialize-Geo.ps1
./scripts/Build.ps1
```

The build publishes `dist/planetiler-rbt.jar` and its source/checksum manifest. Consumers should pin the published artifact. The immutable ABT qualification variants and the accepted legacy-59 binary are retained under `dist/abt-2.2.0` and `dist/baselines`.

The main class is `org.releasablebasemaptiles.rbt.RbtMain`. Explicit `--geometry-python` or `RBT_PYTHON` selects an interpreter. `rbt.geodesic_config` or `RBT_GEODESIC_CONFIG` selects a qualified native configuration when reproducing a historical runtime.

## Source preparation and orchestration

Raw OSM belongs under `D:/geodata/OpenStreetMap`, Overture under `D:/geodata/Overture`, and static auxiliary/reference inputs under `D:/geodata/Planetiler/inputs`. Each fresh run materializes its software and raw-reference context under `D:/geodata/Temp`. The mapbundle pipeline admits the source-reader stages, four RBT families, resource budgets and producer-process closure before packaging the resulting archive.

`regional-rbt-v2.py` and `lib/regional_rbt_recipe_v1.py` implement the current four-family recipe. Regional GeoJSON selection reaches building filtering before area/index/tiling work. Global refreshes rebuild RBT while allowing explicitly qualified graph and contour reuse.

Seasonal sea-ice science is maintained in the sibling `bst-sea-ice` repository. The small compatibility redirects and the style adapter chain remain available here. Contour generation belongs to `bst-rbt-vectorvector`.

## Qualification and history

The bounded Stockholm and Washington comparison against upstream ABT 2.2.0 passed with 30 matched main views and eight targeted pairs. Six centre-tile schema checks and the grain-storage, airport, bathymetry and military cases passed. The review records equal-priority NGA name ties and subpixel tiling differences. [Comparison evidence](development-docs/evidence/abt220-migration-qualification-20261115.json)

Global RBT processing, including derived inputs and buildings, awaits explicit user approval.

Current release contracts and family ownership are listed in the [layer register](development-docs/layer-porting-register.md). Setup details are in [dependencies](development-docs/dependencies.md). Historical experiment source, obsolete controllers and chronological records are archived under `D:/geodata/Planetiler/history/abt220-source-integration-20261114`.

Generated processing data belongs under `D:/geodata/Temp`. Publish reusable output under `D:/geodata/RBT-BattleStaffTools`. Cleanup requirements are recorded in [AGENTS.md](AGENTS.md).

- [ABT release review, implementation mapping and WSL verification](development-docs/abt-upgrade-procedure.md)
