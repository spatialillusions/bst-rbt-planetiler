# Planetiler RBT

Build Releasable Basemap Tiles from OpenStreetMap, Overture Maps, and other open data. The producer implements the ABT 2.2.0 schema with 63 vector layers.

The full standalone bundle targets Windows x64. Install Java 25 and keep `planetiler-rbt.jar` with its accompanying folders. Install Osmium for the PBF verification and extraction commands. The Linux x64 and arm64 regional packages use the same JAR entrypoint. Optional pinned Linux x64 native assets enable GIS source preparation and geometry workers. [Windows runtime and prerequisites](development-docs/java-standalone-runtime.md) · [Linux packages and verification](development-docs/linux-wsl-smoke-test.md)

Managed builds use Windows x64 or a qualified Linux environment. The full-planet qualification covers Windows x64.

The qualified Windows x64 single-file JAR is built from `032a091`. It carries the pinned runtime and extracts it to a verified cache on first launch. The commands below also accept the inner `planetiler-rbt.jar` from its standalone directory. [Qualified Windows checksums](development-docs/publication-readiness.md#qualified-windows-single-file-jar) · [Single-file package](scripts/single-jar/README.md)

```powershell
$jar = 'D:/rbt/planetiler-bundle.jar'
java -jar $jar --help
java -jar $jar init --directory D:/rbt/context
```

For a package with native GIS and geometry support, check the installed runtime with `java -jar $jar doctor --working-directory=D:/rbt/context`.

## Build a planet

1. Import an existing OSM planet or resolve and download one with the JAR. Keep the PBF and verification receipt. [OSM inputs](development-docs/osm-inputs.md)
2. Prepare global auxiliary data and Overture for the same intended source cohort. Keep large files in a separate source store so another run can reuse them. [All-layer preparation](development-docs/prepare-full-render.md) · [Offline reuse](development-docs/reuse-and-share-sources.md)
3. Set free-space, scratch, archive and memory limits in a planet render request. Inspect the plan before starting the build. [Planet request and limits](development-docs/render-workflow.md#planet-request)

```powershell
java -jar $jar render --request D:/rbt/inputs/planet-render.json
```

The producer writes PMTiles directly by default. Select `"format": "mbtiles"` for MBTiles. Keep the archive and acceptance receipts in the render work directory. Repeat the same request to resume with unchanged inputs. Qualification requests use `"verificationMode": "deep"` to check every addressed tile and hash the archive before acceptance. [Output and recovery](development-docs/render-workflow.md#output-and-recovery) · [Managed scratch volumes](development-docs/managed-scratch-volumes.md) · [December 9 policy comparison](development-docs/december-9-policy-comparison.md)

## Build a country

Use the same `render` command with `scope` set to `country`. Supply your own country extract or let the JAR resolve a named Geofabrik download. If the extract is missing required way or relation members, derive it from a larger reference-complete snapshot. Choose output bounds, and use a country polygon during extraction when you need one. [OSM download and extraction](development-docs/osm-inputs.md) · [Country request](development-docs/render-workflow.md#country-request)

```powershell
java -jar $jar render --request D:/rbt/inputs/country-render.json
```

For a quick OSM-only build from a PBF you already have, use the direct `build` command with a few OSM layers. For full RBT coverage, also supply prepared auxiliary sources and a regional Overture selection that covers the chosen bounds. Country output bounds do not reduce downloads of products selected at global scope. [One-command Monaco example](development-docs/render-workflow.md#quick-build-from-a-local-pbf) · [Source preparation](development-docs/build-with-your-own-sources.md)

## Use or share existing local inputs

Use the source guide to bind local PBFs, static files and regional GeoParquet. Use the sharing guide to move a verified cohort with its receipts and recreate the prepared context on another machine. [Build with your own sources](development-docs/build-with-your-own-sources.md) · [Reuse and share sources offline](development-docs/reuse-and-share-sources.md)

## Continue during an NGA outage

Reuse a verified NGA snapshot for the same family and coverage when the live service is unavailable. An opt-in partial render can use OpenStreetMap and Natural Earth for populated places and omit NGA-dependent layers whose prepared inputs are missing. It records the affected layers in the archive and its receipts. [NGA outage behavior](development-docs/render-workflow.md#nga-outages) · [Source sharing](development-docs/reuse-and-share-sources.md)

## Complete regional or planet RBT recipe

The four-family managed recipe remains available for existing mapbundle orchestration. It has separate qualification and supervision requirements. See the [contributor build and qualification guide](development-docs/developer-build-and-qualification.md#complete-regional-or-planet-rbt-recipe).

## Documentation and license

- [Publication readiness and platform scope](development-docs/publication-readiness.md)
- [Contributor build and qualification](development-docs/developer-build-and-qualification.md)
- [GEBCO bathymetry](development-docs/gebco-bathymetry.md)
- [Documentation index](development-docs/README.md)

Planetiler RBT uses the Apache License, Version 2.0. Retain the source attribution for the data and tiles you share. [License](LICENSE) · [Third-party notices](NOTICE.md) · [Source credits](config/source-credits.json)
