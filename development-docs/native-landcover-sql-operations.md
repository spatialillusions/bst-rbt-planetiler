# Original land-cover SQL and the ring-start regression

23 October 2026. The WSL oracle now executes the unchanged original ABT schema setup and complete land-cover SQL after the original mapping-generated Imposm import. This adds actual filtering, simplification, dissolve and export-view results to the earlier raw source-geometry oracle. It does not run original OGR/Tippecanoe export, final bundling, other families or the complete ABT orchestrator.

## Independently established behavior

The unchanged 1,354-byte duplicate-member PBF imports two polygons. Original `001_set_schema.sql` and `009_land_cover.sql` produce two preprocessed rows and four polygon rows; no label rows occur in this unnamed fixture:

| Class | Zoom | Points | Native float32 area, approximately m² |
|---|---:|---:|---:|
| orchard | 11 | 6 | 17,653.121 |
| orchard | 12 | 10 | 18,325.783 |
| orchard | 13 | 26 | 18,540.262 |
| wood | 13 | 81 | 3,385.541 |

`src/test/resources/fixtures/landcover-duplicate-edges-sql.json` preserves these original output geometries, binary float32 area representations, SQL hashes, input/upstream identity and database versions. Values are captured from original PostGIS output, not calculated by Java. The existing raw fixture and its historical staging manifest remain unchanged.

The original Go `geom/geos/geos.go` normalizes each Polygon in geographic coordinates before testing validity and optionally applying `buffer(0)`. Its MultiPolygon constructor preserves polygon order. The earlier Java focused pilot recovered the same normalized source shape but missed this ring-start normalization. That difference changed the orchard's z11 simplification: Java area about **16,767.6604 m²**, original SQL float32 area **17,653.12109375 m²**. Equal normalized source geometry alone therefore did not establish equivalent lower-zoom output.

`RbtImposmSegments.makeValid` now normalizes each geographic polygon before the validity test/optional buffer, preserving multipart order. It remains confined to the selected segment pilot; default `planetiler` behavior is unchanged. This is not a complete Imposm containment, role, repair or gap implementation.

The new Java regression reconstructs the orchard from every original raw node/member occurrence, runs our actual land-cover processor and checks all three cascade levels against the independent SQL fixture. Expected point counts and normalized geometry match within `1e-14` world units, and all three source-area float32 bit patterns match exactly. A separate rendered-field control respects the declared integer conversion: orchard areas **17,653 / 18,326 / 18,540**, wood **3,386**. It does not compare source float32 values directly to integer MVT attributes.

## Phases and verification

- [x] SQL-01: run original pinned SQL without editing it, on the exact previously staged PBF, after a real original Imposm import.
- [x] SQL-02: repeat at one/two Imposm workers; all imported and cartographic rows/EWKB/float32 bits agree. The default import-only mode retains the same two imported rows.
- [x] SQL-03: reject a larger frozen PBF before creating any work directory/database. Verify every launched private database stops; preserve all receipts, including the initial development run.
- [x] SQL-04: record an independent native expected-result fixture and fix the geographic polygon-normalization omission in the focused pilot. All **171 Java tests pass**.
- [x] SQL-05: regenerate the tiny archive, validate every tile, check zero processing/SDK/source/partial-ring losses and verify the rendered integer-area fields.
- [x] SQL-06: exhaustive post-normalization Stockholm and Tokyo controls preserve all **1,843 / 118 compressed tile blobs**, **178,387 / 28,803 features** and feature sequence. Both full archive QA scans pass with zero losses/errors.
- [ ] SQL-07: add original nonempty label cases, duplicate-member holes/multipart/roles/near gaps, regional source imports and polar/dateline controls. Preserve individual expected outcomes; do not add blanket source exceptions.
- [x] SQL-08a: compile/pin actual original export tools, execute original OGR/Tippecanoe polygon-layer export on this tiny fixture and compare every resulting tile/field/path/order. [Original export operations](original-layer-export-operations.md) records complete five-tile decoded/sequence equality with two explicitly gated renderer pilots.
- [ ] SQL-08b: extend original export to nonempty labels, matched regional cases, ordering/coalescing and final bundling before broader adoption. Keep these separate from the tiny import/SQL/polygon export result.
- [ ] SQL-09: extend the shared-source/auxiliary contract to other families and broader regions, then integrate bounded regression execution and deliberate upstream-version adoption. Full ORACLE-03–07 gates remain open.

The exact tested artifact is SHA-256 `909149ff6500fd07e8109015b50c00b51763f2a0f3fb574693b7d7222de54fdf`. Native receipts, fixture hash, full QA and all-tile results are retained in `test-output/abt-oracle/native-sql-normalization-v1/` and [versioned evidence](evidence/native-landcover-sql-20261023.json). The normalized tiny output passes complete QA with **six tiles/six features** and no source losses; the earlier five/five prose count was stale. The subsequent original-export oracle identifies and removes the extra buffered tile only in the optional reduction pilot. Ordinary JTS remains the simplifier; no PostGIS simplifier port or broad `imposm` adoption was made.

## Reproduce safely

Use the existing native runtime described in [WSL/Imposm operations](wsl-imposm-oracle-operations.md), or build a fresh pristine runtime there. Run as the ordinary Linux user. Use fresh work paths; preserve prior evidence:

```powershell
wsl -d Ubuntu --exec python3 /mnt/d/GitHub/bst-rbt-planetiler/scripts/wsl/run-imposm-oracle.py `
  --runtime /home/blackmoon/rbt-oracle-reproduce-v1/runtime `
  --staged /home/blackmoon/rbt-oracle/cases/landcover-duplicate-edges-v1 `
  --work-directory /home/blackmoon/rbt-oracle/runs/FRESH_LANDCOVER_SQL_CASE `
  --workers 2 --cartographic-sql landcover
```

Without `--cartographic-sql landcover`, the runner retains import-only behavior. SQL mode imports into the original `osm` schema and runs `psql -X --set=ON_ERROR_STOP=1` with both original SQL files. It sets the upstream-supported custom settings to one dissolve shard and zero parallel gather workers. The private PostgreSQL server inherits its own `PGHOST` socket because the original SQL's dblink connection string supplies database/port but no host. It does not connect to the system cluster or another case.

The runner verifies staged input, upstream Git identity, native binary metadata/hashes, all mapping files and both SQL files. SQL mode currently accepts at most **256 KiB PBF**, retains at most **10,000 rows per export view / 64 MiB combined serialized row results**, and keeps the existing ten-minute / 2 GiB work / 10 GiB free-space limits. Original SQL retains its 2 GiB `work_mem` / 16 GiB `maintenance_work_mem` settings; these tiny runs are not a hard aggregate-RAM guarantee or authorization to extend this runner to a planet/regional import without new capacity controls.

The native LF SQL hashes are `9b69ed061e0ba21e95f22738e96ef7f48d817b9a35945cb12209a4d956990b68` and `7febecca6c03443122a587c6dee406b63b5ff683f1914bdca82f8240bbd80bcf`. The Windows vendored copies contain CRLF and therefore have different physical file hashes. Both were independently verified to have identical text after CRLF-to-LF normalization. Neither source copy was modified.

For Java controls, freeze the freshly built artifact, run the same raw PBF with `--tag-compatibility=upstream --multipolygon-segments=imposm-duplicates` and both land-cover layers at z4–13. Require full archive QA and zero losses. Use the exact earlier regional sources/bounds for the all-tile regressions. Keep the segment default unchanged until SQL-07/08 and the existing W8/W9 adoption gates pass.
