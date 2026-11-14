package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex;

class DamDependencyIndexTest {
  @TempDir Path temporary;
  private final WKTReader wkt=new WKTReader();
  private final Map<String,String> identity=Map.of("input","whole-fixture","coordinates","same-codec");
  private final OsmMappings mappings;
  DamDependencyIndexTest() throws Exception { mappings=new OsmMappings(Path.of("vendor/rbt-schema/import/osm")); }
  private SimpleFeature source(long id,String geometry,Map<String,Object> tags) throws Exception{return SimpleFeature.create(wkt.read(geometry),tags,"osm","",id);}
  private void receipt(Path index) throws Exception {new ObjectMapper().writeValue(Path.of(index+".source.json").toFile(),Map.of("status","complete","kind","dam-target-envelopes-v1","bytes",Files.size(index),"sha256",DamDependencyIndex.sha256(index)));}
  @Test void exactDistanceBoundaryAndCrossingDependenciesUseConservativeEnvelopes() throws Exception {
    Path path=temporary.resolve("index.sqlite");
    try(var builder=new DamDependencyIndex.Builder(path,identity,10,1024*1024)) {
      var point=source(1,"POINT(18 59)",Map.of("waterway","dam","name","Dam"));builder.add(mappings.prepare(point),mappings);builder.complete();
    }
    receipt(path);
    try(var index=DamDependencyIndex.open(path,identity)) {
      assertTrue(index.mightAffect("water",wkt.read("LINESTRING(17 59.005,19 59.005)")));
      assertFalse(index.mightAffect("water",wkt.read("LINESTRING(17 59.006,19 59.006)")));
      assertFalse(index.mightAffect("road",wkt.read("LINESTRING(17 59,19 59)")));
      index.verifyTarget("point",1);assertThrows(DamDependencyIndex.IndexFailure.class,()->index.verifyTarget("point",2));
      assertThrows(IllegalArgumentException.class,()->index.mightAffect("unknown",wkt.read("POINT(18 59)")));
    }
  }
  @Test void actualMetreCorridorsRetainParallelRoadsInBothHemispheresAndPolarRegions() throws Exception {
    Path path=temporary.resolve("corridors.sqlite");
    try(var builder=new DamDependencyIndex.Builder(path,identity,100,1024*1024)) {
      int id=0;
      for(String geometry:java.util.List.of("LINESTRING(18 59,18.001 59)","LINESTRING(151 -34,151.001 -34)","LINESTRING(10 78,10.001 78)"))builder.add(mappings.prepare(source(++id,geometry,Map.of("waterway","weir"))),mappings);
      builder.complete();
    }
    receipt(path);
    try(var index=DamDependencyIndex.open(path,identity)) {
      for(String road:java.util.List.of("LINESTRING(18 59.0001,18.001 59.0001)","LINESTRING(151 -33.9999,151.001 -33.9999)","LINESTRING(10 78.0001,10.001 78.0001)"))assertTrue(index.mightAffect("road",wkt.read(road)));
      assertFalse(index.mightAffect("road",wkt.read("LINESTRING(18 59.001,18.001 59.001)")));
      try(var pool=java.util.concurrent.Executors.newFixedThreadPool(6)) {
        var futures=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
        for(int i=0;i<60;i++)futures.add(pool.submit(()->index.mightAffect("road",new WKTReader().read("LINESTRING(18 59.0001,18.001 59.0001)"))));
        for(var future:futures)assertTrue(future.get());
      }
    }
  }
  @Test void changedContentIdentityAndIncompleteContextAreRejected() throws Exception {
    Path path=temporary.resolve("identity.sqlite");
    try(var builder=new DamDependencyIndex.Builder(path,identity,10,1024*1024)){builder.complete();}
    receipt(path);
    assertThrows(IllegalArgumentException.class,()->DamDependencyIndex.open(path,Map.of("input","different")));
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+path);var sql=connection.createStatement()){sql.executeUpdate("UPDATE state SET status='building'");}
    assertThrows(IllegalArgumentException.class,()->DamDependencyIndex.open(path,identity));
    receipt(path);assertThrows(IllegalArgumentException.class,()->DamDependencyIndex.open(path,identity));
  }
  @Test void reusedStatementsResetEveryBindingAndCloseFailedResultSets() throws Exception {
    Path path=temporary.resolve("reuse.sqlite");
    try(var builder=new DamDependencyIndex.Builder(path,identity,10,1024*1024)) {
      builder.add(mappings.prepare(source(1,"POINT(18 59)",Map.of("waterway","dam"))),mappings);builder.complete();
    }
    receipt(path);
    try(var index=DamDependencyIndex.open(path,identity)) {
      var hit=wkt.read("POINT(18 59)");var miss=wkt.read("POINT(19 60)");
      for(int i=0;i<100;i++) {
        assertTrue(index.mightAffect("water",hit));assertFalse(index.mightAffect("water",miss));assertFalse(index.mightAffect("road",hit));
        assertThrows(DamDependencyIndex.IndexFailure.class,()->index.verifyTarget("point",2));index.verifyTarget("point",1);
      }
      assertEquals(100L,index.diagnostics().get("retainedDependencies"));assertEquals(200L,index.diagnostics().get("skippedDependencies"));
      index.verifyUnchanged();
    }
  }
  @Test void graphModesCannotReuseTheSamePackagedSourceContext() throws Exception {
    var legacy=JtsGraphKeys.contextIdentity(Map.of("version","dam-target-envelopes-v1","profileSha256","same-profile","sourceSha256","same-source"),"legacy");
    var uniform=JtsGraphKeys.contextIdentity(legacy,"uniform");
    for(var mode:java.util.List.of(legacy,uniform)) {
      Path path=temporary.resolve(mode.get("version")+".sqlite");
      try(var builder=new DamDependencyIndex.Builder(path,mode,10,1024*1024)){builder.complete();}
      receipt(path);
      try(var accepted=DamDependencyIndex.open(path,mode)){assertNotNull(accepted);}
      var other=mode.equals(legacy)?uniform:legacy;
      assertThrows(IllegalArgumentException.class,()->DamDependencyIndex.open(path,other));
    }
  }
  @Test void targetLimitAndExistingPathsFailWithoutOverwritingEvidence() throws Exception {
    Path path=temporary.resolve("budget.sqlite");
    try(var builder=new DamDependencyIndex.Builder(path,identity,1,1024*1024)) {
      builder.add(mappings.prepare(source(1,"POINT(1 1)",Map.of("waterway","dam"))),mappings);
      assertThrows(DamDependencyIndex.IndexFailure.class,()->builder.add(mappings.prepare(source(2,"POINT(2 2)",Map.of("waterway","dam"))),mappings));
    }
    assertTrue(Files.isRegularFile(path));assertFalse(Files.exists(Path.of(path+".source.json")));
    assertThrows(IllegalArgumentException.class,()->new DamDependencyIndex.Builder(path,identity,1,1024*1024));
  }
}
