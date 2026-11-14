package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.carrotsearch.hppc.LongArrayList;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.RbtNodeCoordinates;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.osm.OsmMultipolygon;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.io.WKBReader;

class ImposmGeographicGapTest {
  @Test void recoveredPlanetRelationMatchesActualOriginalImport() throws Exception {
    var fixture = new ObjectMapper().readTree(Path.of("src/test/resources/fixtures/planet-gap-recovery-11909726.json").toFile());
    var nodes = new HashMap<Long,Coordinate>();
    for (var n : fixture.path("nodes")) {
      long encoded = RbtNodeCoordinates.encode(n.path("lon").asDouble(), n.path("lat").asDouble());
      nodes.put(n.path("id").asLong(), new Coordinate(RbtNodeCoordinates.worldX(encoded), RbtNodeCoordinates.worldY(encoded)));
    }
    var ways = new HashMap<Long,LongArrayList>();
    for (var w : fixture.path("ways")) {
      var refs = new LongArrayList(); for (var n : w.path("refs")) refs.add(n.asLong());
      ways.put(w.path("id").asLong(), refs);
    }
    var expected = GeoUtils.latLonToWorldCoords(new WKBReader().read(WKBReader.hexToBytes(fixture.path("originalImport").path("ewkbHex").asText())));
    String prior = System.getProperty("rbt.multipolygon_segments");
    try {
      for (String mode : List.of("imposm", "imposm-recovery")) {
        System.setProperty("rbt.multipolygon_segments", mode);
        var members = new ArrayList<LongArrayList>();
        for (var m : fixture.path("relation").path("members")) if (m.path("type").asText().equals("w")) members.add(new LongArrayList(ways.get(m.path("ref").asLong())));
        var actual = OsmMultipolygon.buildWithMemberPolicy(members, id -> new Coordinate(nodes.get(id)), 11909726, false);
        assertEquals(79, actual.getNumPoints(), mode);
        assertTrue(expected.norm().equalsExact(actual.norm(), 1e-14), mode);
      }
    } finally { restore(prior); }
  }

  @Test void geographicGapClosesAtHighLatitudeWhileDefaultSdkRemainsUnchanged() throws Exception {
    String prior = System.getProperty("rbt.multipolygon_segments");
    var coordinates = new Coordinate[]{world(10,60), world(10.01,60), world(10.01,60.01), world(10,60.01), world(10,60.0000007)};
    try {
      System.setProperty("rbt.multipolygon_segments", "planetiler");
      assertThrows(Exception.class, () -> OsmMultipolygon.buildWithMemberPolicy(ring(), id -> coordinates[(int)id-1].copy(), 901, false));
      System.setProperty("rbt.multipolygon_segments", "imposm");
      assertEquals(5, OsmMultipolygon.buildWithMemberPolicy(ring(), id -> coordinates[(int)id-1].copy(), 901, false).getNumPoints());
    } finally { restore(prior); }
  }

  @Test void geographicGapAboveOriginalThresholdIsRejected() {
    String prior = System.getProperty("rbt.multipolygon_segments");
    var coordinates = new Coordinate[]{world(10,60), world(10.01,60), world(10.01,60.01), world(10,60.01), world(10,60.0000013)};
    try {
      System.setProperty("rbt.multipolygon_segments", "imposm");
      assertThrows(Exception.class, () -> OsmMultipolygon.buildWithMemberPolicy(ring(), id -> coordinates[(int)id-1].copy(), 902, false));
    } finally { restore(prior); }
  }
  private static List<LongArrayList> ring() { return List.of(LongArrayList.from(1,2,3,4,5)); }
  private static Coordinate world(double x,double y) { return new Coordinate(GeoUtils.getWorldX(x),GeoUtils.getWorldY(y)); }
  private static void restore(String prior) { if (prior==null) System.clearProperty("rbt.multipolygon_segments"); else System.setProperty("rbt.multipolygon_segments",prior); }
}
