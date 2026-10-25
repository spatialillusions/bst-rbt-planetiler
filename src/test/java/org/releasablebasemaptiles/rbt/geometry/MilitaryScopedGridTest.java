package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.geo.TileCoord;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.render.FeatureRenderer;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;

class MilitaryScopedGridTest {
  private static void scoped(Checked action) throws Exception {
    var saved=new HashMap<String,String>();for(var key:List.of("rbt.military_grid","rbt.military_labels","rbt.polygon_grid","rbt.point_grid"))saved.put(key,System.getProperty(key));
    try {System.setProperty("rbt.military_grid","tippecanoe");System.setProperty("rbt.military_labels","tippecanoe");System.setProperty("rbt.polygon_grid","planetiler");System.setProperty("rbt.point_grid","planetiler");action.run();}
    finally {saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}
  }
  private interface Checked {void run() throws Exception;}
  @Test void rawPointEligibilityMatchesOriginalCppAtEveryBufferBoundaryAndWorldWrap() throws Exception {
    scoped(()->{
      var fixture=new ObjectMapper().readTree(Path.of("src/test/resources/fixtures/military-point-eligibility-original.json").toFile());
      assertEquals("4f2621186acfec33b63ddf636f665623c0fef2dd",fixture.path("revision").asText());
      assertEquals(71,fixture.path("cases").size());
      for(var row:fixture.path("cases")) {
        var world=GeoUtils.JTS_FACTORY.createPoint(new Coordinate(row.path("worldX").asLong()/0x1.0p32,row.path("worldY").asLong()/0x1.0p32));
        var tags=new LinkedHashMap<String,Object>(NativeMilitaryLabels.metadata(world,1));tags.put("sitename",row.path("name").asText());
        var geometry=VectorTile.encodeGeometry(GeoUtils.JTS_FACTORY.createPoint(new Coordinate(0,0)));
        var feature=new VectorTile.Feature("us_military_installations_label",1,geometry,tags);
        var tile=TileCoord.ofXYZ(row.path("x").asInt(),row.path("y").asInt(),row.path("z").asInt());
        var actual=NativeMilitaryLabels.sortAndFilter(List.of(feature),tile);
        assertEquals(row.path("originalCount").asInt(),actual.size(),row.path("name").asText());
        for(var output:actual){assertEquals(Set.of("sitename"),output.tags().keySet());assertEquals(0,output.id());}
      }
    });
  }
  @Test void everyOtherContractLayerRetainsItsGlobalGridSelection() throws Exception {
    scoped(()->{
      assertFalse(TippecanoePolygonGrid.enabled());assertFalse(TippecanoePointGrid.enabled());
      for(String layer:org.releasablebasemaptiles.rbt.RbtProfile.IMPLEMENTED) {
        assertEquals(layer.equals("us_military_installations_polygon"),TippecanoePolygonGrid.enabled(layer),layer);
        assertEquals(layer.equals("us_military_installations_label"),TippecanoePointGrid.enabled(layer),layer);
      }
      assertFalse(TippecanoePolygonGrid.enabled(null));assertFalse(TippecanoePointGrid.enabled(null));
      System.setProperty("rbt.polygon_grid","tippecanoe");System.setProperty("rbt.point_grid","tippecanoe");
      for(String layer:org.releasablebasemaptiles.rbt.RbtProfile.IMPLEMENTED){assertTrue(TippecanoePolygonGrid.enabled(layer));assertTrue(TippecanoePointGrid.enabled(layer));}
    });
  }
  @Test void scopedPointImportRoundingAndSourceIndexSurviveTheActualRenderer() throws Exception {
    scoped(()->{
      var world=GeoUtils.JTS_FACTORY.createPoint(new Coordinate(10000001/0x1.0p32,1489491966/0x1.0p32));
      var source=SimpleFeature.fromLatLonGeometry(GeoUtils.worldToLatLonCoords(world));
      var config=PlanetilerConfig.from(Arguments.of("minzoom",13,"maxzoom",13));var stats=Stats.inMemory();var collector=new FeatureCollector.Factory(config,stats).get(source);
      var point=collector.point("us_military_installations_label").setZoomRange(13,13).setBufferPixels(5).setId(TippecanoePointGrid.orderingId(world));
      var output=new ArrayList<com.onthegomap.planetiler.render.RenderedFeature>();
      try(var renderer=new FeatureRenderer(config,output::add,stats)){renderer.accept(point);}
      assertFalse(output.isEmpty());
      for(var row:output){assertEquals(2,row.vectorTileFeature().geometry().scale());assertEquals(point.getId(),row.vectorTileFeature().id());}
    });
  }
  @Test void actualAntimeridianPointCopiesPassOriginalRawEligibilityAndLoseAllTransportTags() throws Exception {
    scoped(()->{
      for(long x:new long[]{1,(1L<<32)-1}) {
        var world=GeoUtils.JTS_FACTORY.createPoint(new Coordinate(x/0x1.0p32,(3000*(1L<<19)+(1L<<18))/0x1.0p32));
        var source=SimpleFeature.fromLatLonGeometry(GeoUtils.worldToLatLonCoords(world));var config=PlanetilerConfig.from(Arguments.of("minzoom",13,"maxzoom",13));var stats=Stats.inMemory();
        var point=new FeatureCollector.Factory(config,stats).get(source).point("us_military_installations_label").setZoomRange(13,13).setBufferPixels(5).setId(TippecanoePointGrid.orderingId(world));
        NativeMilitaryLabels.metadata(world,1).forEach(point::setAttr);point.setAttr("sitename","edge");var output=new ArrayList<com.onthegomap.planetiler.render.RenderedFeature>();
        try(var renderer=new FeatureRenderer(config,output::add,stats)){renderer.accept(point);}
        var wrapped=output.stream().filter(row->row.tile().x()==(x==1?8191:0)&&row.tile().y()==3000).toList();assertEquals(1,wrapped.size(),"Original antimeridian copy must be emitted");
        var result=NativeMilitaryLabels.sortAndFilter(List.of(wrapped.getFirst().vectorTileFeature()),wrapped.getFirst().tile());
        assertEquals(1,result.size());assertEquals(Map.of("sitename","edge"),result.getFirst().tags());assertEquals(0,result.getFirst().id());
      }
    });
  }
}
