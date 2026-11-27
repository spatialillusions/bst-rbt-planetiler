package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterUnion;

class WaterConnectivityOptionTest {
  @TempDir Path temporary;
  @Test void javaWaterWorkerUsesTheAdmittedHeadroom() {
    long gib = 1L << 30;
    assertEquals(6 * gib, NativeWaterUnion.memoryBudget((36 - 24 - 4 - 2) * gib, true));
    assertEquals(3 * gib, NativeWaterUnion.memoryBudget(3 * gib, true));
    assertEquals(4 * gib, NativeWaterUnion.memoryBudget(6 * gib, false));
    assertThrows(IllegalArgumentException.class, () -> NativeWaterUnion.memoryBudget(gib, true));
  }

  @Test void normalEntrypointPreservesTilesWithLegacyAndIndependentWaterWorkers() throws Exception {
    var features=new ArrayList<Object>();
    for(int group=0;group<6;group++)for(int member=0;member<2;member++) {
      double x=18.05+group*.005+member*.001;
      features.add(Map.of("type","Feature","id",group*2+member+1,"properties",Map.of("natural","water"),
        "geometry",Map.of("type","Polygon","coordinates",new double[][][]{{{x,59.30},{x+.001,59.30},{x+.001,59.301},{x,59.301},{x,59.30}}})));
    }
    features.add(Map.of("type","Feature","id",100,"properties",Map.of("natural","water"),"geometry",
      Map.of("type","MultiPolygon","coordinates",new double[][][][]{
        {{{18.10,59.30},{18.101,59.30},{18.101,59.301},{18.10,59.301},{18.10,59.30}}},
        {{{18.11,59.30},{18.111,59.30},{18.111,59.301},{18.11,59.301},{18.11,59.30}}}})));
    var json=new com.fasterxml.jackson.databind.ObjectMapper();var fixture=temporary.resolve("water.geojson");
    json.writeValue(fixture.toFile(),Map.of("type","FeatureCollection","features",features));
    Map<String,String> baseline=null;
    for(int[] pair:new int[][]{{4,0},{1,0},{4,8},{4,1},{1,8}}) {
      String name=pair[0]+"-"+pair[1];var output=temporary.resolve(name+".mbtiles");
      var args=new ArrayList<>(List.of("--fixture="+fixture,"--output="+output,"--layers=water_polygon",
        "--bounds=18.04,59.29,18.12,59.32","--minzoom=11","--maxzoom=13","--threads=2",
        "--water-union-threads="+pair[0],"--tmpdir="+temporary.resolve(name+"-work")));
      if(pair[1]!=0)args.add("--water-connectivity-threads="+pair[1]);
      RbtMain.main(args.toArray(String[]::new));
      var water=json.readTree(Path.of(output+".build.json").toFile()).path("deferredGeometry").path("water");
      assertEquals(pair[1]==0?pair[0]:pair[1],water.path("effectiveConnectivityThreads").asInt());
      assertEquals(pair[0],water.path("effectiveUnionThreads").asInt());
      assertEquals(pair[0],water.path("union").path("threads").asInt());
      assertTrue(water.path("peakQueuedClusters").asInt()<=pair[0]);
      var tiles=new TreeMap<String,String>();
      try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output);var sql=connection.createStatement();
          var rows=sql.executeQuery("SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles ORDER BY 1,2,3")) {
        while(rows.next()) {
          byte[] data;try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(rows.getBytes(4)))) {data=gzip.readAllBytes();}
          tiles.put(rows.getInt(1)+"/"+rows.getInt(2)+"/"+rows.getInt(3),HexFormat.of().formatHex(data));
        }
      }
      assertFalse(tiles.isEmpty());if(baseline==null)baseline=tiles;else assertEquals(baseline,tiles);
    }
  }
}
