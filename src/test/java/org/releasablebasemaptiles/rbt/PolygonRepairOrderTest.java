package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.stats.Stats;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKTReader;

class PolygonRepairOrderTest {
  @Test void equivalentComponentOrdersProduceIdenticalFullPrecisionCommandsWithoutMutatingInput() throws Exception {
    var a=new WKTReader().read("MULTIPOLYGON(((10.015625 10,10.03125 10,10.03125 10.03125,10.015625 10.03125,10.015625 10)),((20.015625 10,20.03125 10,20.03125 10.03125,20.015625 10.03125,20.015625 10)))");
    var b=a.getFactory().createMultiPolygon(new Polygon[]{(Polygon)a.getGeometryN(1).reverse(),(Polygon)a.getGeometryN(0).reverse()});
    var original=a.copy();String previous=System.getProperty("rbt.canonical_polygon_repair");
    try {
      var precision=new PrecisionModel(64);var stats=Stats.inMemory();
      System.setProperty("rbt.canonical_polygon_repair","false");
      assertFalse(java.util.Arrays.equals(VectorTile.encodeGeometry(GeoUtils.snapAndFixPolygon(a,precision,stats,"test"),2).commands(),VectorTile.encodeGeometry(GeoUtils.snapAndFixPolygon(b,precision,stats,"test"),2).commands()));
      System.setProperty("rbt.canonical_polygon_repair","true");
      var left=GeoUtils.snapAndFixPolygon(a,precision,stats,"test");var right=GeoUtils.snapAndFixPolygon(b,precision,stats,"test");
      assertArrayEquals(VectorTile.encodeGeometry(left,2).commands(),VectorTile.encodeGeometry(right,2).commands());
      assertEquals(a.getArea(),left.getArea(),1e-15);assertTrue(left.isValid());assertTrue(original.equalsExact(a));
    } finally {if(previous==null)System.clearProperty("rbt.canonical_polygon_repair");else System.setProperty("rbt.canonical_polygon_repair",previous);}
  }
}
