# Prepare sources for an all-layer render

Initialize an isolated context with the standalone JAR. Keep the distribution with its native libraries and resources, and install Osmium for PBF verification, extraction and dam-target preparation. Use one context for acquisition receipts and prepared readers, a separate source store, and a fresh render work directory. The commands below use PowerShell and Java 25. [Workspace setup](build-with-your-own-sources.md#set-up-a-workspace)

Use a package with native GIS and geometry support. On Windows, complete the Visual C++ prerequisite and set `RBT_WINDOWS_GIS_ROOT` if you chose the external GIS package. On Linux x64, follow the native package setup, including the pinned Spatial cache when using external Spatial. Each preparation command binds the package's verified runtime at launch. [Windows setup](java-standalone-runtime.md#windows-package-with-caller-installed-gis) · [Linux setup](linux-wsl-smoke-test.md#native-gis-and-geometry-package)

```powershell
java -jar $jar init --directory $ctx
```

Check the native runtime with `java -jar $jar doctor --working-directory="$ctx"` on Windows. On Linux, run `doctor` inside the bounded cgroup described in the native setup. [Linux runtime check](linux-wsl-smoke-test.md#native-gis-and-geometry-package)

Set `$requests` to an existing directory for request and result JSON files. Use the linked examples with your platform's absolute paths and your own source budgets. Existing complete sources can be reused with their original edition, coverage and verified receipts. [Offline reuse](reuse-and-share-sources.md)

## 1. Verify the OSM input

Use `acquire osm` to discover and sync a pinned snapshot, or supply a local PBF. Run `import-osm` with `scope: "planet"` and the publisher URL and checksum for a planet. Use `scope: "regional"` for a country PBF. Select `checkReferences: "all"` for the country input when checking every relation reference. If that check fails, use `extract-osm` against a verified larger parent that contains the missing references. Give it a buffered bounding box or a polygon and use the resulting extracted PBF. In either case, pass the completed receipt as `osmReceipt` in the render request. Keep the import receipt at its default `<PBF>.source.json` when the PBF will also feed dam-target preparation. [OSM requests and extraction](osm-inputs.md)

```powershell
java -jar $jar import-osm --request "$requests/osm-import.json"
# Run when a reference-complete country extract is needed.
java -jar $jar extract-osm --request "$requests/osm-extract.json"
```

## 2. Acquire static inputs and build the base adapters

In `acquire static`, set `only` to the required IDs below. Set `localSourceRoot` to `$ctx/vendor/rbt-schema` for the vendored centerlines. The other inputs come from the context catalog or a verified existing store. The acquisition writes `static-sources.json` under the requested `cohort` directory. [Static acquisition and request examples](build-with-your-own-sources.md#acquire-and-prepare-static-inputs)

| Used by | Required static source IDs |
| --- | --- |
| General cartography and ocean and ice outlines | `natural_earth_10m`, `ne_physical_centerlines`, `osm_ocean`, `osm_icesheet` |
| Administration | `dos_lsib`, `fieldmaps_adm0_lines`, `fieldmaps_adm0_points`, `fieldmaps_adm0_polygons`, `fieldmaps_adm1_lines`, `fieldmaps_adm1_points`, `fieldmaps_adm2_lines`, `fieldmaps_adm2_points` |
| Hydrographic names, airports and military installations | `usgs_domestic_names`, `ourairports_airports`, `ourairports_runways`, `disdi` |

For GEBCO depth bands, install a qualified GEBCO artifact and leave `ne_bathymetry` out of `only`. The separate `natural_earth_10m` vector package is still used for other layers and supplies the overview ocean mask when regenerating GEBCO. Add `ne_bathymetry` only to build the Natural Earth depth bands. [Qualified GEBCO artifact and masks](gebco-bathymetry.md)

Run `prepare-sources` for each acquired ID, using the exact ID as the request's `only` value and the static cohort file as `cohort`. This writes `$ctx/test-data/prepared/auxiliary/<id>/prepared.json`. Next run `prepare-adapters` with `sources: ["natural_earth_10m", "ne_physical_centerlines", "disdi"]`. It prepares `test-data/prepared/adapters/<adapter>/selected.gpkg` and `selected.source.json` in the context. The DISDI adapter directory is `disdi-raw-linear-v1`; pass both its files as `auxiliary.disdiPath` and `auxiliary.disdiManifest`. The Natural Earth adapters, ocean and ice shapefiles, and airport readers are picked up from their context paths. [Raw readers and spatial indexes](java-source-acquisition.md#raw-preparation-and-vector-adapters)

```powershell
java -jar $jar acquire static --request "$requests/static.json" --result "$requests/static-result.json"
java -jar $jar prepare-sources --working-directory="$ctx" --request "$requests/raw-selected-id.json"
java -jar $jar prepare-adapters --working-directory="$ctx" --request "$requests/adapters.json"
```

## 3. Prepare administration, hydrography and the places index

Run `acquire nga` once for each family `administrative_regions`, `hydrographic` and `populated_places`, using the context's `config/nga-rest-sources.json`. Use `$ctx/test-data/auxiliary/nga-rest/<scope>/<family>` as each output so its `records.source.json` lands at the reader's default location. Planet inputs and the administrative input for either scope use `global`. A country can use regional hydrographic and populated-place snapshots. Use the same region ID for acquisition, preparation and `auxiliary.region`. The populated-place request bounds must cover the render bounds plus a 0.5° matching margin. The JAR can materialize a verified cache into a fresh output on another filesystem. Use the output directory and its receipt for subsequent preparation. [NGA request fields](java-source-acquisition.md#nga) · [NGA offline reuse](reuse-and-share-sources.md#nga-geonames-rest-snapshots)

```powershell
java -jar $jar acquire nga --request "$requests/nga-selected-family.json" --result "$requests/nga-result.json"
java -jar $jar prepare-admin --working-directory="$ctx" --context $ctx
java -jar $jar prepare-hydrographic --working-directory="$ctx" --context $ctx
java -jar $jar prepare-places --working-directory="$ctx" `
  "$ctx/test-data/auxiliary/nga-rest/global/populated_places/records.source.json" `
  "$ctx/test-data/prepared/indexes/nga-places-global.sqlite"
```

`prepare-admin` writes `test-data/prepared/adapters/admin/admin.source.json` and six GeoParquets. For regional hydrography, add `--region $region` to `prepare-hydrographic`; it writes `test-data/prepared/regions/<region>/hydrographic-label/labels.parquet` and `labels.source.json`. With global inputs these go to `test-data/prepared/adapters/hydrographic-label`. For an alternate location, set `auxiliary.adminPath` to the admin directory or `auxiliary.hydrographicPath` to `labels.parquet`. Planet renders use the global places index above. To use a nondefault receipt or index, set `auxiliary.ngaPlacesManifest` or `auxiliary.ngaPlacesIndex` to the matching file. Keep the default strict outage policy when building the complete layer contract. [Outage behavior](render-workflow.md#nga-outages)

## 4. Prepare Overture buildings and the ABT auxiliary receipt

For official global inputs, run `acquire overture` with `operation: "check"` for both `buildings/building` and `base/land_cover`, then with `operation: "sync"` using its frozen plan. Install the discovery's generated `catalog.json` as `$ctx/config/auxiliary-sources.json` before binding the building inventory. Retain the original catalog, sync receipt and source sidecars. Run `prepare-building-inputs` with `scope: "global"` and `processingBounds: [-180, -90, 180, 90]` for a planet. Add `plan` and `syncReceipt` with the saved discovery plan and producer sync receipt to inherit the verified shard digests. Run `prepare-landcover` with the saved discovery plan and sync receipt to produce a fresh FlatGeobuf and adjacent receipt. [Official acquisition and building manifest requests](build-with-your-own-sources.md#acquire-or-reuse-overture)

```powershell
java -jar $jar acquire overture --request "$requests/overture-check.json" --result "$requests/overture-plan-result.json"
java -jar $jar acquire overture --request "$requests/overture-sync.json" --result "$requests/overture-sync-result.json"
java -jar $jar prepare-building-inputs --working-directory="$ctx" --request "$requests/building-inputs.json"
java -jar $jar prepare-landcover --working-directory="$ctx" --request "$requests/landcover.json"
```

For a country, an alternative is to supply verified regional GeoParquet files from a known release. Use `import-overture-buildings --request` for the building manifest and `import-overture-landcover --request` for the FlatGeobuf and receipt. Select whole features that intersect the processing area and include a margin around the output bounds. Both imports record the caller's coverage claim. Set `auxiliary.buildingsManifest` to the output of the building command you used. This key is required for a planet; a country with a prepared building GeoParquet and a matching coverage receipt can use `auxiliary.buildingsPath` instead. [Regional Overture import requests](build-with-your-own-sources.md#use-regional-overture-geoparquet)

Set `$landcoverFgb` to the prepared FlatGeobuf and run `prepare-auxiliary`. For a GEBCO render this prepares the built-up and small land-cover polygons from Overture. Install the qualified GEBCO selector at its default context path or set `auxiliary.bathymetrySelection` in the render request. If you want Natural Earth depth bands, prepare `ne_bathymetry` from step 2 and use `--bathymetry-source natural-earth` here. A regional ABT receipt must cover the country render bounds. Planet land-cover layers also need the original pinned `prepare-landcover` receipt from the official global Overture selection. Keep that receipt with the ABT output inventory. The default destination is `$ctx/test-data/prepared/adapters/abt220/prepared.json`. For another destination, supply `auxiliary.abt220AuxiliaryManifest` in the render request. [ABT preparation and resource settings](build-with-your-own-sources.md#prepare-overture-land-cover-and-the-abt-auxiliary-receipt) · [GEBCO qualification](gebco-bathymetry.md)

```powershell
java -jar $jar prepare-auxiliary --working-directory="$ctx" --context $ctx `
  --extract $landcoverFgb --bathymetry-source gebco `
  --request-output "$requests/abt-auxiliary.json"
```

To retry, run `prepare-auxiliary --request <file>` with the same context and qualified runtime.

## 5. Prepare the dam context and preview the render

Planet renders need the dam dependency index. Run `prepare-dam-targets` with `context`, the exact render PBF as `input`, plus `osmium`, `output` and `workDirectory`. Choose disjoint target output and scratch paths under the context. Keep the target PBF and its adjacent receipts so `prepare-dams` can reuse them for the same verified parent. Supply the verified planet import receipt as `$osmReceipt` to `prepare-dams` so it can bind the parent checksum without hashing the entire PBF again.

Use the same packaged distribution, OSM PBF, mappings and tag mode for preparation and rendering. Public `prepare-dams` and `render` default to `upstream`. To replay the historical mode, pass `--tag-compatibility=reference-2026-09` to `prepare-dams` and set `"tagCompatibility": "reference-2026-09"` in the render request. The direct Java `PrepareDamContext` entrypoint uses the historical default, like direct `build`. Prepare a new SQLite index when the producer artifacts or tag mode change. For country renders the index is optional. Set `auxiliary.damContext` to the completed SQLite file and keep its adjacent `.source.json`. [Dam target requests and budgets](java-source-acquisition.md#reader-indexes-and-dam-targets)

```powershell
java -jar $jar prepare-dam-targets --working-directory="$ctx" --request "$requests/dam-targets.json"
java -jar $jar prepare-dams --working-directory="$ctx" --osm-path="$pbf" --osm-receipt="$osmReceipt" --target-input="$targets" `
  --tag-compatibility=upstream --output="$ctx/test-data/prepared/indexes/dams.sqlite" --work-directory="$ctx/test-output/dam-work"
```

Set the input paths in the [planet or country render request](render-workflow.md), and omit `layers` to select the full contract. Submit the request with `planOnly: true` to inspect the selected inputs and storage budget. Remove the flag to execute the render.
