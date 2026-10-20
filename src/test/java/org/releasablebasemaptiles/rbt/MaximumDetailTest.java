package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MaximumDetailTest {
  @TempDir Path temporary;
  @Test void roadBendSurvivesAtRbtMaximumEvenWhenSdkRenderingMaximumIsHigher() throws Exception {
    var inputs=new java.util.ArrayList<Object>();
    for(String name:new String[]{"fine","medium"}) {
      var coordinates=new java.util.ArrayList<double[]>();double baseline=name.equals("fine")?10:30,sag=name.equals("fine")?0.05:0.16;
      for(double[] pixel:new double[][]{{10,baseline},{11,baseline+sag},{12,baseline}}) {
        double x=(4507+pixel[0]/256)/8192,y=(2409+pixel[1]/256)/8192;
        coordinates.add(new double[]{com.onthegomap.planetiler.geo.GeoUtils.getWorldLon(x),com.onthegomap.planetiler.geo.GeoUtils.getWorldLat(y)});
      }
      inputs.add(Map.of("type","Feature","properties",Map.of("highway","secondary","name",name),"geometry",Map.of("type","LineString","coordinates",coordinates)));
    }
    Path fixture=temporary.resolve("bend.geojson"),output=temporary.resolve("bend.mbtiles");
    new com.fasterxml.jackson.databind.ObjectMapper().writeValue(fixture.toFile(),Map.of("type","FeatureCollection","features",inputs));
    RbtMain.main(new String[]{"--fixture="+fixture,"--output="+output,"--layers=road_line","--bounds=17.4,58.9,18.9,59.8","--minzoom=12","--maxzoom=13","--render-maxzoom=14","--threads=2","--tmpdir="+temporary.resolve("work")});
    var counts=new java.util.HashMap<String,Map<Integer,Integer>>();
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output);var sql=connection.createStatement();var rows=sql.executeQuery("SELECT zoom_level,tile_data FROM tiles")) {
      while(rows.next()) {
        byte[] data;try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(rows.getBytes(2)))){data=gzip.readAllBytes();}
        for(var feature:com.onthegomap.planetiler.VectorTile.decode(data)) if(feature.layer().equals("road_line")) counts.computeIfAbsent(feature.tags().get("name").toString(),key->new java.util.HashMap<>()).put(rows.getInt(1),feature.geometry().decode().getNumPoints());
      }
    }
    assertEquals(Map.of("fine",Map.of(12,2,13,3),"medium",Map.of(12,3,13,3)),counts);
  }
}
