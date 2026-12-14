# PROJ 9.9.0 coordinate reference data notices

These notices apply to the standalone PROJ database in `native/proj-data/proj.db`.

## Esri

The registry includes coordinate reference system and transformation definitions
from Esri Projection Engine Database Documentation v3.6.0 (ArcGIS Pro 3.6).
Copyright © 2010–2025 Esri. PROJ selected and converted the Esri definitions into
SQL and integrated them with other registries in `proj.db`. See the
[Esri source and copyright notice](https://github.com/Esri/projection-engine-db-doc/blob/3d731f6b37e1cfa50d235886f6a26973ae17201b/README.md#licensing),
[PROJ's import](https://github.com/OSGeo/PROJ/pull/4622),
and the [Apache License 2.0](../esri/LICENSE).

## Nordic Geodetic Commission

Nordic transformation definitions and parameters from NordicTransformations are
credited to the Nordic Geodetic Commission (NKG) and licensed under
[Creative Commons Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/).
PROJ adapted these parameters to the NKG 1.0.w registry dated 13 February 2025,
including SQL definitions and references to external grids. PROJ-data credits
Kartverket for the referenced Norwegian grid `no_kv_NKGETRF14_EPSG7922_2000.tif`.
See the [NKG source and attribution](https://github.com/NordicGeodesy/NordicTransformations/blob/7303593512f0133cde17324496dddec4616bcdc7/README.md#license),
[PROJ's registry](https://github.com/OSGeo/PROJ/blob/9.9.0/data/sql/nkg.sql),
[PROJ-data's Kartverket credit](https://github.com/OSGeo/PROJ-data/blob/master/no_kv/no_kv_README.txt),
and the [supplied CC BY 4.0 text](../nkg/LICENSE).
