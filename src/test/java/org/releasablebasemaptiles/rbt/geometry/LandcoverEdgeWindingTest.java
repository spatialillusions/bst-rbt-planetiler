package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.algorithm.Area;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.WKBReader;

class LandcoverEdgeWindingTest {
  @Test void clippedExteriorWithConflictingOrientationMustRetainTheExactOriginalEdgeTile() throws Exception {
    var json = new ObjectMapper();
    var input = json.readTree(Path.of("src/test/resources/fixtures/landcover-edge-clipped-input.json").toFile());
    com.fasterxml.jackson.databind.JsonNode original;
    try (var stream = new GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/landcover-regional-edge-original-tiles.json.gz")))) {
      original = json.readTree(stream);
    }
    assertEquals(original.path("sourceSha256"), input.path("sourceSha256"));
    var raw = (Polygon) new WKBReader().read(WKBReader.hexToBytes(input.path("rawWkbHex").asText()));
    // This is the real case where the two orientation tests disagree.
    assertFalse(Orientation.isCCW(raw.getExteriorRing().getCoordinateSequence()));
    assertTrue(Area.ofRingSigned(raw.getExteriorRing().getCoordinateSequence()) < 0);
    var properties = new HashMap<String,String>();
    for (String key : List.of("rbt.polygon_grid", "rbt.tiny_polygon_reduction")) properties.put(key,System.getProperty(key));
    try {
      System.setProperty("rbt.polygon_grid", "tippecanoe");
      System.setProperty("rbt.tiny_polygon_reduction", "landcover");
      var intermediate = CemeteryTinyPolygons.intermediateGeometry(raw,12);
      var attrs = Map.<String,Object>of("area",61290936L,"subclass","forest","z_level",12);
      var feature = new VectorTile.Feature("landcover_polygon",0,VectorTile.encodeGeometry(intermediate,input.path("rawScale").asInt()),attrs);
      var result = CemeteryTinyPolygons.process(List.of(feature),12,Stats.inMemory(),2_000_000,1d/16);
      assertEquals(1,result.size(),"A real exterior must not be discarded as an orphan hole");
      var expected = new ArrayList<Geometry>();
      for (var tile : original.path("tiles")) if (tile.path("xyz").equals(input.path("xyz"))) {
        for (var layer : tile.path("layers")) for (var row : layer.path("features")) {
          assertEquals(1,row.path("geometry").size());
          var path = row.path("geometry").get(0);var coordinates = new Coordinate[path.size()];
          for (int i=0;i<coordinates.length;i++) coordinates[i]=new Coordinate(path.get(i).get(0).asDouble()/16,path.get(i).get(1).asDouble()/16);
          expected.add(new GeometryFactory().createPolygon(coordinates));
        }
      }
      assertEquals(1,expected.size());
      assertTrue(expected.getFirst().norm().equalsExact(result.getFirst().geometry().decode().norm()),"Retain every original edge-tile vertex");
      assertEquals(attrs,result.getFirst().tags());
    } finally {
      properties.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});
    }
  }
}
