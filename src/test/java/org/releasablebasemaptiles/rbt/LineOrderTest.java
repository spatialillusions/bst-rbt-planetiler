package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.geometry.LineOrder;

class LineOrderTest {
  @TempDir Path temporary;
  @Test void indexSelectsTheWholeGeometryHashVertexRatherThanTheClippedBboxCenter() {
    var coordinates=new org.locationtech.jts.geom.Coordinate[]{new org.locationtech.jts.geom.Coordinate(1/0x1.0p32,2/0x1.0p32),new org.locationtech.jts.geom.Coordinate(2/0x1.0p32,5/0x1.0p32),new org.locationtech.jts.geom.Coordinate(11/0x1.0p32,19/0x1.0p32)};
    // Unsigned sum 40 modulo 3 selects vertex 1: interleaving x=2,y=5 gives 25.
    assertEquals(25,LineOrder.fromWorldGeometry(com.onthegomap.planetiler.geo.GeoUtils.JTS_FACTORY.createLineString(coordinates)));
  }
  @Test void originalLineIndexesSurviveTheArchivePipelineWithoutLeakingAsFeatureIds() throws Exception {
    var features=new java.util.ArrayList<Object>();
    features.add(Map.of("type","Feature","properties",Map.of("highway","secondary","name","East"),"geometry",Map.of("type","LineString","coordinates",new double[][]{{18.075,59.329},{18.076,59.330}})));
    features.add(Map.of("type","Feature","properties",Map.of("highway","secondary","name","West"),"geometry",Map.of("type","LineString","coordinates",new double[][]{{18.068,59.329},{18.069,59.330}})));
    Path fixture=temporary.resolve("lines.geojson"),output=temporary.resolve("lines.mbtiles");
    new com.fasterxml.jackson.databind.ObjectMapper().writeValue(fixture.toFile(),Map.of("type","FeatureCollection","features",features));
    RbtMain.main(new String[]{"--fixture="+fixture,"--output="+output,"--layers=road_line","--line-order=tippecanoe","--minzoom=13","--maxzoom=13","--threads=2","--bounds=17.4,58.9,18.9,59.8","--tmpdir="+temporary.resolve("work")});
    int count=0;
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output);var sql=connection.createStatement();var rows=sql.executeQuery("SELECT tile_data FROM tiles")) {
      while(rows.next()) {
        byte[] data;try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(rows.getBytes(1)))) { data=gzip.readAllBytes(); }
        for(var feature:com.onthegomap.planetiler.VectorTile.decode(data)) { assertEquals(0,feature.id());count++; }
      }
    }
    assertEquals(2,count);
  }
}
