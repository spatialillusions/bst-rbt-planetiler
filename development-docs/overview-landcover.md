# Overview landcover

The Java producer applies overview landcover generalization at z0–4 by
default. It uses one nominal pixel at z0–1 and half a pixel at z2–4.
The tiled producer uses the existing vector tile clipping buffer and aligns
the cell grid with the global tile lattice. The archive reports the chosen
spacing through `rbt:overview_landcover_grid_mvt`.

The Java encoder matched every core cell from the qualification grid across
all 341 z0–4 addresses of the tested planet archive. The test also decoded
the Java polygons and checked their geometry and vertex limits.

The standalone experiment derives a bounded replacement for
`landcover_small_polygon` from global RBT PMTiles or its STORE member in a
MapBundle. It rasterizes feature classes in the existing opaque fill order,
then polygonizes the visible classes. Adjacent tiles and the antimeridian
share a grid and a 64-MVT-unit buffer from that grid. The output retains the
`subclass` and `z_level` fields. Very small patches and holes can disappear
when no grid cell center falls inside them.

Run with Python, GDAL Python bindings 3.11 or later, NumPy, PMTiles and
`mapbox-vector-tile` 2.2:

```text
python scripts/simplify-overview-landcover.py --input <global-rbt.pmtiles> --output <overview.mbtiles> --steps 8 8 4 4 4
python test/test_overview_landcover.py
```

The arguments set the grid spacing per source zoom, starting at z0.
Eight MVT units equal one nominal pixel on a 512-pixel tile. The qualified
trial used one pixel at z0–1 and half a pixel at z2–4.

The MBTiles file contains only replacement layer data, including an empty MVT
for an address without visible overview landcover. Use it to replace that
layer at the specified zooms. The addressed tile coordinates and TMS row
ordering follow MBTiles. This qualification and repack tool is independent
of the production JAR and routine packaging.

The world trial compared 341 tile addresses at z0–4 with GEBCO on both sides.
RBT-TOPO was rendered at ten camera positions in both flat and globe views.
The z0 composite tile went from 503,335 to 149,221 bytes. Coarser two- and
four-pixel settings produced visible blocks in northern and agricultural
landscapes. The trial's selected half-pixel setting showed finer edge changes
through the z3–4 transition. The z5 control rendered identically.
