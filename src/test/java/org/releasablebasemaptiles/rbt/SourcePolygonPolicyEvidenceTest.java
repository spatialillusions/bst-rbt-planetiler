package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.carrotsearch.hppc.LongArrayList;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.RbtMultipolygonAudit;
import com.onthegomap.planetiler.reader.osm.OsmMultipolygon;
import com.onthegomap.planetiler.reader.osm.RbtSourcePolygonRecovery;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.locationtech.jts.geom.Coordinate;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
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

  @Test void aRetryKeepsPriorEvidenceAndAcceptsOnlyTheNewAttemptSeal() throws Exception {
    var json=new ObjectMapper();
    Path root=temporary.toRealPath();
    Path archive=root.resolve("output.pmtiles");
    Path build=root.resolve("output.pmtiles.build.json");
    Path source=Files.writeString(root.resolve("source.osm.pbf"),"source");
    String sha="a".repeat(64);
    Path legacy=Files.writeString(Path.of(archive+".source-geometry.jsonl"),"legacy");
    Path first=newAttempt(root);
    Path retry=newAttempt(root);
    var outputs=json.createArrayNode().add(archive.toString()).add(build.toString());
    var manifest=json.createObjectNode().put("sourceGeometryPolicyMode","repair").put("osmPbfSourceRead",true)
      .put("input",source.toString()).put("inputBytes",Files.size(source)).put("osmSourceSha256",sha);
    String property=SourcePolygonPolicy.MANAGED_ATTEMPT_PROPERTY;
    String previous=System.getProperty(property);
    try {
      System.setProperty(property,first.toString());
      try(var audit=new SourcePolygonPolicy(archive,1,1,1024*1024)) {
        audit.bindProvenance(source,sha,"test-profile");
        SourcePolygonPolicy.recordUnusable(1);
        audit.checkpoint(0,Map.of());
        manifest.set("sourceGeometryPolicy",json.valueToTree(audit.report()));
      }
      json.writeValue(build.toFile(),manifest);
      assertThrows(IOException.class,()->ProducerRun.managedSourceEvidence(retry,outputs));
      assertThrows(IllegalArgumentException.class,()->new SourcePolygonPolicy(archive,1,1,1024*1024));

      System.setProperty(property,retry.toString());
      try(var audit=new SourcePolygonPolicy(archive,1,1,1024*1024)) {
        audit.bindProvenance(source,sha,"test-profile");
        SourcePolygonPolicy.recordUnusable(2);
        audit.checkpoint(0,Map.of());
        manifest.set("sourceGeometryPolicy",json.valueToTree(audit.report()));
      }
      json.writeValue(build.toFile(),manifest);
      var evidence=ProducerRun.managedSourceEvidence(retry,outputs);
      assertEquals("complete-source-stage",evidence.get("status"));
      var accepted=json.createObjectNode().put("sourceGeometryAttempt",retry.toString());
      accepted.set("sourceGeometryEvidence",json.valueToTree(evidence));
      assertDoesNotThrow(()->ProducerRun.verifyManagedSourceEvidence(accepted,outputs));
      assertEquals("legacy",Files.readString(legacy));
      assertTrue(Files.size(first.resolve("source-geometry/source-geometry.jsonl"))>0);
      Path journal=retry.resolve("source-geometry/source-geometry.jsonl");
      var modified=Files.getLastModifiedTime(journal);
      Files.writeString(journal," ".repeat(Math.toIntExact(Files.size(journal))));
      Files.setLastModifiedTime(journal,modified);
      assertThrows(IOException.class,()->ProducerRun.verifyManagedSourceEvidence(accepted,outputs));

      System.setProperty(property,Files.createDirectory(root.resolve("foreign")).toString());
      assertThrows(IOException.class,()->new SourcePolygonPolicy(archive,1,1,1024*1024));
    } finally {
      if(previous==null)System.clearProperty(property);else System.setProperty(property,previous);
    }
  }

  @Test void managedStrictAndNonOsmBuildsRetainTheirNoAuditPolicy() throws Exception {
    var json=new ObjectMapper();
    Path root=temporary.toRealPath();
    Path archive=root.resolve("output.pmtiles");
    Path build=root.resolve("output.pmtiles.build.json");
    var outputs=json.createArrayNode().add(archive.toString()).add(build.toString());
    Path attempt=newAttempt(root);
    for (String mode : List.of("strict","repair")) {
      boolean readsOsm=mode.equals("strict");
      var manifest=json.createObjectNode().put("sourceGeometryPolicyMode",mode).put("osmPbfSourceRead",readsOsm);
      manifest.putObject("sourceGeometryPolicy").put("policy",mode).put("osmAuditRequired",false);
      json.writeValue(build.toFile(),manifest);
      assertEquals(Map.of("policy",mode,"osmPbfSourceRead",readsOsm,"status","audit-not-required"),
        ProducerRun.managedSourceEvidence(attempt,outputs));
    }
  }

  private static Path newAttempt(Path root) throws IOException {
    Path attempt=root.resolve("supervision/steps/render-pmtiles/attempt-"+UUID.randomUUID());
    Files.createDirectories(attempt.resolve(SourcePolygonPolicy.EVIDENCE_DIRECTORY));
    return attempt;
  }
}
