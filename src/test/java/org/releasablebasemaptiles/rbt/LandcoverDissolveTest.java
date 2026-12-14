package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.util.AffineTransformation;

class LandcoverDissolveTest {
  @TempDir Path temporary;
  private static final double CIRC = OsmMappings.EARTH_CIRCUMFERENCE;
  private static final GeometryFactory FACTORY = new GeometryFactory();
  @Test void experimentalLazyAdjacencyPreservesOrderedDissolveTopologyAndAttributes() throws Exception {
    var inputs=List.of(rectangle(-200000,-1000,200000,1000),rectangle(199000,-1000,600000,1000),
      rectangle(1000000,0,1001000,1000),rectangle(99000,0,100000.0003,1000),
      rectangle(100000.0004,0,101000,1000));
    List<FeatureCollector.Feature> reference=null;
    for(var mode:org.releasablebasemaptiles.rbt.geometry.DeferredLandcover.AdjacencySourceMode.values()) {
      var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("landcover_polygon"));
      var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
      var output=new ArrayList<FeatureCollector.Feature>();
      try(var store=new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("lazy-parity-"+mode+".sqlite"))) {
        var dissolve=new org.releasablebasemaptiles.rbt.geometry.DeferredLandcover(store,10000,100000,false,"jts",4,mode);
        for(int id=0;id<inputs.size();id++)dissolve.addMetres(id+1,inputs.get(id),Map.of("subclass","wood","leaf_type","broadleaved"),13,13,4);
        var report=dissolve.finish(profile,factory,output::add);
        assertEquals(mode.name().toLowerCase(java.util.Locale.ROOT),((Map<?,?>)((Map<?,?>)((List<?>)report.get("levels")).getFirst()).get("adjacencyQualification")).get("sourceMode"));
      }
      if(reference==null){reference=output;continue;}
      assertEquals(reference.size(),output.size());
      for(int i=0;i<output.size();i++) {
        var expected=reference.get(i);var actual=output.get(i);
        assertEquals(expected.getLayer(),actual.getLayer());assertEquals(expected.getGeometry(),actual.getGeometry());
        assertEquals(expected.getMinZoom(),actual.getMinZoom());assertEquals(expected.getMaxZoom(),actual.getMaxZoom());
        for(int z=0;z<=13;z++)assertEquals(expected.getAttrsAtZoom(z),actual.getAttrsAtZoom(z));
      }
    }
  }
  @Test void publishedPostgisVwExampleUsesAnAreaTolerance() throws Exception {
    // Independent example: https://postgis.net/docs/ST_SimplifyVW.html
    var input = new org.locationtech.jts.io.WKTReader().read("LINESTRING(5 2,3 8,6 20,7 25,10 10)");
    assertEquals("LINESTRING (5 2, 7 25, 10 10)",org.releasablebasemaptiles.rbt.layers.LandcoverLayers.simplify(input,Math.sqrt(30)).toText());
  }
  private RbtProfile profile(int budget) throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("landcover_polygon","landcover_label"));
    profile.enableGeometryJoins(temporary.resolve("joins"+(budget==100000 ? "" : "-"+budget)+".sqlite"),10000,budget,true); return profile;
  }
  private static Geometry rectangle(double left, double bottom, double right, double top) {
    return FACTORY.createPolygon(new Coordinate[]{new Coordinate(left,bottom),new Coordinate(right,bottom),new Coordinate(right,top),new Coordinate(left,top),new Coordinate(left,bottom)});
  }
  private static SimpleFeature source(int id, Geometry metres, String leaf) {
    var world = new AffineTransformation(1/CIRC,0,0.5,0,-1/CIRC,0.5).transform(metres);
    return SimpleFeature.create(GeoUtils.worldToLatLonCoords(world),Map.of("natural","wood","leaf_type",leaf,"name","Forest "+id),"osm","",id);
  }
  private static List<FeatureCollector.Feature> run(RbtProfile profile, List<SimpleFeature> sources) {
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory()); var output = new ArrayList<FeatureCollector.Feature>();
    for (var source : sources) { var collector = factory.get(source); profile.processFeature(source,collector); collector.forEach(output::add); }
    profile.finish("osm",factory,output::add); return output;
  }
  private static List<FeatureCollector.Feature> at(List<FeatureCollector.Feature> features, int zoom) {
    return features.stream().filter(f -> f.getLayer().equals("landcover_polygon") && f.getMinZoom()<=zoom && f.getMaxZoom()>=zoom).toList();
  }
  @Test void parallelJtsCascadeAndCrossCellReconciliationPreserveEveryOrderedFeature() throws Exception {
    var inputs=new ArrayList<SimpleFeature>();
    for(int i=0;i<48;i++){
      double x=i*100000.0+99000;
      inputs.add(source(i*2+1,rectangle(x,0,x+1000.0003,1000),"broadleaved"));
      inputs.add(source(i*2+2,rectangle(x+1000.0004,0,x+2000,1000),"broadleaved"));
    }
    List<FeatureCollector.Feature> reference=null;
    for(int threads:List.of(1,4)){
      var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("landcover_polygon","landcover_label"));
      profile.enableGeometryJoins(temporary.resolve("parallel-jts-"+threads+".sqlite"),10000,100000,false,"jts",threads,threads);
      var output=run(profile,inputs);assertEquals(0,profile.processingFailures());
      if(reference==null){reference=output;continue;}
      assertEquals(reference.size(),output.size());
      for(int i=0;i<output.size();i++){
        var left=reference.get(i);var right=output.get(i);assertEquals(left.getLayer(),right.getLayer());assertEquals(left.getGeometry(),right.getGeometry(),"geometry "+i);
        assertEquals(left.getMinZoom(),right.getMinZoom());assertEquals(left.getMaxZoom(),right.getMaxZoom());
        for(int z=0;z<=13;z++)assertEquals(left.getAttrsAtZoom(z),right.getAttrsAtZoom(z));
      }
      var diagnostics=(Map<?,?>)profile.deferredDiagnostics().get("landcover");var workers=(Map<?,?>)((Map<?,?>)diagnostics.get("workers")).get("groups");
      assertTrue(((Number)workers.get("peakActiveWorkers")).intValue()>1);
      var levels=(List<?>)diagnostics.get("levels");assertEquals(48L,((Map<?,?>)levels.getFirst()).get("crossCellAdjacencyPairs"));
    }
  }
  @Test void overlappingSmallForestsUnionButDifferentLeafAttributesStaySeparate() throws Exception {
    var profile = profile(100000);
    var output = run(profile,List.of(source(1,rectangle(10000,10000,20000,20000),"broadleaved"),source(2,rectangle(15000,10000,25000,20000),"broadleaved"),source(3,rectangle(15000,10000,25000,20000),"needleleaved")));
    assertEquals(2,at(output,13).size());
    var broad = at(output,13).stream().filter(f -> "broadleaved".equals(f.getAttrsAtZoom(13).get("leaf_type"))).findFirst().orElseThrow();
    assertEquals(150000000,broad.getGeometry().getArea()*CIRC*CIRC,0.1);
    assertEquals(3,output.stream().filter(f -> f.getLayer().equals("landcover_label")).count());
    assertTrue(output.stream().allMatch(f -> f.getAttrsAtZoom(13).keySet().stream().noneMatch(key -> key.startsWith("_"))));
  }
  @Test void originalVertexCountControlsPassthroughEvenAfterSimplification() throws Exception {
    var circle = new Coordinate[361];
    for (int index=0;index<360;index++) { double angle=index*Math.PI/180; circle[index]=new Coordinate(20000+10000*Math.cos(angle),20000+10000*Math.sin(angle)); }
    circle[360]=new Coordinate(circle[0]);
    var output = run(profile(100000),List.of(source(1,FACTORY.createPolygon(circle),"broadleaved"),source(2,rectangle(25000,15000,35000,25000),"broadleaved")));
    assertEquals(2,at(output,13).size()); assertEquals(2,at(output,11).size()); assertEquals(1,at(output,9).size());
  }
  @Test void millimetrePrecisionWeldsAcrossCellBoundariesWithoutAVisibleSeam() throws Exception {
    var profile = profile(100000);
    var output = run(profile,List.of(source(1,rectangle(99000,0,100000.0003,1000),"broadleaved"),source(2,rectangle(100000.0004,0,101000,1000),"broadleaved")));
    assertEquals(1,at(output,13).size());
    assertEquals(2000000,at(output,13).getFirst().getGeometry().getArea()*CIRC*CIRC,0.1);
    var diagnostics = (Map<?,?>)profile.deferredDiagnostics().get("landcover");
    @SuppressWarnings("unchecked") var levels = (List<Map<String,Object>>)diagnostics.get("levels");
    assertEquals(1L,levels.getFirst().get("crossCellAdjacencyPairs")); assertEquals(1L,levels.getFirst().get("crossCellClusters"));
    try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:"+temporary.resolve("joins.sqlite")); var sql=connection.createStatement(); var rows=sql.executeQuery("SELECT count(*) FROM features WHERE family LIKE 'landcover_%'")) { assertEquals(0,rows.getLong(1)); }
  }
  @Test void anOversizedEnvelopeConnectedCellKeepsItsCoverage() throws Exception {
    var profile = profile(9);
    var output=run(profile,List.of(source(1,rectangle(10000,10000,20000,20000),"broadleaved"),source(2,rectangle(15000,10000,25000,20000),"broadleaved")));
    assertBoundedCoverage(at(output,13),9,150000000);
    var first=(Map<?,?>)((List<?>)((Map<?,?>)profile.deferredDiagnostics().get("landcover")).get("levels")).getFirst();
    assertEquals(1L,first.get("partitionedCellComponents"));
    var recovery=(Map<?,?>)first.get("cellVertexBudgetRecovery");
    assertEquals(1L,recovery.get("oversizedGroups"));
    assertEquals(2L,recovery.get("batches"));
    assertEquals(0,profile.processingFailures());
  }
  @Test void anOversizedCellOfSeparateWoodsStillReconcilesAcrossCellBoundaries() throws Exception {
    var sources = List.of(source(1,rectangle(10000,0,11000,1000),"broadleaved"),
      source(2,rectangle(20000,0,21000,1000),"broadleaved"),
      source(3,rectangle(99000,0,100000.0003,1000),"broadleaved"),
      source(4,rectangle(100000.0004,0,101000,1000),"broadleaved"));
    var bounded = profile(10); var output = run(bounded,sources); var control = run(profile(100000),sources);
    var woods = at(output,13); assertEquals(3,woods.size());
    assertEquals(4000000,woods.stream().mapToDouble(f -> f.getGeometry().getArea()*CIRC*CIRC).sum(),0.1);
    assertEquals(4,output.stream().filter(f -> f.getLayer().equals("landcover_label")).count());
    for (int zoom=4;zoom<=13;zoom++) {
      var actual = at(output,zoom); var expected = at(control,zoom); assertEquals(expected.size(),actual.size());
      for (var feature : expected) assertTrue(actual.stream().anyMatch(candidate -> candidate.getGeometry().equalsTopo(feature.getGeometry()) && candidate.getAttrsAtZoom(feature.getMinZoom()).equals(feature.getAttrsAtZoom(feature.getMinZoom()))));
    }
    @SuppressWarnings("unchecked") var levels = (List<Map<String,Object>>)((Map<?,?>)bounded.deferredDiagnostics().get("landcover")).get("levels");
    assertEquals(1L,levels.getFirst().get("partitionedCells")); assertEquals(3L,levels.getFirst().get("partitionedCellComponents"));
    assertEquals(1L,levels.getFirst().get("crossCellClusters")); assertEquals(0,bounded.processingFailures());
  }
  private static void assertBoundedCoverage(List<FeatureCollector.Feature> output,int budget,double expectedArea) {
    assertFalse(output.isEmpty());
    for (var part : output) {
      assertTrue(part.getGeometry().isValid());
      assertTrue(part.getGeometry().getNumPoints()<=budget);
      assertEquals("broadleaved",part.getAttrsAtZoom(13).get("leaf_type"));
      assertEquals(13L,part.getAttrsAtZoom(13).get("z_level"));
    }
    double area=org.locationtech.jts.operation.union.UnaryUnionOp.union(output.stream().map(FeatureCollector.Feature::getGeometry).toList()).getArea();
    assertEquals(expectedArea,area*CIRC*CIRC,.1);
  }
  private record DirectDissolve(List<FeatureCollector.Feature> output,Map<?,?> level,Map<String,Object> report) {}
  private DirectDissolve direct(Path database,String kernel,int budget,Geometry... inputs) throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("landcover_polygon"));
    var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
    var output=new ArrayList<FeatureCollector.Feature>();
    try (var store=new org.releasablebasemaptiles.rbt.geometry.SpatialStore(database)) {
      var dissolve=new org.releasablebasemaptiles.rbt.geometry.DeferredLandcover(store,10000,budget,false,kernel);
      for (int i=0;i<inputs.length;i++) dissolve.addMetres(i+1,inputs[i],Map.of("subclass","wood","leaf_type","broadleaved"),13,13,13);
      var report=dissolve.finish(profile,factory,output::add);
      return new DirectDissolve(output,(Map<?,?>)((List<?>)report.get("levels")).getFirst(),report);
    }
  }
  @Test void defaultRecoveryStreamsOversizedCellsAndCrossCellClusters() throws Exception {
    var result=direct(temporary.resolve("bounded.sqlite"),"jts",9,
      rectangle(10000,0,11000,1000),rectangle(20000,0,21000,1000),
      rectangle(99000,0,100000,1000),rectangle(100000,0,101000,1000));
    assertBoundedCoverage(result.output,9,4000000);
    assertEquals(1L,result.level.get("crossCellClusters"));
    for (String stage : List.of("cellVertexBudgetRecovery","crossCellVertexBudgetRecovery")) {
      var recovery=(Map<?,?>)result.level.get(stage);
      assertEquals(1L,recovery.get("oversizedGroups"));
      assertTrue(((Number)recovery.get("batches")).longValue()>1);
      assertEquals(0L,recovery.get("droppedPieces"));
    }
  }
  @Test void anOversizedPrimitiveKeepsItsHoleInBoundedOutputs() throws Exception {
    var shape=new org.locationtech.jts.io.WKTReader().read("POLYGON((0 0,10000 0,10000 10000,0 10000,0 0),(2000 2000,2000 8000,8000 8000,8000 2000,2000 2000))");
    var result=direct(temporary.resolve("primitive.sqlite"),"jts",9,shape);
    assertBoundedCoverage(result.output,9,shape.getArea());
    var recovery=(Map<?,?>)result.level.get("cellVertexBudgetRecovery");
    assertEquals(1L,recovery.get("oversizedGroups"));
    assertTrue(((Number)recovery.get("splitPieces")).longValue()>1);
    assertEquals(0L,recovery.get("droppedPieces"));
  }
  @Test void aBudgetBelowTheMinimumClosedRingStillEmitsBoundedPieces() throws Exception {
    var result=direct(temporary.resolve("minimum-ring.sqlite"),"jts",1,rectangle(1000,0,2000,1000));
    assertBoundedCoverage(result.output,4,1000000);
    var recovery=(Map<?,?>)result.level.get("cellVertexBudgetRecovery");
    assertEquals(1L,recovery.get("budgetTooSmallForPolygon"));
    assertEquals(0L,recovery.get("batches"));
  }
  @Test void nativeOversizedResultKeepsCoverageAndContinuesUsingGeos() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(Path.of(org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.defaultPython())));
    String previousWorkers=System.getProperty("rbt.geometry_native_workers");
    System.setProperty("rbt.geometry_native_workers","1");
    try {
      var result=direct(Path.of("test-output/tests/native-landcover-profile",java.util.UUID.randomUUID()+".sqlite"),"geos",10,
        rectangle(1000,4000,8000,5000),rectangle(4000,1000,5000,8000),rectangle(200000,0,201000,1000));
      assertBoundedCoverage(result.output,10,14000000);
      var recovery=(Map<?,?>)result.level.get("cellVertexBudgetRecovery");
      assertEquals(1L,recovery.get("nativeOutputRecoveries"));
      assertEquals(2L,recovery.get("nativeRetryCalls"));
      assertEquals("geos",result.report.get("unionKernel"));
      assertEquals(4L,((Map<?,?>)result.report.get("nativeUnion")).get("completedCalls"));
    } finally {
      if (previousWorkers==null) System.clearProperty("rbt.geometry_native_workers");
      else System.setProperty("rbt.geometry_native_workers",previousWorkers);
    }
  }
  @Test void overlappingRecoveredPolygonMembersReachGeosAsSeparateValidInputs() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(Path.of(org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.defaultPython())));
    String previousWorkers=System.getProperty("rbt.geometry_native_workers");
    System.setProperty("rbt.geometry_native_workers","1");
    try {
      var recovered=FACTORY.createGeometryCollection(new Geometry[]{
        rectangle(1000,1000,3000,3000),rectangle(2000,1000,4000,3000)
      });
      for (int budget : List.of(10,9)) {
        var result=direct(Path.of("test-output/tests/native-landcover-profile",java.util.UUID.randomUUID()+".sqlite"),"geos",budget,recovered);
        assertBoundedCoverage(result.output,budget,6000000);
        assertEquals(budget==10?1:2, result.output.size());
        var nativeReport=(Map<?,?>)result.report.get("nativeUnion");
        assertEquals(budget==10?1L:2L,nativeReport.get("completedCalls"));
      }
    } finally {
      if (previousWorkers==null) System.clearProperty("rbt.geometry_native_workers");
      else System.setProperty("rbt.geometry_native_workers",previousWorkers);
    }
  }
  @Test void nativeWholeGroupKernelAlsoReconcilesCrossCellWoods() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(Path.of(org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.defaultPython())));
    // This manual profile bypasses RbtMain's native-worker lifecycle. Own that
    // lifecycle explicitly so a preceding real-pipeline test cannot leave the
    // process-wide pool closed, and this test cannot leak workers into the next.
    String previousWorkers=System.getProperty("rbt.geometry_native_workers");System.setProperty("rbt.geometry_native_workers","1");
    org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.reset();
    try {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("landcover_polygon","landcover_label"));
    profile.enableGeometryJoins(Path.of("test-output/tests/native-landcover-profile",java.util.UUID.randomUUID()+".sqlite"),10000,100000,false,"geos");
    var output = run(profile,List.of(source(1,rectangle(99000,0,100000.5,1000),"broadleaved"),source(2,rectangle(99999.5,0,101000,1000),"broadleaved")));
    assertEquals(1,at(output,13).size()); assertEquals(2000000,at(output,13).getFirst().getGeometry().getArea()*CIRC*CIRC,0.1);
    assertEquals(2,output.stream().filter(f -> f.getLayer().equals("landcover_label")).count());
    var diagnostics = (Map<?,?>)profile.deferredDiagnostics().get("landcover"); assertEquals("geos",diagnostics.get("unionKernel"));
    assertTrue(((Number)((Map<?,?>)diagnostics.get("nativeUnion")).get("completedCalls")).longValue()>2); assertEquals(0,profile.processingFailures());
    } finally {
      try{org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.close();}
      finally{if(previousWorkers==null)System.clearProperty("rbt.geometry_native_workers");else System.setProperty("rbt.geometry_native_workers",previousWorkers);}
    }
  }
}
