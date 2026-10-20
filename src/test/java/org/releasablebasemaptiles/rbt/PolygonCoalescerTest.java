package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.PolygonCoalescer;

class PolygonCoalescerTest {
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
