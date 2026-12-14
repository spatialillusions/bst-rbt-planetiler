# PROJ 9.1.1 coordinate reference data notices

These notices apply to the PROJ database embedded in DuckDB Spatial.

## Esri

The registry includes coordinate reference system and transformation definitions
from Esri Projection Engine Database Documentation v3.0.0 (ArcGIS Pro 3.0).
Copyright © 2010–2022 Esri. PROJ selected and converted the Esri definitions into
SQL and integrated them with other registries in `proj.db`. See the
[Esri source and copyright notice](https://github.com/Esri/projection-engine-db-doc/blob/d906c956b1fe76dfd9226016a686f91c2a5ece8d/README.md#licensing),
[PROJ's import](https://github.com/OSGeo/PROJ/commit/1ee35a261a5775847f215acc93aa476e5a4f8e8c),
and the [Apache License 2.0](../esri/LICENSE).

## Nordic Geodetic Commission

Nordic transformation definitions and parameters from NordicTransformations are
credited to the Nordic Geodetic Commission (NKG) and licensed under
[Creative Commons Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/).
PROJ adapted these parameters to the NKG 1.0.0 registry dated 21 December 2020,
including SQL definitions and references to external grids. PROJ-data credits
Kartverket for the referenced Norwegian grid `no_kv_NKGETRF14_EPSG7922_2000.tif`.
See the [NKG source and attribution](https://github.com/NordicGeodesy/NordicTransformations/blob/40bdad3055733dcd2ad83ef85a9f79213a979034/README.md#license),
[PROJ's registry](https://github.com/OSGeo/PROJ/blob/9.1.1/data/sql/nkg.sql),
[PROJ-data's Kartverket credit](https://github.com/OSGeo/PROJ-data/blob/master/no_kv/no_kv_README.txt),
and the [supplied CC BY 4.0 text](../nkg/LICENSE).
