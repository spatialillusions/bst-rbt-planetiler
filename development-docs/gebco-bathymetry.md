# GEBCO bathymetry

GEBCO 2026 supplies the RBT core layer `bathymetry_polygon` at zooms 0–8 when a
build resolves a qualified GEBCO artifact. Each indexed WGS84 GeoPackage
supplies one exact zoom. The layer carries `depth` in metres below sea level
(200 m, then 1,000 m through 10,000 m in 1,000 m steps) and `depth_max` for the
next threshold. The 10,000 m band omits `depth_max`. Water shallower than 200 m
uses the ordinary ocean fill. [Layer contract](../config/layer-contract.json)

## Build with a qualified source

The current GEBCO-enabled standalone distribution uses Java 25 on Windows x64.
Keep `planetiler-rbt.jar` with its `lib`, `native`, `resources` and
`distribution.json` and install the Microsoft Visual C++ x64 runtime. Both
`build` and `encode-gebco` read prepared GeoPackages through the pinned Planetiler
SDK. They work without Python or the raw GEBCO grid. The packaged launcher
checks the platform. Linux, including WSL, and macOS need a separately built
runtime and platform qualification. [Standalone runtime](java-standalone-runtime.md)

For `build` with `bathymetry_polygon` selected, `--bathymetry-source=auto` is the
default. It checks `test-data/prepared/auxiliary/gebco_bathymetry/selected.source.json`
relative to the working context and uses Natural Earth if the selector is
absent. An invalid or incompatible selector fails the build.
`--gebco-selector=<absolute path>` selects a package elsewhere.
`--bathymetry-source=gebco` requires a qualified selection. You can also pass
`--gebco-manifest` and `--gebco-qualification` together in place of a selector.
`--bathymetry-source=natural-earth` explicitly selects the prepared Natural Earth
bathymetry in the ABT auxiliary manifest.

This PowerShell example builds an MBTiles archive with only the GEBCO
bathymetry layer. Substitute local absolute paths for the example values.
Omit `--gebco-selector` when the selector is installed at the default path
under the context.

```powershell
$jar = 'C:/path/to/standalone/planetiler-rbt.jar'
$context = 'C:/path/to/rbt-context'
$selector = 'C:/path/to/gebco_bathymetry/selected.source.json'
$run = 'C:/path/to/owned-build'
java -Xmx4g '-XX:ActiveProcessorCount=4' -jar $jar build `
  "--working-directory=$context" --layers=bathymetry_polygon `
  --bathymetry-source=gebco "--gebco-selector=$selector" `
  --minzoom=0 --maxzoom=8 --threads=4 `
  "--tmpdir=$run/build-tmp" "--output=$run/bathymetry.mbtiles"
```

A GEBCO-only build skips OSM. A broader regional or world build still needs
the PBF and prepared inputs for its other layers. In particular, GEBCO
supplies depth bands while the ocean layers use their own inputs.
Omit `ne_bathymetry` from `acquire static` for a GEBCO build and use
`prepare-auxiliary --bathymetry-source gebco` if the build also needs the
Overture land layers. The `natural_earth_10m` vector package still supplies
other cartographic layers and the overview ocean mask when preparing GEBCO
from the grid.
Profile-aware regional builds carry the GEBCO provenance from the core
`.build.json` through the regional result. The legacy shared registration
entrypoint requires explicit Natural Earth selection when it would otherwise
find GEBCO. [Regional producer control](java-regional-rbt-control.md)

### Transfer and reuse the prepared source

Copy or share the selector directory with its relative layout intact. The
example below shows a typical layout.

```text
gebco_bathymetry/
  selected.source.json
  <recipe-version>/
    manifest.json
    qualification.json
    z0.gpkg … z8.gpkg                # Use the exact basenames in manifest.json
    GEBCO_Grid_documentation.pdf
    GEBCO_Grid_terms_of_use.pdf
    globalInventory.json
    integerCoverage.json
    seams.json
    tileSizes.json
    browserReview.json
```

Carry any supplemental evidence referenced by the qualification as well.
Manifest tier and PDF paths are basenames beside the manifest. Each evidence
path is relative to the qualification file, and the selector's manifest and
qualification paths are relative to the selector. Leave the JSON and payload
bytes intact. Keep the original paths in the manifest as provenance. Regeneration needs the
raw grid and the receipt-bound mask files at paths supplied to the preparer. Windows can create or refresh
`*.identity.json` digest caches beside the tier files on first use, so allow
writes in that directory. These caches can be recreated after a copy. Use an
encoder that matches the qualification pin. Rebuilding the GeoPackages can
change their hashes, even for an equivalent portrayal, and requires a newly
bound qualification.

## Obtain the raw inputs

Download the original global **GEBCO 2026 Grid (ice surface elevation)** Data
GeoTIFF ZIP separately. The preparer accepts the eight 90° TIFFs in that
archive and verifies the unchanged ZIP, irrespective of its local filename.
`acquire static` handles the Natural Earth and OpenStreetMap masks below. The
producer's catalog has no GEBCO grid entry.
[GEBCO global downloads](https://www.gebco.net/data-products/gridded-bathymetry-data) ·
[Official eight-TIFF ZIP](https://dap.ceda.ac.uk/bodc/gebco/global/gebco_2026/ice_surface_elevation/geotiff/gebco_2026_geotiff.zip?download=1)

| Grid pin | Expected value |
| --- | --- |
| Edition and format | GEBCO 2026, ice-surface elevation, global Data GeoTIFF ZIP |
| Bytes | 4,241,629,269 |
| SHA-256 | `39bb6eb45a785101da606749a00cf0ec3217f32160d25859b48fd5db9c6d9368` |
| DOI | `10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa` |

Prepare the two mask IDs through `acquire static` and `prepare-sources` and
keep the extracted files with their completed `prepared.json` receipts.
Both masks are required even when preparing one zoom.

| Zooms | Prepared source ID | Ocean mask |
| --- | --- | --- |
| 0–4 | `natural_earth_10m` | `natural_earth_vector.gpkg` layer `ne_50m_ocean` |
| 5–8 | `osm_ocean` | EPSG:4326 split `water_polygons.shp`, with `.shx`, `.dbf`, `.prj` and `.cpg` |

The preparer verifies the expected receipt ID and status, selected layer,
feature count, CRS and member sizes and CRCs. It records SHA-256 for the
mask members, receipts and any present `.qix`, `.sbn` or `.sbx` indexes. Keep
the exact accepted mask editions and sidecars for regeneration. A refreshed
OSM release can yield a different artifact.
[Static acquisition and raw preparation](java-source-acquisition.md) ·
[Auxiliary source catalog](../config/auxiliary-sources.json)

## Prepare a candidate from the grid

Use the GEBCO scripts from a source checkout with Python, GDAL/OGR/OSR
bindings and data files, NumPy, and Shapely with GEOS coverage operations.
The retained scalar recipe records Python 3.13.15, GDAL 3.13.3, NumPy 2.5.4,
Shapely 2.2.0 and Shapely GEOS 3.14.1 on Windows x64. These are provenance for
the accepted run. Keep version pins for each preparation and qualify any new
derivative. [Build and runtime dependencies](dependencies.md)

Run inside the normal shared heavy-job admission. Plan initially for roughly
100 GiB of scratch **plus** the configured free-space reserve, then size the
work and output volumes using actual measurements. The reserve defaults to
100 GiB and is checked on both volumes during preparation. The example uses
one worker and z0 for evaluation. This still reads the source archive and
prepares the native support needed for that zoom.
Take each mask file path from the matching layer's `validations[].path` in
its `prepared.json` and resolve paths relative to the preparation context
where applicable. Archive extraction layouts can vary.

```powershell
$grid = 'C:/path/to/raw/gebco_2026_geotiff.zip'
$prepared = 'C:/path/to/prepared/auxiliary'
$run = 'C:/path/to/owned-preparation'
python ./scripts/prepare-gebco-bathymetry.py `
  --source $grid `
  --ocean-low "$prepared/natural_earth_10m/packages/natural_earth_vector.gpkg" `
  --ocean-low-receipt "$prepared/natural_earth_10m/prepared.json" `
  --ocean-high "$prepared/osm_ocean/water-polygons-split-4326/water_polygons.shp" `
  --ocean-high-receipt "$prepared/osm_ocean/prepared.json" `
  --work "$run/work" --output "$run/candidate-z0" `
  --zooms 0 --workers 1 --reserve-gib 100
```

The first run uses separate empty owned work and output directories. The script
locks both directories and emits JSON progress. `--stage extract` and
`--stage weighted` stop after reusable checkpoints. Resume with identical
inputs and arguments. Completed stages rehash before reuse. An interrupted,
exactly owned partial can be regenerated, and a completed file missing its
receipt requires recovery or a fresh output directory. Changing the zooms,
schedule or contour recipe requires a new output directory. Reuse the work root
for matching extracted or weighted stages. Weighted reuse binds the mask,
native scalar implementation, GDAL and NumPy.

Omit `--zooms` to prepare all nine tiers. Only unrestricted preparation with
all eight TIFFs, all shards and all nine zooms declares `coverage: global`.
`--members` takes exact comma-separated TIFF names and `--shards` takes
comma-separated `z:x:y` selections for bounded evaluation. `--schedule` takes
nine JSON pairs of mean pitch in CSS pixels and Gaussian sigma in coarse-cell
units. The world lattice uses `ceil(512 * 2^zoom / pitch)` cells across.
The built-in schedule is a candidate recipe. Refer to the accepted manifest
for the schedule and lineage of the selected derivative.

Optional vector-only steps also write candidates. `derive-gebco-portrayal.py`
takes an original scalar `--parent-manifest`, `--output` and
`--tolerance-css-pixels 3` or `5` to simplify shared interior edges at z6–8.
It preserves a shard fringe of the tolerance plus 10 CSS pixels.
`derive-gebco-overview.py` takes a verified `--parent-manifest` and `--output`,
defaults to z0, accepts `--zooms` within 0–3 and requires `--workers 1`. Its
inward guard uses a 0.5 CSS-pixel grid, 0.25 CSS-pixel guard simplification and
a 1 CSS-pixel collar at tile-buffer cuts. Shared internal edges use 3 CSS-pixel
simplification. It preserves the unselected tiers byte for byte.
`assemble-gebco-tiers.py` takes
`--base-manifest`, `--overview-manifest` and `--output`. It copies z4–8 from a
complete global base and z0–3 from a four-tier parent with complete scalar
shard coverage, matching raw grid, masks and scalar semantics. It records
per-tier lineage and verifies all copied bytes.

Retain the versioned tier inventory, terms, recipes, hashes, receipts, useful
logs and review evidence. After the producer is terminal and tier digests
are verified, discard disposable extracted and weighted TIFFs, SDK stores
and redundant shard GeoPackages in owned scratch. Preserve any stage still
needed for active recovery and keep the raw inputs and accepted outputs.
[Artifact retention and cleanup](artifact-retention-and-cleanup.md)

## Encode and qualify the candidate

The Java `encode-gebco` command takes the manifest explicitly, checks the tier
size and digest pins, and emits a bathymetry-only MBTiles or PMTiles archive
and a `.gebco.json` receipt. Its receipt includes the encoder implementation identity, SDK pin,
arguments, diagnostics and archive SHA-256. With MBTiles it also records
archive metadata and tile counts by zoom. A rejected encoder receipt identifies
processing or SDK geometry failures. To evaluate the bounded z0 example:

```powershell
$out = 'C:/path/to/owned-evaluation'
java -Xmx4g '-XX:ActiveProcessorCount=4' -jar $jar encode-gebco `
  "--working-directory=$context" "--gebco-manifest=$run/candidate-z0/manifest.json" `
  --allow-bounded-gebco=true --minzoom=0 --maxzoom=0 --threads=4 `
  "--tmpdir=$out/encode-tmp" "--output=$out/bathymetry.mbtiles"
```

Here `$run` is the preparation root. For a global qualification, encode the
complete manifest at z0–8 with no bounds restriction. The ordinary `build`
requires all nine tiers and external qualification, including for a bounded
area or a subset of output zooms. The manifest keeps schema
`bst.gebco-bathymetry/v1` and `status: candidate` after approval. Keep the
following independent records:

- `qualification.json` uses schema `bst.gebco-bathymetry-qualification/v1` and
  `status: qualified`. It binds `manifestSha256`, `recipeFingerprint` and
  `encoderImplementationSha256`. The last pin combines the compiled encoder
  and precision-overlay class identities with the exact installed SDK JAR.
  Resolve any change in encoder identity through a fresh qualification or
  verified equivalence with a new encoder-bound receipt.
- Its `checks` object needs `globalInventory`, `integerCoverage`, `seams`,
  `tileSizes` and `browserReview`. Each check has `status: passed` and an
  `evidence` record with `path`, `bytes` and `sha256`. The consumer verifies
  each file's containment, size and digest and allows up to 16 MiB per file.
  Independently review actual decoded topology and seams including both
  buffers and longitude wrap, narrow barriers such as Panama, depth transects,
  tile sizes, fractional zoom transitions, TOPO overlay order and flat/globe
  renderer warnings and ring budgets.
- After those checks pass, publish `selected.source.json` with schema
  `bst.gebco-bathymetry-selection/v1` and `status: approved`. Its `manifest`
  and `qualification` records each carry the relative `path`, `bytes` and
  `sha256`. Install the versioned package and its evidence first, then publish
  the selector. Preparation and encoding commands produce candidates and
  receipts. Qualification and selector publication are external review steps.

## Integer coverage certificate and current qualification

The preparer checks signed Int16 elevations, `-32767` NoData, pixel-area
EPSG:4326 registration on the 15-arc-second lattice and unique source grid
slots. It combines Boolean ocean coverage and native latitude-strip areas
with valid negative elevations. Depth sums and weights are averaged onto the
zoom lattice, Gaussian filtered together and divided. Cells without original
supported water stay unknown. Longitude wraps, and filtering uses actual
projected neighbours beyond the terminal Mercator row. One interpolated GDAL
contour pass handles the full set of thresholds, using the midpoint between a
nominal threshold and its float32 predecessor for the inclusive lower edge.

The encoder uses the global integer lattice, dissolves same-depth fragments
and checks decoded class coverage with a 5-pixel clipping buffer (80 MVT
units). Independent polygon simplification and minimum-feature-size loss are
disabled. When the generic coverage validator rejects a legal point contact,
the independent certificate requires valid polygons, exact physical union
equality, exact integer area and matching shared-edge segmentation. Fractions
may be reconciled only to an existing endpoint of the same support edge in
the same half-unit noder cell. At z0, the periodic outer strips come from
the opposite inner strips. At z5–8, depth-200 rings with at least 5,700 vertices
can lose inward convex ears within a 0.5 CSS-pixel bound, with class interfaces,
buffers and holes preserved. The receipt records the integer reconciliation and
any reduction for portrayal.

The retained **5 December 2026** approved package in the local prepared store
has recipe fingerprint
`76b4709b9cb822c842c8f9e332aeea3245a4843c7483b6f1c3b1ec4cc12709f7`.
Its qualification records 50,602 encoded tiles and exact archive-payload
equivalence for encoder
`c2499626c55ecb859fe20a0b23da4feb5869db240d67c08d9f39e88115322f26`.
Among 1,115 sampled seam pairs, shared cores and inner buffers matched exactly.
The review accepted ten subpixel outer-buffer residuals beyond the corresponding
TOPO flat stroke outsets. The 19 matched views per projection showed no
candidate warnings in flat or globe review, and the recorded renderer ring
budget passed at every zoom. The producer distribution packages code and
runtime resources. The prepared package and evidence live in the separate
source store.

## Attribution and limitations

Retain the GEBCO 2026 Grid citation and DOI, Natural Earth acknowledgment,
and © OpenStreetMap contributors (ODbL 1.0) for the detailed mask. Preserve
the source documentation and terms alongside the qualified artifact.
The source grid gives ice-surface elevations and includes shallow-water
inputs with varying vertical datums. The detailed OSM mask has limited
southern extent, and cells without support remain unknown. Use this generalized
derivative for basemap portrayal. Navigation and other safety-at-sea uses
are outside its scope.
[GEBCO attribution and terms](https://www.gebco.net/data-products-gridded-bathymetry-data/gebco2026-grid)
