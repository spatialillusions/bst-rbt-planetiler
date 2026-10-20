package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WaterLineSelectionTest {
  @TempDir Path temporary;
  @Test void sqlSelectionExcludesOtherMappedWaterwaysBeforeClassification() throws Exception {
    var features=new java.util.ArrayList<Object>();
    for(String type:new String[]{"flowline","pool","lock_gate","dock","dam","river","waterfall"}) features.add(Map.of("type","Feature","properties",Map.of("waterway",type),"geometry",Map.of("type","LineString","coordinates",new double[][]{{18.068,59.329},{18.069,59.330}})));
    Path fixture=temporary.resolve("waterways.geojson"),output=temporary.resolve("waterways.mbtiles");
    new com.fasterxml.jackson.databind.ObjectMapper().writeValue(fixture.toFile(),Map.of("type","FeatureCollection","features",features));
    RbtMain.main(new String[]{"--fixture="+fixture,"--output="+output,"--layers=water_line","--minzoom=13","--maxzoom=13","--bounds=17.4,58.9,18.9,59.8","--threads=2","--tmpdir="+temporary.resolve("work")});
    var observed=new java.util.ArrayList<Object>();
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output);var sql=connection.createStatement();var rows=sql.executeQuery("SELECT tile_data FROM tiles")) {
      while(rows.next()) {
        byte[] data;try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(rows.getBytes(1)))) { data=gzip.readAllBytes(); }
        for(var feature:com.onthegomap.planetiler.VectorTile.decode(data)) if(feature.layer().equals("water_line"))observed.add(feature.tags().get("subclass"));
      }
    }
    assertEquals(java.util.List.of("falls","river"),observed.stream().map(Object::toString).sorted().toList());
  }
}
