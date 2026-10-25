package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.carrotsearch.hppc.LongArrayList;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.RbtMultipolygonAudit;
import com.onthegomap.planetiler.RbtNodeCoordinates;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.osm.OsmMultipolygon;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.io.WKBReader;

class EuropeDamPartialRingsTest {
  @Test void damContextRetainsTheOriginalNormalImportPolygonAndTheOpenRingDiagnostic() throws Exception {
    var fixture=new ObjectMapper().readTree(Path.of("src/test/resources/fixtures/europe-dam-partial-rings-imposm.json").toFile());
    var nodes=new HashMap<Long,Coordinate>();
    for(var node:fixture.path("nodes")) {
      long encoded=RbtNodeCoordinates.encode(node.path("lon").asDouble(),node.path("lat").asDouble());
      nodes.put(node.path("id").asLong(),new Coordinate(RbtNodeCoordinates.worldX(encoded),RbtNodeCoordinates.worldY(encoded)));
    }
    var ways=new HashMap<Long,LongArrayList>();
    for(var way:fixture.path("ways")){var refs=new LongArrayList();for(var ref:way.path("refs"))refs.add(ref.asLong());ways.put(way.path("id").asLong(),refs);}
    var relation=fixture.path("relations").get(0);long id=relation.path("id").asLong();assertEquals(19671106,id);
    var expected=new WKBReader().read(WKBReader.hexToBytes(relation.path("expectedEwkbHex4326").asText()));
    String previous=System.getProperty("rbt.multipolygon_segments");
    try {
      for(String mode:new String[]{"planetiler","imposm"})for(boolean reviewed:new boolean[]{false,true}) {
        System.setProperty("rbt.multipolygon_segments",mode);
        RbtMultipolygonAudit.configure(reviewed?Map.of(id,"4 closed rings"):Map.of());
        var members=new ArrayList<LongArrayList>();for(var member:relation.path("members"))members.add(new LongArrayList(ways.get(member.path("ref").asLong())));
        var assembled=OsmMultipolygon.build(members,ref->new Coordinate(nodes.get(ref)),id);
        // PrepareDamContext's actual repair is performed in geographic coordinates.
        var actual=GeometryFixer.fix(GeoUtils.worldToLatLonCoords(assembled));
        assertTrue(actual.isValid());assertFalse(actual.isEmpty());assertEquals(27,actual.getNumPoints(),mode);
        assertTrue(GeoUtils.latLonToWorldCoords(expected).norm().equalsExact(GeoUtils.latLonToWorldCoords(actual).norm(),1e-14),mode+" differs from original normal import");
        var diagnostics=RbtMultipolygonAudit.snapshot();assertEquals(1,diagnostics.size());var diagnostic=diagnostics.getFirst();
        assertEquals(id,diagnostic.get("id"));assertEquals(4,diagnostic.get("closedRings"));assertEquals(1,diagnostic.get("unclosedRings"));assertEquals(reviewed,diagnostic.get("reviewed"));
      }
    } finally {
      RbtMultipolygonAudit.configure(Map.of());
      if(previous==null)System.clearProperty("rbt.multipolygon_segments");else System.setProperty("rbt.multipolygon_segments",previous);
    }
  }
}
