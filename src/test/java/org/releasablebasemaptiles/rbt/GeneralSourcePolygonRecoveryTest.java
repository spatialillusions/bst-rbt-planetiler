package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.carrotsearch.hppc.LongArrayList;
import com.onthegomap.planetiler.RbtMultipolygonAudit;
import com.onthegomap.planetiler.geo.GeometryException;
import com.onthegomap.planetiler.reader.osm.OsmMultipolygon;
import com.onthegomap.planetiler.reader.osm.OsmReader;
import com.onthegomap.planetiler.reader.osm.RbtSourcePolygonRecovery;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;

class GeneralSourcePolygonRecoveryTest {
  private String oldPolicy, oldMode;
  private final Map<Long,Coordinate> points=Map.of(
    1L,new Coordinate(.1,.1),2L,new Coordinate(.2,.1),
    3L,new Coordinate(.2,.2),4L,new Coordinate(.1,.2),
    5L,new Coordinate(.5,.5),6L,new Coordinate(.6,.5),7L,new Coordinate(.6,.6));
  private final OsmReader.NodeLocationProvider nodes=id->{
    if(!points.containsKey(id))throw new IllegalArgumentException("Missing test node "+id);
    return new Coordinate(points.get(id));
  };
  @BeforeEach void configure() {
    oldPolicy=System.getProperty("rbt.source_geometry_policy");oldMode=System.getProperty("rbt.multipolygon_segments");
    System.setProperty("rbt.source_geometry_policy","repair");System.setProperty("rbt.multipolygon_segments","imposm-recovery");
    RbtMultipolygonAudit.configure(Map.of());
  }
  @AfterEach void restore() {
    if(oldPolicy==null)System.clearProperty("rbt.source_geometry_policy");else System.setProperty("rbt.source_geometry_policy",oldPolicy);
    if(oldMode==null)System.clearProperty("rbt.multipolygon_segments");else System.setProperty("rbt.multipolygon_segments",oldMode);
    RbtMultipolygonAudit.configure(Map.of());
  }
  @Test void unseenRelationIdsReceiveTheSameTypedCompleteSourceOutcome() {
    var open=List.of(LongArrayList.from(1,2,3));
    for(long id:List.of(1L,999_888_777L)) {
      var failure=assertThrows(RbtSourcePolygonRecovery.UnusablePolygon.class,
        ()->OsmMultipolygon.buildWithMemberPolicy(open,nodes,id,false,open));
      assertEquals(id,failure.relationId());assertEquals("osm_source_polygon_unusable",failure.stat());
      assertEquals(2,failure.getSuppressed().length);
    }
  }
  @Test void keepsAValidIslandWithoutDrawingAnEdgeAcrossTheOpenFragment() throws Exception {
    var source=List.of(LongArrayList.from(1,2,3,4,1),LongArrayList.from(5,6,7));
    var shape=OsmMultipolygon.buildWithMemberPolicy(source,nodes,42,false,source);
    assertEquals(.01,shape.getArea(),1e-12);assertTrue(shape.isValid());
    assertEquals(.2,shape.getEnvelopeInternal().getMaxX(),1e-12);
    var audit=RbtMultipolygonAudit.snapshot().getFirst();
    assertEquals(1,audit.get("closedRings"));assertEquals(1,audit.get("unclosedRings"));
    assertEquals(true,audit.get("handledByPolicy"));assertEquals(false,audit.get("reviewed"));
  }
  @Test void missingIntermediateNodesInDiscardedFragmentsRemainFatal() {
    var source=List.of(LongArrayList.from(1,999,3));
    var failure=assertThrows(IllegalArgumentException.class,
      ()->OsmMultipolygon.buildWithMemberPolicy(source,nodes,57,false,source));
    assertTrue(failure.getMessage().contains("Missing test node"));
  }
  @Test void aProgrammingFailureIsNeverConvertedIntoAnUnusableSourceOutcome() {
    var source=List.of(LongArrayList.from(1,2,3));
    assertThrows(IllegalStateException.class,()->RbtSourcePolygonRecovery.build(source,source,nodes,77,false,
      (members,imposm)->{throw new IllegalStateException("injected assembly defect");}));
  }
  @Test void otherGeometryFailuresRemainFailures() {
    var source=List.of(LongArrayList.from(1,2,3));
    var failure=assertThrows(GeometryException.class,()->RbtSourcePolygonRecovery.build(source,source,nodes,78,false,
      (members,imposm)->{throw new GeometryException("unexpected_topology_failure","injected defect");}));
    assertFalse(failure instanceof RbtSourcePolygonRecovery.UnusablePolygon);
  }
  @Test void validSplitReversedSegmentsStayWholeAndDoNotPublishPartialAudit() throws Exception {
    var source=List.of(LongArrayList.from(1,2,3),LongArrayList.from(1,4,3));
    var shape=OsmMultipolygon.buildWithMemberPolicy(source,nodes,99,false,source);
    assertEquals(.01,shape.getArea(),1e-12);assertTrue(shape.isValid());
    assertTrue(RbtMultipolygonAudit.snapshot().isEmpty());
  }
  @Test void aSelfIntersectingClosedRingMustBeRepairedBeforeItCanTakeTheFastPath() throws Exception {
    var source=List.of(LongArrayList.from(1,3,4,2,1));
    var shape=OsmMultipolygon.buildWithMemberPolicy(source,nodes,100,false,source);
    assertTrue(shape.isValid());assertFalse(shape.isEmpty());
    assertTrue(shape.getArea()>0);assertTrue(RbtMultipolygonAudit.snapshot().isEmpty());
  }
}
