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
  private static List<String> rings(Geometry geometry) {
    var result=new ArrayList<String>();
    for(int part=0;part<geometry.getNumGeometries();part++) {
      var polygon=(org.locationtech.jts.geom.Polygon)geometry.getGeometryN(part);
      result.add(polygon.norm().toText());
    }
    Collections.sort(result);return result;
  }
  @Test void tenRecoveredNativeTilesMatchEveryOriginalVertexAcrossZoom9Through13() throws Exception {
    var saved=new HashMap<String,String>();
    for(String key:List.of("rbt.polygon_grid","rbt.tiny_polygon_reduction","rbt.precision.enabled"))saved.put(key,System.getProperty(key));
    try {
      System.setProperty("rbt.polygon_grid","tippecanoe");System.setProperty("rbt.tiny_polygon_reduction","military");System.setProperty("rbt.precision.enabled","true");
      var config=PlanetilerConfig.from(Arguments.of("minzoom",9,"maxzoom",13));int count=0;
      try(var stream=new GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/military-raw-original-tiles.json.gz")))) {
        for(var row:new ObjectMapper().readTree(stream).path("cases")) {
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
      assertEquals(10,count);
    } finally {saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}
  }
}
