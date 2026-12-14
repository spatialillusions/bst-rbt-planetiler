package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;

import com.onthegomap.planetiler.geo.TileCoord;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKTReader;

class OptionalGeometryBudgetTest {
  private final WKTReader reader = new WKTReader();

  @Test void sourceRepairPreservesValidAndNativePathsAndRecoversOnlyVerifiedSizeFailures() throws Exception {
    var valid = reader.read("POLYGON((0 0,10 0,10 10,0 10,0 0))");
    assertSame(valid,LandcoverSourceRepair.makeValid(valid,4,shape -> fail("valid source sent to worker")));
    var bowtie = reader.read("POLYGON((0 0,8 8,0 8,8 0,0 0))");
    bowtie.setSRID(3857);
    assertSame(valid,LandcoverSourceRepair.makeValid(bowtie,5,shape -> {
      assertSame(bowtie,shape);
      return valid;
    }));
    var fallback = LandcoverSourceRepair.makeValid(bowtie,7,shape -> {
      throw new NativeLandcoverUnion.OutputBudgetExceeded("output-vertices",8,7);
    });
    assertTrue(fallback.isValid());
    assertEquals(2,fallback.getNumGeometries());
    assertEquals(32,fallback.getArea());
    assertEquals(3857,fallback.getSRID());
    var error = assertThrows(IllegalStateException.class,() -> LandcoverSourceRepair.makeValid(bowtie,7,shape -> {
      throw new IOException("invalid reply digest");
    }));
    assertEquals("invalid reply digest",error.getCause().getMessage());
  }

  @Test void landcoverOversizedSourceAndCascadeKeepMeaningfulPolygonArea() throws Exception {
    var source = reader.read("POLYGON((0 0,2 2,4 4,6 6,8 8,6 8,4 8,2 8,0 8,2 6,4 4,6 2,8 0,6 0,4 0,2 0,0 0))");
    var repaired = LandcoverSourceRepair.makeValid(source,12,shape -> fail("oversized source sent to worker"));
    assertTrue(repaired.isValid());
    assertTrue(repaired.getArea()>20 && repaired.getArea()<=32);
    assertBoundedParts(repaired,12);
    var cascade = LandcoverSourceRepair.simplify(source,0.01,12);
    assertTrue(cascade.isValid());
    assertTrue(cascade.getArea()>20);
    assertBoundedParts(cascade,12);
  }

  @Test void militarySourceAndClipOverflowUseTheSlicedFallback() throws Exception {
    var world = reader.read("POLYGON((.5002 .5002,.5005 .5002,.5005 .5005,.5002 .5005,.5002 .5002))");
    var sliced = reader.read("POLYGON((20 20,30 20,30 40,20 40,20 20))");
    var tile = TileCoord.ofXYZ(256,256,9);
    String layer = "us_military_installations_polygon";
    var expectedFallback = CemeteryTinyPolygons.intermediateGeometry(sliced,9,layer);

    assertThrows(MilitaryPolygonClipper.VertexBudgetExceeded.class,() -> new MilitaryPolygonClipper(world,9,4,20));
    var rejectedSource = MilitaryPolygonClipper.fromGeometryOrNull(world,9,4,20);
    assertNull(rejectedSource);
    assertEquals(expectedFallback,MilitaryPolygonClipper.clipOrFallback(rejectedSource,sliced,tile,5,layer));

    var rejectedTile = MilitaryPolygonClipper.fromGeometryOrNull(world,9,10,4);
    assertNotNull(rejectedTile);
    assertThrows(MilitaryPolygonClipper.VertexBudgetExceeded.class,() -> rejectedTile.clip(tile,5));
    assertEquals(expectedFallback,MilitaryPolygonClipper.clipOrFallback(rejectedTile,sliced,tile,5,layer));

    var normal = MilitaryPolygonClipper.fromGeometryOrNull(world,9,10,10);
    assertEquals(normal.clip(tile,5),MilitaryPolygonClipper.clipOrFallback(normal,sliced,tile,5,layer));
    assertNotEquals(expectedFallback,normal.clip(tile,5));
    assertThrows(IllegalArgumentException.class,() -> MilitaryPolygonClipper.clipOrFallback(normal,sliced,tile,Double.NaN,layer));
    assertThrows(IllegalArgumentException.class,() -> MilitaryPolygonClipper.fromGeometryOrNull(reader.read("POINT(0 0)"),9,4,20));
  }

  private static void assertBoundedParts(Geometry geometry,int maximum) {
    for (int i=0;i<geometry.getNumGeometries();i++) assertTrue(geometry.getGeometryN(i).getNumPoints()<=maximum);
  }
}
