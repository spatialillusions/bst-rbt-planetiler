package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.PolygonCoalescer;

class PolygonCoalescerTest {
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
  @Test void requiredTileRepairCannotBypassTheVertexBudget() throws Exception {
    var geometry=new WKTReader().read("MULTIPOLYGON(((0 0,2 0,2 2,0 2,0 0)),((1 0,3 0,3 2,1 2,1 0)))");
    assertThrows(IllegalStateException.class,()->PolygonCoalescer.coalesce(List.of(new VectorTile.Feature("urban",0,VectorTile.encodeGeometry(geometry),Map.of())),10,com.onthegomap.planetiler.stats.Stats.inMemory(),5));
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
