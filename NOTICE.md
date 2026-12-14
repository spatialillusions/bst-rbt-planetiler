# Planetiler RBT notices

Planetiler RBT code is available under the Apache License, Version 2.0. See
`LICENSE`. Third-party material retains its accompanying license terms.

## Software and schema

- Planetiler supplies the pinned SDK and the base for the producer's precision
  overlays. Planetiler is licensed under Apache 2.0. Its upstream notice lists
  SDK dependencies and adaptations. See [Planetiler's pinned license](https://github.com/onthegomap/planetiler/blob/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614/LICENSE)
  and [notice](https://github.com/onthegomap/planetiler/blob/d88cf89f88b7feed75f2e5c9c87d6e7793c4e614/NOTICE.md).
- The segment joiner adapts imposm3 under Apache 2.0. See [imposm3](https://github.com/omniscale/imposm3).
- The JTS water-union and overlay graph adaptations use the Eclipse Distribution
  License 1.0 terms retained with those copies. See [JTS](https://github.com/locationtech/jts).
- The Tippecanoe adaptations and bundled Wagyu build retain the Tippecanoe
  BSD 2-Clause notice and the accompanying Wagyu, Clipper, Mapbox Geometry and
  Mapbox Variant notices. See [the pinned Tippecanoe source](https://github.com/felt/tippecanoe/tree/4f2621186acfec33b63ddf636f665623c0fef2dd).
- The vendored Releasable Basemap Tiles schema is dedicated to the public domain
  under CC0 1.0. See [the pinned ABT schema](https://github.com/ReleasableBasemapTiles/abt/tree/9f1f2a3e90176be19f5b8acc398a1123bb140654/rbt-schema).

The repository keeps the upstream notices in `vendor` and the Java adaptation
notices in `src/main/resources/META-INF/licenses`. The standalone distribution
copies these texts into `licenses`, and the producer JAR includes the Java
adaptation notices in `META-INF/licenses`.

The standalone carries the original Planetiler SDK JAR with its upstream
metadata. DuckDB JDBC 1.5.6.0 declares the
[MIT license](https://github.com/duckdb/duckdb-java/blob/v1.5.6.0/LICENSE).
The native runtime uses binaries and data from [GDAL](https://github.com/OSGeo/gdal),
[PROJ](https://github.com/OSGeo/PROJ), [GEOS](https://github.com/libgeos/geos),
[DuckDB and DuckDB Spatial](https://github.com/duckdb/duckdb-spatial), and
[SQLite JDBC](https://github.com/xerial/sqlite-jdbc). The native build providers'
terms and bundled component notices apply to those files.

The EPSG Geodetic Parameter Dataset is owned by the International Association
of Oil & Gas Producers (IOGP). The coordinate reference data carried by PROJ,
including the copy embedded in DuckDB Spatial, is subject to the
[IOGP EPSG Dataset Terms of Use](https://iogp.georepository.com/terms-of-use.html).

## Map data

Source data and derived tiles follow the relevant source data terms. Retain the
applicable licenses and attribution with your outputs. See
`config/source-credits.json` in the source tree or under `resources` in the
standalone distribution, the imported schema notice, and each selected data
source's provenance. The bundled Natural Earth physical centerlines are public
domain. See [Natural Earth terms of use](https://www.naturalearthdata.com/about/terms-of-use/).
