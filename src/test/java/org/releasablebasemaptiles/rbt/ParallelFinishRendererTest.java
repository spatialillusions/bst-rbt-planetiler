package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.render.FeatureRenderer;
import com.onthegomap.planetiler.render.RenderedFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.geometry.ParallelFinishRenderer;

class ParallelFinishRendererTest {
 private static Map<String,List<String>> byTile(List<String> rows) {
  var tiles=new TreeMap<String,List<String>>();for(var row:rows)tiles.computeIfAbsent(row.substring(0,row.indexOf('}')+1),k->new ArrayList<>()).add(row);return tiles;
 }
 private static String signature(RenderedFeature r) {
  var f=r.vectorTileFeature();return r.tile()+":"+r.sortKey()+":"+r.group()+":"+f.id()+":"+f.group()+":"+f.geometry().geomType()+":"+f.geometry().scale()+":"+Arrays.toString(f.geometry().commands())+":"+
    f.tags().entrySet().stream().map(e->e.getKey()+"="+e.getValue()+"("+(e.getValue()==null?"null":e.getValue().getClass().getName())+")").toList();
 }
 private static void inputs(FeatureCollector.Factory collectors,java.util.function.Consumer<FeatureCollector.Feature> output) {
  for(int i=0;i<400;i++) {
   var geometry=GeoUtils.JTS_FACTORY.createPoint(new org.locationtech.jts.geom.Coordinate(.52+i*.0001,.32)).buffer(.002,24);
   var source=SimpleFeature.fromWorldGeometry(geometry,i);var features=collectors.get(source);
   for(int part=0;part<2;part++)features.polygon("water_polygon").setZoomRange(5,8).setMinPixelSize(0)
    .setAttr("part",part).setAttr("long",9007199254740993L).setAttr("float",1.25f).setAttr("double",1.25d).setAttr("text","åäö").setAttr("boolean",true);
   for(var feature:features)output.accept(feature);
  }
 }
 @Test void spooledRenderingPreservesEveryCommandCarrierGroupAndOrder() throws Exception {
  String previous=System.getProperty("rbt.finish_render_memory_mib");
  try {for(int mib:new int[]{0,64}){System.setProperty("rbt.finish_render_memory_mib",Integer.toString(mib));checkTransport();}}
  finally{if(previous==null)System.clearProperty("rbt.finish_render_memory_mib");else System.setProperty("rbt.finish_render_memory_mib",previous);}
 }
 @Test void boundedQueueFlushesAndRendersIndividualOversizedFeaturesInOrder() throws Exception {
  var config = PlanetilerConfig.defaults();
  var stats = Stats.inMemory();
  var factory = new FeatureCollector.Factory(config, stats);
  var center = GeoUtils.JTS_FACTORY.createPoint(new org.locationtech.jts.geom.Coordinate(.52, .32));
  var small = SimpleFeature.fromWorldGeometry(center.buffer(.002, 2), 1);
  var large = SimpleFeature.fromWorldGeometry(center.buffer(.002, 24), 2);
  var input = new ArrayList<FeatureCollector.Feature>();
  for (int i = 0; i < 7; i++) {
   input.add(factory.get(i == 3 ? large : small).polygon("water_polygon").setZoomRange(5, 5)
     .setMinPixelSize(0).setAttr("order", i));
  }
  var expected = new ArrayList<String>();
  try (var renderer = new FeatureRenderer(config, r -> expected.add(signature(r)), stats)) {
   input.forEach(renderer);
  }
  var actual = new ArrayList<String>();
  Path directory = Path.of("test-output/finish-render-tests/" + UUID.randomUUID());
  try (var target = new FeatureRenderer(config, r -> actual.add(signature(r)), stats);
      var renderer = new ParallelFinishRenderer(target, 2, 20, directory)) {
   input.forEach(renderer);
   renderer.drain();
   assertEquals(byTile(expected), byTile(actual));
   assertEquals(2L, renderer.diagnostics().get("vertexBudgetBatchFlushes"));
   assertEquals(1L, renderer.diagnostics().get("oversizedSerialFeatures"));
   var workers = (Map<?, ?>) renderer.diagnostics().get("workers");
   assertTrue(((Number) workers.get("peakQueuedInputWeight")).longValue() <= 20);
   assertFalse(actual.isEmpty());
  } finally {java.nio.file.Files.deleteIfExists(directory);}
 }
 private void checkTransport() throws Exception {
  var config=PlanetilerConfig.defaults();var stats=Stats.inMemory();var collectors=new FeatureCollector.Factory(config,stats);
  var serial=new ArrayList<String>();try(var renderer=new FeatureRenderer(config,r->serial.add(signature(r)),stats)){inputs(collectors,renderer);}
  var parallel=new ArrayList<String>();long caller=Thread.currentThread().threadId();
  Path directory=Path.of("test-output/finish-render-tests/"+UUID.randomUUID());
  try(var target=new FeatureRenderer(config,r->{assertEquals(caller,Thread.currentThread().threadId());parallel.add(signature(r));},stats);
      var renderer=new ParallelFinishRenderer(target,4,1_000_000,directory)) {
   // SDK tile-map iteration across different coordinates is unspecified. The
   // archive contract preserves complete records and feature order within each tile.
   inputs(collectors,renderer);renderer.drain();assertEquals(byTile(serial),byTile(parallel));assertFalse(parallel.isEmpty());
   var d=(Map<?,?>)renderer.diagnostics().get("workers");assertTrue((int)d.get("peakActiveWorkers")>1);assertEquals(d.get("submitted"),d.get("completed"));
   assertEquals(0L,renderer.diagnostics().get("reservedMemoryBytes"));
  } finally {java.nio.file.Files.deleteIfExists(directory);}
 }
}
