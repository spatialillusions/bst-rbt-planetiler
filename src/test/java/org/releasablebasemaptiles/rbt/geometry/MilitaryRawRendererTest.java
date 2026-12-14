package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.render.FeatureRenderer;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKBReader;

class MilitaryRawRendererTest {
  @Test void scopedMilitaryGridReproducesEveryCapturedFinalNativeTileWithoutGlobalGridFlags() throws Exception {
    var saved=new HashMap<String,String>();for(var key:List.of("rbt.military_grid","rbt.military_cleaner","rbt.geometry_native_workers","rbt.geometry_repair_directory"))saved.put(key,System.getProperty(key));
    try {
      System.setProperty("rbt.military_grid","tippecanoe");System.setProperty("rbt.military_cleaner","wagyu");System.setProperty("rbt.geometry_native_workers","2");
      System.setProperty("rbt.geometry_repair_directory","test-output/military-scoped-grid-tests/"+UUID.randomUUID());NativeGeometryWorkers.reset();
      checkOriginal("military-raw-original-tiles.json.gz",10,true);checkOriginal("military-buffer-origin-original.json.gz",3,true);
      checkOriginal("military-parent-clipping-original.json.gz",5,true);checkOriginal("military-cleanup-loss-original.json.gz",2,true);
    } finally {NativeGeometryWorkers.close();saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}
  }
  @Test void originalWagyuRestoresBothFormerlyMatchingCleanupLosses() throws Exception {
    var saved=new HashMap<String,String>();
    for(String key:List.of("rbt.military_cleaner","rbt.geometry_native_workers","rbt.geometry_repair_directory"))saved.put(key,System.getProperty(key));
    try {
      System.setProperty("rbt.military_cleaner","wagyu");System.setProperty("rbt.geometry_native_workers","2");
      System.setProperty("rbt.geometry_repair_directory","test-output/military-wagyu-tests/"+UUID.randomUUID());
      NativeGeometryWorkers.reset();checkOriginal("military-cleanup-loss-original.json.gz",2);
    } finally {
      NativeGeometryWorkers.close();saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});
    }
  }
  @Test void oversizedWagyuCoalescingKeepsCoverageAndSharedPoolHealthy() throws Exception {
    var saved = new HashMap<String, String>();
    for (String key : List.of("rbt.military_grid", "rbt.military_cleaner", "rbt.tiny_polygon_reduction",
        "rbt.geometry_repair_directory")) saved.put(key, System.getProperty(key));
    try {
      System.setProperty("rbt.military_grid", "tippecanoe");
      System.setProperty("rbt.military_cleaner", "wagyu");
      System.setProperty("rbt.tiny_polygon_reduction", "military");
      System.setProperty("rbt.geometry_repair_directory", "test-output/military-wagyu-tests/" + UUID.randomUUID());
      NativeGeometryWorkers.reset();
      var reader = new org.locationtech.jts.io.WKTReader();
      Geometry horizontal = reader.read("POLYGON ((0 1,3 1,3 2,0 2,0 1))");
      Geometry vertical = reader.read("POLYGON ((1 0,2 0,2 3,1 3,1 0))");
      var tags = Map.<String, Object>of("class", "military");
      var layer = "us_military_installations_polygon";
      var input = List.of(new VectorTile.Feature(layer, 1, VectorTile.encodeGeometry(horizontal), tags),
        new VectorTile.Feature(layer, 2, VectorTile.encodeGeometry(vertical), tags));
      var stats = Stats.inMemory();
      var output = PolygonCoalescer.coalesce(input, 9, stats, 10);
      var parts = new ArrayList<Geometry>();
      for (var piece : output) {
        assertEquals(tags, piece.tags());
        var polygon = piece.geometry().decode();
        assertTrue(polygon.getNumPoints() <= 10);
        assertTrue(polygon.isValid());
        parts.add(polygon);
      }
      assertEquals(5, org.locationtech.jts.operation.union.UnaryUnionOp.union(parts).getArea());
      assertTrue(stats.dataErrors().containsKey("coalesce_oversized_recovered"));
      assertEquals(3, NativeWagyu.clean(horizontal, 9, "after-oversized-coalesce", 10).getArea());
    } finally {
      try { NativeGeometryWorkers.close(); }
      finally { saved.forEach((key, value) -> { if (value == null) System.clearProperty(key); else System.setProperty(key, value); }); }
    }
  }
  private static List<String> rings(Geometry geometry) {
    var result=new ArrayList<String>();
    for(int part=0;part<geometry.getNumGeometries();part++) {
      var polygon=(org.locationtech.jts.geom.Polygon)geometry.getGeometryN(part);
      result.add(polygon.norm().toText());
    }
    Collections.sort(result);return result;
  }
  @Test void tenRecoveredNativeTilesMatchEveryOriginalVertexAcrossZoom9Through13() throws Exception {
    checkOriginal("military-raw-original-tiles.json.gz",10);
  }
  @Test void allThreeFormerlyMatchingBufferCornerCasesMatchOriginalAgain() throws Exception {
    checkOriginal("military-buffer-origin-original.json.gz",3);
  }
  @Test void allFourClippedCommandStreamsKeepTheExactOriginalRingOriginAndVertices() throws Exception {
    checkClipped("military-buffer-origin-original.json.gz",4);
  }
  @Test void all190ActualNativeParentClippedStreamsMatchAcross175Tiles() throws Exception {
    checkClipped("military-parent-clipping-original.json.gz",190);
  }
  @Test void allFiveFormerlyMatchingParentClippedTilesMatchOriginalAgain() throws Exception {
    checkOriginal("military-parent-clipping-original.json.gz",5);
  }
  @Test void originalCraneMultipartOrderSurvivesTheSourceFeatureAreaSort() throws Exception {
    var saved=new HashMap<String,String>();for(String key:List.of("rbt.polygon_grid","rbt.tiny_polygon_reduction"))saved.put(key,System.getProperty(key));
    try(var stream=new GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/military-multipart-stages-original.json.gz")))) {
      System.setProperty("rbt.polygon_grid","tippecanoe");System.setProperty("rbt.tiny_polygon_reduction","military");
      var row=new ObjectMapper().readTree(stream).path("cases").get(0);int z=10,x=265,y=391;
      var source=SimpleFeature.fromLatLonGeometry(new WKBReader().read(WKBReader.hexToBytes(row.path("nativeSources").get(0).path("ewkbHex4326").asText())));
      var original=com.onthegomap.planetiler.geo.GeoUtils.latLonToWorldCoords(source.latLonGeometry());
      assertNotEquals(original.getGeometryN(0).getNumPoints(),source.worldGeometry().getGeometryN(0).getNumPoints(),"The fixture must exercise the SDK part sort");
      var config=PlanetilerConfig.from(Arguments.of("minzoom",9,"maxzoom",13));var stats=Stats.inMemory();var raw=new ArrayList<VectorTile.Feature>();
      var feature=new FeatureCollector.Factory(config,stats).get(source).polygon("us_military_installations_polygon").setZoomRange(z,z).setBufferPixels(5).setMinPixelSize(0).setMinPixelSizeAtMaxZoom(0).setPixelTolerance(1d/16).setId(TippecanoePolygonImport.orderingId(original,false));
      try(var renderer=new FeatureRenderer(config,r->{if(r.tile().z()==z&&r.tile().x()==x&&r.tile().y()==y)raw.add(r.vectorTileFeature());},stats)){renderer.accept(feature);}
      assertEquals(1,raw.size());var decoded=raw.getFirst().geometry().decodeSignedArea();
      assertEquals(row.path("originalClippedWorldCommands").toString(),new ObjectMapper().writeValueAsString(commands(decoded,z)));
      assertEquals(row.path("originalSimplifiedWorldCommands").toString(),new ObjectMapper().writeValueAsString(commands(TippecanoePolygonSimplifier.simplify(decoded,z,1d/16),z)));
      // The actual final tile remains an explicitly recorded cleanup residual.
    } finally {saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}
  }
  private static List<List<Long>> commands(Geometry geometry,int zoom) {
    var result=new ArrayList<List<Long>>();double factor=Math.scalb(1d,24-zoom);
    for(int p=0;p<geometry.getNumGeometries();p++) {
      var polygon=(org.locationtech.jts.geom.Polygon)geometry.getGeometryN(p);
      for(int h=-1;h<polygon.getNumInteriorRing();h++) {
        var points=(h<0?polygon.getExteriorRing():polygon.getInteriorRingN(h)).getCoordinates();
        for(int i=0;i<points.length;i++)result.add(List.of(i==0?1L:2L,Math.round(points[i].x*factor),Math.round(points[i].y*factor)));
      }
    }
    return result;
  }
  private void checkClipped(String fixture,int expectedStreams) throws Exception {
    try(var stream=new GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/"+fixture)))) {
      int count=0;
      for(var row:new ObjectMapper().readTree(stream).path("cases")) {
        int z=row.path("xyz").get(0).asInt(),x=row.path("xyz").get(1).asInt(),y=row.path("xyz").get(2).asInt();
        var actual=new ArrayList<String>();var expected=new ArrayList<String>();
        for(var input:row.path("nativeSources")) {
          var world=com.onthegomap.planetiler.geo.GeoUtils.latLonToWorldCoords(new WKBReader().read(WKBReader.hexToBytes(input.path("ewkbHex4326").asText())));var before=world.copy();
          var clipper=new MilitaryPolygonClipper(world,z);var clipped=clipper.clip(com.onthegomap.planetiler.geo.TileCoord.ofXYZ(x,y,z),5);
          var commands=new ArrayList<List<Long>>();double factor=Math.scalb(1d,24-z);
          for(int part=0;part<clipped.getNumGeometries();part++) {
            var polygon=(org.locationtech.jts.geom.Polygon)clipped.getGeometryN(part);
            for(int ring=-1;ring<polygon.getNumInteriorRing();ring++) {
              var points=(ring<0?polygon.getExteriorRing():polygon.getInteriorRingN(ring)).getCoordinates();
              for(int i=0;i<points.length;i++)commands.add(List.of(i==0?1L:2L,Math.round(points[i].x*factor),Math.round(points[i].y*factor)));
            }
          }
          if(!commands.isEmpty()){actual.add(new ObjectMapper().writeValueAsString(commands));count++;}assertTrue(world.equalsExact(before));
        }
        for(var commands:row.path("originalClippedWorldCommands"))expected.add(commands.toString());
        Collections.sort(actual);Collections.sort(expected);assertEquals(expected,actual,row.path("xyz").toString());
      }
      assertEquals(expectedStreams,count);
    }
  }
  private void checkOriginal(String fixture,int expectedCases) throws Exception {
    checkOriginal(fixture,expectedCases,false);
  }
  private void checkOriginal(String fixture,int expectedCases,boolean scoped) throws Exception {
    var saved=new HashMap<String,String>();
    for(String key:List.of("rbt.polygon_grid","rbt.tiny_polygon_reduction","rbt.precision.enabled"))saved.put(key,System.getProperty(key));
    try {
      System.setProperty("rbt.polygon_grid",scoped?"planetiler":"tippecanoe");System.setProperty("rbt.tiny_polygon_reduction","military");System.setProperty("rbt.precision.enabled","true");
      var config=PlanetilerConfig.from(Arguments.of("minzoom",9,"maxzoom",13));int count=0;
      try(var stream=new GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/"+fixture)))) {
        for(var row:new ObjectMapper().readTree(stream).path("cases")) {
          if(row.has("endToEnd")&&!row.path("endToEnd").asBoolean())continue;
          int z=row.path("xyz").get(0).asInt(),x=row.path("xyz").get(1).asInt(),y=row.path("xyz").get(2).asInt();
          String label=row.path("xyz").toString();var raw=new ArrayList<VectorTile.Feature>();var stats=Stats.inMemory();
          for(var input:row.path("nativeSources")) {
            var shape=new WKBReader().read(WKBReader.hexToBytes(input.path("ewkbHex4326").asText()));
            var source=SimpleFeature.fromLatLonGeometry(shape);var collector=new FeatureCollector.Factory(config,stats).get(source);
            var feature=collector.polygon("us_military_installations_polygon").setZoomRange(z,z).setBufferPixels(5)
              .setMinPixelSize(0).setMinPixelSizeAtMaxZoom(0).setPixelTolerance(1d/16).setPixelToleranceAtMaxZoom(1d/16)
              .setId(TippecanoePolygonImport.orderingId(source.worldGeometry(),false));
            try(var renderer=new FeatureRenderer(config,rendered->{
              if(rendered.tile().z()==z&&rendered.tile().x()==x&&rendered.tile().y()==y)raw.add(rendered.vectorTileFeature());
            },stats)){renderer.accept(feature);}
          }
          assertFalse(raw.isEmpty(),label);assertTrue(raw.stream().allMatch(f->f.geometry().scale()==CemeteryTinyPolygons.scale(z)),label);
          var actual=PolygonCoalescer.coalesce(CemeteryTinyPolygons.process(raw,z,stats,2_000_000,1d/16),z,stats,2_000_000);
          var expected=VectorTile.decode(Base64.getDecoder().decode(row.path("originalUncompressedTileBase64").asText())).stream().filter(f->f.layer().equals("us_military_installations_polygon")).toList();
          assertEquals(1,expected.size(),label);assertEquals(expected.size(),actual.size(),label);
          for(int i=0;i<actual.size();i++) {
            assertEquals(0,actual.get(i).id(),label);assertEquals(expected.get(i).tags(),actual.get(i).tags(),label);
            assertEquals(z==13?2:0,actual.get(i).geometry().scale(),label);
            var expectedGeometry=expected.get(i).geometry().decode();var actualGeometry=actual.get(i).geometry().decode();
            assertEquals(expectedGeometry.getNumPoints(),actualGeometry.getNumPoints(),label);
            assertEquals(rings(expectedGeometry),rings(actualGeometry),label);
          }
          count++;
        }
      }
      assertEquals(expectedCases,count);
    } finally {saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}
  }
}
