package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.PolygonCoalescer;

class PolygonCoalescerTest {
  @Test void tokyoDenseGridRepairMatchesIndependentGeosUnionAndPrecisionReduction() throws Exception {
    checkGeosFixture("tokyo-coalescing",true);
  }
  @Test void correctedMappingDenseZ9DefaultOrderMatchesIndependentGeosWithoutLosingComponents() throws Exception {
    checkGeosFixture("tokyo-mapping-order-z9",false);
  }
  private void checkGeosFixture(String stem,boolean canonical) throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(java.nio.file.Path.of(org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.defaultPython())),"Optional native GEOS regression requires the pinned GIS environment");
    com.fasterxml.jackson.databind.JsonNode input;
    var json=new com.fasterxml.jackson.databind.ObjectMapper();
    try(var gzip=new java.util.zip.GZIPInputStream(java.nio.file.Files.newInputStream(java.nio.file.Path.of("src/test/resources/fixtures/"+stem+"-topology.json.gz")))) {input=json.readTree(gzip);}
    var features=new java.util.ArrayList<VectorTile.Feature>();
    for(var row:input.path("features")) {
      @SuppressWarnings("unchecked") Map<String,Object> attrs=json.convertValue(row.path("attributes"),Map.class);
      features.add(new VectorTile.Feature(row.path("layer").asText(),row.path("id").asLong(),new VectorTile.VectorGeometry(json.convertValue(row.path("commands"),int[].class),com.onthegomap.planetiler.geo.GeometryType.valueOf(row.path("geometryType").asText()),row.path("scale").asInt()),attrs));
    }
    org.locationtech.jts.geom.Geometry expected;
    try(var gzip=new java.util.zip.GZIPInputStream(java.nio.file.Files.newInputStream(java.nio.file.Path.of("src/test/resources/fixtures/"+stem+"-expected.wkb.gz")))) {expected=new org.locationtech.jts.io.WKBReader().read(gzip.readAllBytes());}
    String previous=System.getProperty("rbt.canonical_polygon_repair");
    String previousNative=System.getProperty("rbt.native_polygon_repair");
    try {
      System.setProperty("rbt.canonical_polygon_repair",Boolean.toString(canonical));
      System.setProperty("rbt.native_polygon_repair","true");
      var stats=com.onthegomap.planetiler.stats.Stats.inMemory();
      var output=PolygonCoalescer.coalesce(features,input.path("zoom").asInt(),stats,2_000_000);assertEquals(1,output.size());
      assertTrue(stats.dataErrors().containsKey("coalesce_native_geos_repair"));
      assertFalse(stats.dataErrors().containsKey("coalesce_uniform_topology_retry"));
      var actual=output.getFirst().geometry().decode();assertTrue(actual.isValid());assertEquals(Map.of("class","osm"),output.getFirst().tags());
      assertEquals(expected.getArea(),actual.getArea(),1e-9);assertTrue(expected.norm().equalsExact(actual.norm()));
    } finally {
      if(previous==null)System.clearProperty("rbt.canonical_polygon_repair");else System.setProperty("rbt.canonical_polygon_repair",previous);
      if(previousNative==null)System.clearProperty("rbt.native_polygon_repair");else System.setProperty("rbt.native_polygon_repair",previousNative);
    }
  }
  @Test void denseValidComponentsThatBreakFixedGridUnionAreRepairedWithoutDroppingArea() throws Exception {
    int[] commands;
    try(var input=new java.io.DataInputStream(new java.util.zip.GZIPInputStream(java.nio.file.Files.newInputStream(java.nio.file.Path.of("src/test/resources/fixtures/washington-coalescing-topology.commands.gz"))))) {
      commands=new int[input.readInt()];for(int i=0;i<commands.length;i++)commands[i]=input.readInt();
    }
    var encoded=new VectorTile.VectorGeometry(commands,com.onthegomap.planetiler.geo.GeometryType.POLYGON,0);
    var geometry=encoded.decode();
    for(int i=0;i<geometry.getNumGeometries();i++)assertTrue(geometry.getGeometryN(i).isValid());
    assertThrows(org.locationtech.jts.geom.TopologyException.class,()->org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(geometry,new org.locationtech.jts.geom.PrecisionModel(16)));
    var fixed=org.locationtech.jts.geom.util.GeometryFixer.fix(geometry);
    var expected=org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(fixed,new org.locationtech.jts.geom.PrecisionModel(16));
    var output=PolygonCoalescer.coalesce(List.of(new VectorTile.Feature("builtup_polygon",0,encoded,Map.of("class","osm"))),8);
    assertEquals(1,output.size());assertEquals(Map.of("class","osm"),output.getFirst().tags());
    var actual=output.getFirst().geometry().decode();assertTrue(actual.isValid());
    assertEquals(expected.getArea(),actual.getArea(),1e-9);
    assertTrue(expected.equalsTopo(actual));
  }
  @Test void overlappingPartsBecomeAValidUnionAtTheFull16384Grid() throws Exception {
    var reader=new WKTReader();
    var a=reader.read("POLYGON((10.015625 10.015625,10.046875 10.015625,10.046875 10.046875,10.015625 10.046875,10.015625 10.015625))");
    var b=reader.read("POLYGON((10.03125 10.015625,10.0625 10.015625,10.0625 10.046875,10.03125 10.046875,10.03125 10.015625))");
    var attrs=Map.<String,Object>of("area",7L,"z_level",12);
    var result=PolygonCoalescer.coalesce(List.of(new VectorTile.Feature("water",0,VectorTile.encodeGeometry(a,2),attrs),new VectorTile.Feature("water",0,VectorTile.encodeGeometry(b,2),attrs)),13);
    assertEquals(1,result.size());assertEquals(2,result.getFirst().geometry().scale());assertEquals(attrs,result.getFirst().tags());
    var geometry=result.getFirst().geometry().decode();assertTrue(geometry.isValid());assertEquals(0.046875*0.03125,geometry.getArea(),1e-15);
  }
  @Test void aSingleAlreadyCombinedFeatureStillNeedsOverlapRepair() throws Exception {
    var geometry=new WKTReader().read("MULTIPOLYGON(((0 0,2 0,2 2,0 2,0 0)),((1 0,3 0,3 2,1 2,1 0)))");
    var result=PolygonCoalescer.coalesce(List.of(new VectorTile.Feature("urban",0,VectorTile.encodeGeometry(geometry),Map.of("class","ne"))),10);
    assertTrue(result.getFirst().geometry().decode().isValid());assertEquals(6,result.getFirst().geometry().decode().getArea());
  }
  @Test void oversizedTileRepairKeepsBoundedPiecesAndTheirCoverage() throws Exception {
    var geometry=new WKTReader().read("MULTIPOLYGON(((0 0,2 0,2 2,0 2,0 0)),((1 0,3 0,3 2,1 2,1 0)))");
    var feature = new VectorTile.Feature("urban", 8, VectorTile.encodeGeometry(geometry), Map.of("class", "ne"));
    var stats = com.onthegomap.planetiler.stats.Stats.inMemory();
    var output = PolygonCoalescer.coalesce(List.of(feature), 10, stats, 5);
    assertEquals(2, output.size());
    var decoded = new java.util.ArrayList<org.locationtech.jts.geom.Geometry>();
    for (var part : output) {
      assertEquals(feature.id(), part.id());
      assertEquals(feature.tags(), part.tags());
      var shape = part.geometry().decode();
      assertTrue(shape.isValid());
      assertTrue(shape.getNumPoints() <= 5);
      decoded.add(shape);
    }
    assertEquals(6, org.locationtech.jts.operation.union.UnaryUnionOp.union(decoded).getArea());
    assertTrue(stats.dataErrors().containsKey("coalesce_oversized_recovered"));
  }
  @Test void emptyEncodedGeometryCannotMakeAnOtherwiseValidPolygonLayerFail() throws Exception {
    var polygon=VectorTile.encodeGeometry(new WKTReader().read("POLYGON((0 0,1 0,1 1,0 0))"));
    var empty=new VectorTile.VectorGeometry(new int[0],com.onthegomap.planetiler.geo.GeometryType.POINT,0);
    var valid=new VectorTile.Feature("water",0,polygon,Map.of());
    assertEquals(List.of(valid),PolygonCoalescer.coalesce(List.of(new VectorTile.Feature("water",0,empty,Map.of()),valid),9));
    assertThrows(IllegalArgumentException.class,()->PolygonCoalescer.coalesce(List.of(new VectorTile.Feature("water",0,VectorTile.encodeGeometry(new WKTReader().read("POINT(1 1)")),Map.of())),9));
  }
  @Test void coalescingRetainsSub4096PartsAndSeparatesAttributes() throws Exception {
    var reader = new WKTReader();
    var a = reader.read("POLYGON((10.015625 10.015625,10.03125 10.015625,10.03125 10.03125,10.015625 10.03125,10.015625 10.015625))");
    var b = reader.read("POLYGON((20.015625 20.015625,20.03125 20.015625,20.03125 20.03125,20.015625 20.03125,20.015625 20.015625))");
    var first = new VectorTile.Feature("water", 0, VectorTile.encodeGeometry(a, 2), Map.of("z_level", 12));
    var second = new VectorTile.Feature("water", 0, VectorTile.encodeGeometry(b, 2), Map.of("z_level", 12));
    var other = new VectorTile.Feature("water", 0, VectorTile.encodeGeometry(b, 2), Map.of("z_level", 10));
    var output = PolygonCoalescer.coalesce(List.of(first,second,other), 13);
    assertEquals(2, output.size());
    var merged = output.getFirst().geometry(); assertEquals(2, merged.scale());
    assertEquals(2, merged.decode().getNumGeometries()); assertEquals(a.getArea() + b.getArea(), merged.decode().getArea(), 1e-12);
    assertEquals(10.015625, merged.decode().getEnvelopeInternal().getMinX(), 1e-12);
  }
}
