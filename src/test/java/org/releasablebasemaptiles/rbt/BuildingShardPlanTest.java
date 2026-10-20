package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.config.Bounds;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Envelope;

class BuildingShardPlanTest {
  @TempDir Path directory;
  final ObjectMapper json=new ObjectMapper();
  @Test void globalPlanOwnsAllWorldCellsAndReadsWrappedAndPolarBuffers() throws Exception {
    JsonNode plan=json.valueToTree(BuildingShardPlan.create(null,4,11,13,8));
    assertEquals(256,plan.path("jobs").size());var owners=new HashSet<String>();
    for(var job:plan.path("jobs"))assertTrue(owners.add(job.path("owner").toString()));
    for(int z=11;z<=13;z++)assertEquals(1<<z,plan.path("tileRanges").path(Integer.toString(z)).path("maxX").asInt());
    var corner=plan.path("jobs").get(0);assertEquals("z4_x0_y0",corner.path("id").asText());assertTrue(corner.path("wrappedSelection").asBoolean());
    Path file=directory.resolve("selection.json");json.writeValue(file.toFile(),corner.path("selection"));
    var selection=BuildingSelection.load(file);var factory=GeoUtils.JTS_FACTORY;
    assertTrue(selection.geometry().covers(factory.createPoint(new org.locationtech.jts.geom.Coordinate(179.999,84))));
    assertTrue(selection.geometry().covers(factory.createPoint(new org.locationtech.jts.geom.Coordinate(-179.999,84))));
    assertFalse(selection.geometry().covers(factory.createPoint(new org.locationtech.jts.geom.Coordinate(170,84))));
    assertTrue(selection.geometry().getEnvelopeInternal().getMaxY()>GeoUtils.WORLD_LAT_LON_BOUNDS.getMaxY());
    selection.verifyUnchanged();Files.writeString(file,"{}");assertThrows(IllegalArgumentException.class,selection::verifyUnchanged);
  }
  @Test void adjacentOwnedCellsReadBothSidesOfTheirSharedBoundary() throws Exception {
    JsonNode plan=json.valueToTree(BuildingShardPlan.create(new Envelope(4.38,4.41,51.93,51.96),11,11,13,8));
    assertTrue(plan.path("jobs").size()>=2);
    double boundary=GeoUtils.getWorldLon(1049d/2048);
    JsonNode left=null,right=null;
    for(var job:plan.path("jobs")) {
      if(job.path("owner").get(1).asInt()==1048)left=job;
      if(job.path("owner").get(1).asInt()==1049)right=job;
    }
    assertNotNull(left);assertNotNull(right);
    assertTrue(left.path("processingBounds").get(2).asDouble()>boundary);
    assertTrue(right.path("processingBounds").get(0).asDouble()<boundary);
  }
  @Test void exactSdkExtentsHaveOneOwnerAcrossFloatingPointBoundaryCases() {
    double boundary=GeoUtils.getWorldLat(677d/2048);
    for(double north:new double[]{boundary,Math.nextDown(boundary),Math.nextUp(boundary),51.96}) {
      var parent=new Envelope(4.38,4.41,51.90,north);
      JsonNode plan=json.valueToTree(BuildingShardPlan.create(parent,10,11,13,8));
      var owners=new HashSet<String>();for(var job:plan.path("jobs"))owners.add(job.path("owner").get(1).asInt()+":"+job.path("owner").get(2).asInt());
      var sdk=new Bounds(parent).tileExtents();
      for(int z=11;z<=13;z++) {
        var extent=sdk.getForZoom(z);int factor=1<<(z-10);
        assertEquals(extent.minY(),plan.path("tileRanges").path(Integer.toString(z)).path("minY").asInt());
        for(int x=extent.minX();x<extent.maxX();x++)for(int y=extent.minY();y<extent.maxY();y++)assertTrue(owners.contains(x/factor+":"+y/factor));
      }
    }
  }
  @Test void oversizedPlansAndInsufficientHalosAreRejected() {
    assertThrows(IllegalArgumentException.class,()->BuildingShardPlan.create(null,11,11,13,8));
    assertThrows(IllegalArgumentException.class,()->BuildingShardPlan.create(null,4,11,13,5));
    assertThrows(IllegalArgumentException.class,()->BuildingShardPlan.create(null,12,11,13,8));
  }
}
