package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.RbtNodeCoordinates;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NodeCoordinatesTest {
  @Test void runBindingKeepsTheDecoderStableAndReleasesItOnFailure() throws Exception {
    String previous=System.getProperty("rbt.node_coordinates");
    try {
      System.setProperty("rbt.node_coordinates","planetiler");
      try(var mode=RbtNodeCoordinates.bind("imposm")) {
        assertTrue(RbtNodeCoordinates.enabled());
        System.setProperty("rbt.node_coordinates","planetiler");
        assertTrue(RbtNodeCoordinates.enabled());
        assertThrows(IllegalStateException.class,()->RbtNodeCoordinates.bind("planetiler"));
        long encoded=RbtNodeCoordinates.encode(18.0686,59.3293);
        assertEquals(RbtNodeCoordinates.worldX(encoded),GeoUtils.decodeWorldX(encoded),0);
        assertEquals(RbtNodeCoordinates.worldY(encoded),GeoUtils.decodeWorldY(encoded),0);
      }
      assertFalse(RbtNodeCoordinates.enabled());
      try(var mode=RbtNodeCoordinates.bind("planetiler")) {
        System.setProperty("rbt.node_coordinates","imposm");
        assertFalse(RbtNodeCoordinates.enabled());
      }
      assertTrue(RbtNodeCoordinates.enabled());
      assertThrows(IllegalArgumentException.class,()->RbtNodeCoordinates.bind("invalid"));
    } finally {
      if(previous==null)System.clearProperty("rbt.node_coordinates");else System.setProperty("rbt.node_coordinates",previous);
    }
  }
  @TempDir Path temporary;
  @Test void geographicCodecUsesOneLongWithoutCollidingWithTheMissingNodeSentinel() {
    assertEquals(0x7fffffff7fffffffL,RbtNodeCoordinates.encode(0,0));
    for (double lon : new double[]{-180,-0.0000001,0,0.0000001,180}) for (double lat : new double[]{-90,0,90}) {
      long encoded = RbtNodeCoordinates.encode(lon,lat);
      assertNotEquals(com.onthegomap.planetiler.collection.LongLongMap.MISSING_VALUE,encoded);
      assertEquals(lon,RbtNodeCoordinates.longitude(encoded),1.0/11930464.7083);
      assertEquals(lat,RbtNodeCoordinates.latitude(encoded),1.0/11930464.7083);
      assertTrue(Double.isFinite(RbtNodeCoordinates.worldX(encoded))); assertTrue(Double.isFinite(RbtNodeCoordinates.worldY(encoded)));
    }
  }
  @Test void overlayCanRetainTheOriginalPlanetilerCoordinateMode() {
    String previous = System.getProperty("rbt.node_coordinates");
    try {
      System.setProperty("rbt.node_coordinates","planetiler");
      assertEquals(0x6000000060000000L,GeoUtils.encodeFlatLocation(0,0));
      assertEquals(0.5,GeoUtils.decodeWorldX(GeoUtils.encodeFlatLocation(0,0)));
      System.setProperty("rbt.node_coordinates","imposm");
      assertEquals(0x7fffffff7fffffffL,GeoUtils.encodeFlatLocation(0,0));
      assertEquals(RbtNodeCoordinates.worldY(RbtNodeCoordinates.encode(18.0686,59.3293)),GeoUtils.decodeWorldY(GeoUtils.encodeFlatLocation(18.0686,59.3293)));
    } finally { if (previous==null) System.clearProperty("rbt.node_coordinates"); else System.setProperty("rbt.node_coordinates",previous); }
  }
  @Test void independentlyMeasuredReferenceAreasMatchThroughTheRealPbfPipeline() throws Exception {
    Path output = temporary.resolve("coordinate-precision.mbtiles");
    RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/coordinate-precision.osm.pbf","--output="+output,"--layers=park_polygon,road_polygon","--bounds=17.4,58.9,18.9,59.8","--minzoom=13","--maxzoom=13","--threads=2","--tmpdir="+temporary.resolve("work")});
    // Golden values decoded from RBT and independently reproduced using Imposm's
    // coordinate scale followed by GDAL EPSG:3857 area and float32 conversion.
    var expected = java.util.Map.of("Mariaberget",39255.953125,"Nils Ferlins Torg",534.006103515625);
    var found = new java.util.HashSet<String>();
    try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:"+output); var sql=connection.createStatement(); var rows=sql.executeQuery("SELECT tile_data FROM tiles")) {
      while (rows.next()) {
        byte[] tile; try (var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(rows.getBytes(1)))) { tile=gzip.readAllBytes(); }
        for (var feature : com.onthegomap.planetiler.VectorTile.decode(tile)) {
          Object name=feature.tags().get("name");
          if (expected.containsKey(name)) { assertEquals(expected.get(name),((Number)feature.tags().get("area")).doubleValue()); found.add(name.toString()); }
        }
      }
    }
    assertEquals(expected.keySet(),found);
  }
}
