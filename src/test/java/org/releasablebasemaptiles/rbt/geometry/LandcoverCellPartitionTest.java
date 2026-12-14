package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKTReader;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.precision.GeometryPrecisionReducer;

class LandcoverCellPartitionTest {
  @TempDir Path temporary;
  private static final PrecisionModel GRID = new PrecisionModel(1000);
  private static final Map<String,Object> ATTRS = Map.of("_key","forest","_cellx",0,"_celly",0,"_joinTop",13,"_minimumZoom",4,"_currentZoom",13);
  private static final LandcoverCellPartition.RecoveryFactory UNEXPECTED_RECOVERY=component->fail("Unexpected recovery for component "+component);
  private static Geometry wkt(String text) throws Exception { return new WKTReader().read(text); }
  private static Geometry rectangle(double left, double bottom, double right, double top) throws Exception {
    return wkt("POLYGON(("+left+" "+bottom+","+right+" "+bottom+","+right+" "+top+","+left+" "+top+","+left+" "+bottom+"))");
  }
  private SpatialStore store() throws Exception {
    var store = new SpatialStore(temporary.resolve("joins.sqlite"));
    try (var sql = store.connection().createStatement()) {
      sql.execute("CREATE INDEX landcover_groups ON features(json_extract(attrs,'$._key'),json_extract(attrs,'$._cellx'),json_extract(attrs,'$._celly'),source_id,fid) WHERE family='landcover_source'");
    }
    return store;
  }
  private static Geometry merge(java.util.List<Geometry> shapes) {
    return GeometryPrecisionReducer.reduce(UnaryUnionNG.union(shapes,GRID),GRID);
  }
  private static void assertCoverage(Geometry expected, java.util.List<Geometry> output) {
    Geometry actual = merge(output); assertTrue(actual.isValid(),actual.toText());
    assertTrue(expected.equalsTopo(actual),actual.toText()); assertEquals(expected.getArea(),actual.getArea(),1e-9);
    for (var coordinate : actual.getCoordinates()) {
      assertEquals(Math.rint(coordinate.x*1000),coordinate.x*1000,1e-8);
      assertEquals(Math.rint(coordinate.y*1000),coordinate.y*1000,1e-8);
    }
  }

  @Test void separateOverlappingGroupsUseTheBudgetIndependentlyAndIgnoreOtherSources() throws Exception {
    try (var store = store()) {
      store.add("landcover_source",1,ATTRS,rectangle(0,0,2,1));
      store.add("landcover_source",2,ATTRS,rectangle(1,0,3,1));
      store.add("landcover_source",3,ATTRS,rectangle(10,0,12,1));
      store.add("landcover_source",4,ATTRS,rectangle(11,0,13,1));
      store.add("other_family",5,ATTRS,rectangle(0,0,13,1));
      var changed = new java.util.LinkedHashMap<>(ATTRS); changed.put("_key","wetland");
      store.add("landcover_source",6,changed,rectangle(0,0,13,1));
      changed.put("_key","forest"); changed.put("_cellx",1);
      store.add("landcover_source",7,changed,rectangle(0,0,13,1));
      changed.put("_cellx",0); changed.put("_joinTop",12);
      store.add("landcover_source",8,changed,rectangle(0,0,13,1));
      var output = new ArrayList<Geometry>();
      try (var partition = new LandcoverCellPartition(store.connection(),100,10)) {
        var result = partition.union(13,"forest",0,0,shapes -> output.add(merge(shapes)),UNEXPECTED_RECOVERY);
        assertEquals(2,result.components()); assertEquals(20,result.vertices()); assertEquals(20,result.indexBytes());
      }
      assertCoverage(wkt("MULTIPOLYGON(((0 0,3 0,3 1,0 1,0 0)),((10 0,13 0,13 1,10 1,10 0)))"),output);
    }
  }

  @Test void roundingContactStaysInOneComponentAndStreamsThroughRecovery() throws Exception {
    try (var store = store()) {
      store.add("landcover_source",1,ATTRS,rectangle(0,0,1.00049,1));
      store.add("landcover_source",2,ATTRS,rectangle(1.000499,0,2,1));
      try (var partition = new LandcoverCellPartition(store.connection(),100,9)) {
        var members=new ArrayList<Geometry>();
        var result=partition.union(13,"forest",0,0,shapes -> fail("Oversized connected input must be recovered"),
          component->new LandcoverCellPartition.ComponentRecovery() {
            public void add(Geometry member) { assertTrue(member.getNumPoints()<=9); members.add(member); }
            public void finish() { assertEquals(2,members.size()); }
          });
        assertEquals(1,result.components());
        assertEquals(10,result.maximumComponentVertices());
        assertCoverage(rectangle(0,0,2,1),members);
      }
      var output = new ArrayList<Geometry>();
      try (var partition = new LandcoverCellPartition(store.connection(),100,10)) {
        assertEquals(1,partition.union(13,"forest",0,0,shapes -> output.add(merge(shapes)),UNEXPECTED_RECOVERY).components());
      }
      assertCoverage(rectangle(0,0,2,1),output);
    }
  }

  @Test void aHoleAndItsIslandArePreservedWithoutClipping() throws Exception {
    try (var store = store()) {
      var annulus = wkt("POLYGON((0 0,10 0,10 10,0 10,0 0),(2 2,2 8,8 8,8 2,2 2))");
      store.add("landcover_source",1,ATTRS,annulus);
      store.add("landcover_source",2,ATTRS,rectangle(4,4,6,6));
      store.add("landcover_source",3,ATTRS,rectangle(20,0,21,1));
      var output = new ArrayList<Geometry>();
      try (var partition = new LandcoverCellPartition(store.connection(),100,15)) {
        assertEquals(2,partition.union(13,"forest",0,0,shapes -> output.add(merge(shapes)),UNEXPECTED_RECOVERY).components());
      }
      assertCoverage(wkt("MULTIPOLYGON(((0 0,10 0,10 10,0 10,0 0),(2 2,2 8,8 8,8 2,2 2)),((4 4,6 4,6 6,4 6,4 4)),((20 0,21 0,21 1,20 1,20 0)))"),output);
      assertEquals(69,merge(output).getArea());
    }
  }

  @Test void sparse64BitDatabaseIdsUseDenseComponentIds() throws Exception {
    try (var store = store()) {
      store.add("other_family",1,ATTRS,rectangle(100,100,101,101));
      try (var sql = store.connection().createStatement()) {
        sql.executeUpdate("INSERT INTO features SELECT 4294967296,family,source_id,attrs,geom,xmin,xmax,ymin,ymax FROM features WHERE fid=1");
      }
      store.add("landcover_source",1,ATTRS,rectangle(0,0,1,1));
      store.add("landcover_source",2,ATTRS,rectangle(10,0,11,1));
      var output = new ArrayList<Geometry>();
      try (var partition = new LandcoverCellPartition(store.connection(),100,5)) {
        var result = partition.union(13,"forest",0,0,shapes -> output.add(merge(shapes)),UNEXPECTED_RECOVERY);
        assertEquals(2,result.components()); assertEquals(12,result.indexBytes());
      }
      assertCoverage(wkt("MULTIPOLYGON(((0 0,1 0,1 1,0 1,0 0)),((10 0,11 0,11 1,10 1,10 0)))"),output);
    }
  }

  @Test void componentMembershipHasAnExplicitRecordBudget() throws Exception {
    try (var store = store()) {
      store.add("landcover_source",1,ATTRS,rectangle(0,0,1,1));
      store.add("landcover_source",2,ATTRS,rectangle(10,0,11,1));
      try (var partition = new LandcoverCellPartition(store.connection(),1,5)) {
        assertTrue(assertThrows(IllegalStateException.class,() -> partition.union(13,"forest",0,0,shapes -> fail(),UNEXPECTED_RECOVERY)).getMessage().contains("record budget 1"));
      }
    }
  }
}
