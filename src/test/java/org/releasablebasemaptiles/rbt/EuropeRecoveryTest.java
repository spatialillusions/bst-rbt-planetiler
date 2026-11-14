package org.releasablebasemaptiles.rbt;
import com.fasterxml.jackson.databind.*;
import com.carrotsearch.hppc.LongArrayList;
import com.onthegomap.planetiler.*;
import com.onthegomap.planetiler.reader.osm.*;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.WKBReader;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
class EuropeRecoveryTest {
 @AfterEach void reset(){System.clearProperty("rbt.multipolygon_segments");System.clearProperty("rbt.node_coordinates");System.clearProperty("rbt.experimental_normalized_graph_keys");RbtMultipolygonAudit.configure(Map.of());}
 @Test void originalSameInputFailureAndPartialGeometries() throws Exception {
  var graph=new ObjectMapper().readTree(getClass().getResourceAsStream("/fixtures/europe-recovery-expected.json"));
  System.setProperty("rbt.multipolygon_segments","imposm-recovery");System.setProperty("rbt.node_coordinates","imposm");System.setProperty("rbt.experimental_normalized_graph_keys","true");
  var nodes=new HashMap<Long,Coordinate>();for(var n:graph.path("nodes")){long e=RbtNodeCoordinates.encode(n.path("lon").asDouble(),n.path("lat").asDouble());nodes.put(n.path("id").asLong(),new Coordinate(RbtNodeCoordinates.worldX(e),RbtNodeCoordinates.worldY(e)));}
  var ways=new HashMap<Long,LongArrayList>();for(var w:graph.path("ways")){var refs=new LongArrayList();for(var n:w.path("refs"))refs.add(n.asLong());ways.put(w.path("id").asLong(),refs);}
  int count=0;
  for(var relation:graph.path("relations")){
   long id=relation.path("id").asLong();var rings=new ArrayList<LongArrayList>();var original=new ArrayList<LongArrayList>();var seen=new HashSet<Long>();boolean duplicates=false;RbtMultipolygonAudit.configure(Map.of());
   for(var m:relation.path("members"))if(m.path("type").asText().equals("w")){long ref=m.path("ref").asLong();original.add(new LongArrayList(ways.get(ref)));if(seen.add(ref))rings.add(new LongArrayList(ways.get(ref)));else duplicates=true;}
   Geometry actual=OsmMultipolygon.buildWithMemberPolicy(rings,n->new Coordinate(nodes.get(n)),id,duplicates,original);
   Geometry expected=GeoUtils.latLonToWorldCoords(new WKBReader().read(WKBReader.hexToBytes(graph.path("expected").path(Long.toString(id)).asText())));
   assertTrue(actual.norm().equalsExact(expected.norm(),1e-14),"Original importer geometry differs: "+id);assertFalse(actual.isEmpty());assertTrue(GeoUtils.worldToLatLonCoords(actual).isValid());count++;
  }
  assertEquals(5,count);
 }
 @Test void probeDoesNotPublishDiscardedLegacyDiagnostic(){RbtMultipolygonAudit.configure(Map.of());RbtMultipolygonAudit.beginProbe();RbtMultipolygonAudit.record(123,1,2);assertTrue(RbtMultipolygonAudit.endProbe());assertTrue(RbtMultipolygonAudit.snapshot().isEmpty());RbtMultipolygonAudit.record(456,1,2);assertEquals(1,RbtMultipolygonAudit.snapshot().size());}
}
