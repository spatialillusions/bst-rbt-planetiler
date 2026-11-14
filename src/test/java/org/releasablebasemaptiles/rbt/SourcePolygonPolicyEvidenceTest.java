package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.carrotsearch.hppc.LongArrayList;
import com.onthegomap.planetiler.RbtMultipolygonAudit;
import com.onthegomap.planetiler.reader.osm.OsmMultipolygon;
import com.onthegomap.planetiler.reader.osm.RbtSourcePolygonRecovery;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;

class SourcePolygonPolicyEvidenceTest {
  @TempDir Path temporary;
  @Test void modeRestoresPropertiesAndRejectsConcurrentBinding() {
    String previous=System.getProperty("rbt.source_geometry_policy"),budget=System.getProperty("rbt.source_geometry_max_partials");
    try(var mode=SourcePolygonPolicy.bindMode("repair",20)) {
      assertEquals("repair",System.getProperty("rbt.source_geometry_policy"));
      assertThrows(IllegalStateException.class,()->SourcePolygonPolicy.bindMode("strict",1));
      assertEquals("repair",System.getProperty("rbt.source_geometry_policy"));
    }
    assertEquals(previous,System.getProperty("rbt.source_geometry_policy"));
    assertEquals(budget,System.getProperty("rbt.source_geometry_max_partials"));
    try(var mode=SourcePolygonPolicy.bindMode("strict",1)) {assertEquals("strict",System.getProperty("rbt.source_geometry_policy"));}
  }
  @Test void finiteOutcomeBudgetRejectsAndKeepsTheAlreadyRecordedEvidence() throws Exception {
    String policy=System.getProperty("rbt.source_geometry_policy"),mode=System.getProperty("rbt.multipolygon_segments");
    try(var audit=new SourcePolygonPolicy(temporary.resolve("budget.mbtiles"),1,1,1024*1024)) {
      System.setProperty("rbt.source_geometry_policy","repair");System.setProperty("rbt.multipolygon_segments","imposm-recovery");
      RbtMultipolygonAudit.configure(Map.of());var open=List.of(LongArrayList.from(1,2,3));
      var nodes=Map.of(1L,new Coordinate(.1,.1),2L,new Coordinate(.2,.1),3L,new Coordinate(.2,.2));
      assertThrows(RbtSourcePolygonRecovery.UnusablePolygon.class,()->OsmMultipolygon.buildWithMemberPolicy(open,id->nodes.get(id),1,false,open));
      assertThrows(IllegalStateException.class,()->OsmMultipolygon.buildWithMemberPolicy(open,id->nodes.get(id),2,false,open));
      assertEquals(1,audit.report().get("unusablePolygonCount"));
      assertThrows(IllegalStateException.class,()->audit.checkpoint(1,Map.of()));
      assertThrows(IllegalStateException.class,audit::requireComplete);
    } finally {
      if(policy==null)System.clearProperty("rbt.source_geometry_policy");else System.setProperty("rbt.source_geometry_policy",policy);
      if(mode==null)System.clearProperty("rbt.multipolygon_segments");else System.setProperty("rbt.multipolygon_segments",mode);
      RbtMultipolygonAudit.configure(Map.of());
    }
  }
  @Test void aCounterCannotBeClassifiedWithoutMatchingActualSdkEvidence() {
    assertThrows(IllegalArgumentException.class,()->SdkGeometryLosses.from(Map.of("feature_polygon_osm_source_polygon_unusable",1),Map.of("feature_polygon_osm_source_polygon_unusable",2L)));
    assertThrows(IllegalArgumentException.class,()->SdkGeometryLosses.from(Map.of("feature_polygon_unexpected",1),Map.of("feature_polygon_unexpected",1L)));
    assertEquals(Map.of("feature_polygon_unexpected",1L),SdkGeometryLosses.from(Map.of("feature_polygon_unexpected",1,"feature_polygon_osm_source_polygon_unusable",2),Map.of("feature_polygon_osm_source_polygon_unusable",2L)));
  }
  @Test void aMissingSourceStageCheckpointNeverQualifies() throws Exception {
    try(var audit=new SourcePolygonPolicy(temporary.resolve("missing.mbtiles"),1,1,1024*1024)) {
      assertThrows(IllegalStateException.class,audit::requireComplete);
    }
  }
}
