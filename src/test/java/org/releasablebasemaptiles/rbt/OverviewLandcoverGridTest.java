package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.TileCoord;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.io.WKTReader;

class OverviewLandcoverGridTest {
  private static final GeometryFactory GEOMETRY = new GeometryFactory();

  @Test void retainsOpaqueOrderHolesAndTheZoomCutoff() throws Exception {
    var forest = feature("forest", "POLYGON ((0 0,40 0,40 40,0 40,0 0))");
    var crop = feature("crop", "POLYGON ((10 0,40 0,40 40,10 40,10 0),(20 10,20 20,30 20,30 10,20 10))");
    var input = List.of(forest, crop);
    var output = OverviewLandcoverGrid.apply(TileCoord.ofXYZ(0, 0, 0), input);
    assertEquals(List.of("forest"), classesAt(output, 5, 5));
    assertEquals(List.of("crop"), classesAt(output, 15, 5));
    assertEquals(List.of("forest"), classesAt(output, 25, 15));
    assertEquals(List.of(), classesAt(output, 50, 5));
    assertSame(input, OverviewLandcoverGrid.apply(TileCoord.ofXYZ(0, 0, 5), input));
  }

  @Test void adjacentBufferedTilesClassifyTheSameEdgeCells() throws Exception {
    var west = feature("forest", "POLYGON ((252 3,260 18,260 36,252 21,252 3))");
    var east = feature("forest", "POLYGON ((-4 3,4 18,4 36,-4 21,-4 3))");
    var a = OverviewLandcoverGrid.apply(TileCoord.ofXYZ(0, 1, 2), List.of(west));
    var b = OverviewLandcoverGrid.apply(TileCoord.ofXYZ(1, 1, 2), List.of(east));
    for (double y = 2.125; y < 37; y += .25)
      for (double x = -3.875; x < 4; x += .25)
        assertEquals(classesAt(a, x + 256, y), classesAt(b, x, y));
  }

  private static VectorTile.Feature feature(String name, String wkt) throws Exception {
    return new VectorTile.Feature(OverviewLandcoverGrid.LAYER, 0, VectorTile.encodeGeometry(new WKTReader().read(wkt)),
      Map.of("subclass", name, "z_level", 4));
  }

  private static List<String> classesAt(List<VectorTile.Feature> features, double x, double y) throws Exception {
    var result = new java.util.ArrayList<String>();
    var point = GEOMETRY.createPoint(new Coordinate(x, y));
    for (var feature : features) {
      var polygon = feature.geometry().decode();
      assertTrue(polygon.isValid());
      if (polygon.contains(point)) result.add((String) feature.tags().get("subclass"));
    }
    return result;
  }
}
