package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.carrotsearch.hppc.LongArrayList;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.RbtNodeCoordinates;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.osm.OsmMultipolygon;
import com.onthegomap.planetiler.reader.osm.OsmReader;
import com.onthegomap.planetiler.reader.osm.RbtImposmSegments;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.io.WKBReader;

class ImposmSegmentsTest {
  @TempDir Path temporary;
  @Test void nativeRingStartPreservesTheIndependentOriginalSqlSimplificationCascade() throws Exception {
    var json=new ObjectMapper();var raw=json.readTree(Path.of("src/test/resources/fixtures/landcover-duplicate-edges-imposm.json").toFile());
    var sql=json.readTree(Path.of("src/test/resources/fixtures/landcover-duplicate-edges-sql.json").toFile());
    var nodes=new HashMap<Long,Coordinate>();var ways=new HashMap<Long,LongArrayList>();
    for(var node:raw.path("nodes")) {
      long encoded=RbtNodeCoordinates.encode(node.path("lon").asDouble(),node.path("lat").asDouble());
      nodes.put(node.path("id").asLong(),new Coordinate(RbtNodeCoordinates.worldX(encoded),RbtNodeCoordinates.worldY(encoded)));
    }
    for(var way:raw.path("ways")) { var ids=new LongArrayList();for(var id:way.path("refs"))ids.add(id.asLong());ways.put(way.path("id").asLong(),ids); }
    String before=System.getProperty("rbt.multipolygon_segments");
    try {
      System.setProperty("rbt.multipolygon_segments","imposm");
      var relation=raw.path("relations").get(1);assertEquals(21409253,relation.path("id").asLong());
      var members=new ArrayList<LongArrayList>();for(var member:relation.path("members"))members.add(new LongArrayList(ways.get(member.path("ref").asLong())));
      var shape=OsmMultipolygon.build(members,id->new Coordinate(nodes.get(id)),relation.path("id").asLong());
      var source=com.onthegomap.planetiler.reader.SimpleFeature.create(GeoUtils.worldToLatLonCoords(shape),java.util.Map.of("landuse","orchard"),"osm","",-21409253);
      var collectors=new com.onthegomap.planetiler.FeatureCollector.Factory(com.onthegomap.planetiler.config.PlanetilerConfig.defaults(),com.onthegomap.planetiler.stats.Stats.inMemory());
      int[] count={0};
      org.releasablebasemaptiles.rbt.layers.LandcoverLayers.process(source,collectors.get(source),new OsmMappings(Path.of("vendor/rbt-schema/import/osm"),"upstream"),java.util.Set.of("landcover_polygon"),
        (layer,feature,collector,attrs,geometry)->{
          int zoom=((Number)attrs.get("z_level")).intValue();com.fasterxml.jackson.databind.JsonNode expected=null;
          for(var row:sql.path("rows").path("landcover_polygon"))if(row.path("subclass").asText().equals("orchard")&&row.path("zoom").asInt()==zoom)expected=row;
          assertNotNull(expected,"Unexpected cascade zoom "+zoom);count[0]++;
          assertEquals(Integer.parseUnsignedInt(expected.path("areaFloat32Hex").asText(),16),Float.floatToRawIntBits(((Number)attrs.get("area")).floatValue()),"Original SQL area differs at z"+zoom);
          try {
            var nativeShape=GeoUtils.latLonToWorldCoords(new WKBReader().read(WKBReader.hexToBytes(expected.path("ewkbHex").asText())));
            assertEquals(nativeShape.getNumPoints(),geometry.getNumPoints());
            assertTrue(nativeShape.norm().equalsExact(geometry.norm(),1e-14),"Original SQL geometry differs at z"+zoom);
          } catch(org.locationtech.jts.io.ParseException e) { throw new AssertionError(e); }
        });
      assertEquals(3,count[0]);
    } finally { if(before==null)System.clearProperty("rbt.multipolygon_segments");else System.setProperty("rbt.multipolygon_segments",before); }
  }
  @Test void completePbfReaderPreservesDuplicateMemberOccurrencesInThePilot() throws Exception {
    String before=System.getProperty("rbt.multipolygon_segments");
    try {
    Path output=temporary.resolve("duplicate-members.mbtiles");
    RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/landcover-duplicate-edges.osm.pbf",
      "--output="+output,"--layers=landcover_polygon,landcover_label","--bounds=world","--minzoom=13","--maxzoom=13",
      "--threads=2","--tag-compatibility=upstream","--multipolygon-segments=imposm-duplicates"});
    var state=new ObjectMapper().readTree(Path.of(output+".build.json").toFile());
    assertEquals("partial-development",state.path("status").asText());
    assertEquals(0,state.path("processingFailures").asInt());
    assertEquals(0,state.path("sdkGeometryFailureCount").asInt());
    assertTrue(state.path("diagnosedSourceGeometryFailures").isEmpty());
    assertTrue(state.path("partialSourceGeometryAudit").isEmpty());
    var qa=ValidateArchive.scan(output,new LayerContract(Path.of("config/layer-contract.json")));
    assertEquals("pass",qa.get("status"));assertTrue(((Number)qa.get("features")).longValue()>0);
    } finally { if(before==null)System.clearProperty("rbt.multipolygon_segments");else System.setProperty("rbt.multipolygon_segments",before); }
  }
  @Test void originalDatabasePolygonsAreRecoveredFromTheSameCompleteRawNodeAndMemberSequences() throws Exception {
    var fixture = new ObjectMapper().readTree(Path.of("src/test/resources/fixtures/landcover-duplicate-edges-imposm.json").toFile());
    var nodes = new HashMap<Long,Coordinate>();
    for (var node : fixture.path("nodes")) {
      long encoded = RbtNodeCoordinates.encode(node.path("lon").asDouble(),node.path("lat").asDouble());
      nodes.put(node.path("id").asLong(),new Coordinate(RbtNodeCoordinates.worldX(encoded),RbtNodeCoordinates.worldY(encoded)));
    }
    var ways = new HashMap<Long,LongArrayList>();
    for (var way : fixture.path("ways")) {
      var ids = new LongArrayList(); for (var id : way.path("refs")) ids.add(id.asLong()); ways.put(way.path("id").asLong(),ids);
    }
    OsmReader.NodeLocationProvider locations = id -> new Coordinate(nodes.get(id));
    String before = System.getProperty("rbt.multipolygon_segments");
    try {
      for (var relation : fixture.path("relations")) {
        var members = new ArrayList<LongArrayList>();
        for (var member : relation.path("members")) members.add(new LongArrayList(ways.get(member.path("ref").asLong())));
        System.setProperty("rbt.multipolygon_segments","imposm");
        var actual = OsmMultipolygon.build(members,locations,relation.path("id").asLong());
        var expected = GeoUtils.latLonToWorldCoords(new WKBReader().read(WKBReader.hexToBytes(relation.path("expectedEwkbHex4326").asText())));
        assertTrue(actual.isValid(),"Recovered source polygon is invalid: "+relation.path("id"));
        assertFalse(actual.isEmpty());
        assertEquals(expected.getNumPoints(),actual.getNumPoints());
        assertTrue(expected.equalsNorm(actual) || expected.norm().equalsExact(actual.norm(),1e-14),
          "Original import geometry differs for "+relation.path("id")+" expected="+expected+" actual="+actual);
      }
    } finally { if(before==null)System.clearProperty("rbt.multipolygon_segments");else System.setProperty("rbt.multipolygon_segments",before); }
  }

  @Test void repeatedEndpointsDeduplicateByIdentityWithoutMutatingCallerArrays() {
    var input = List.of(LongArrayList.from(1,2,3),LongArrayList.from(3,4,1),LongArrayList.from(1,5,6));
    var before = input.stream().map(LongArrayList::toArray).toList();
    var joined = RbtImposmSegments.connect(input);
    assertEquals(1,joined.size());
    assertArrayEquals(new long[]{1,2,3,4,1,5,6},joined.getFirst().toArray());
    for(int i=0;i<input.size();i++)assertArrayEquals(before.get(i),input.get(i).toArray());
  }

  @Test void shortFragmentsAndClosedRingsRemainDistinctAndBudgetIsEnforced() {
    var input=List.of(LongArrayList.from(1,2,3,1),LongArrayList.from(5,6),LongArrayList.from(9));
    var result=RbtImposmSegments.connect(input);assertEquals(2,result.size());
    assertArrayEquals(new long[]{1,2,3,1},result.getFirst().toArray());
    assertThrows(IllegalArgumentException.class,()->RbtImposmSegments.connect(List.of(LongArrayList.from(new long[2_000_001]))));
  }
}
