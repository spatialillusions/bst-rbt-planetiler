package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;

class UntaggedNodeDispatchTest {
  private List<FeatureCollector.Feature> process(SourceFeature source) throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),
      new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), RbtProfile.IMPLEMENTED);
    var collector = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory()).get(source);
    profile.processFeature(source, collector);
    assertEquals(0, profile.processingFailures());
    return StreamSupport.stream(collector.spliterator(), false).toList();
  }

  @Test void untaggedOsmPointDoesNotMaterializeTagsOrRequestGeometry() throws Exception {
    // Fail if the profile falls through to OsmTagFilter.prepare or a handler.
    // Point eligibility is tag-based; this shortcut must avoid that work even
    // with every output layer enabled, without touching the pass1 node cache.
    Map<String,Object> tags = new AbstractMap<>() {
      @Override public boolean isEmpty() { return true; }
      @Override public Set<Entry<String,Object>> entrySet() { throw new AssertionError("No tag materialization for untagged nodes"); }
    };
    var source = new SourceFeature(tags, "osm", "", null, 123) {
      @Override public Geometry worldGeometry() { throw new AssertionError("No node geometry requested"); }
      @Override public Geometry latLonGeometry() { throw new AssertionError("No node geometry requested"); }
      @Override public boolean isPoint() { return true; }
      @Override public boolean canBeLine() { return false; }
      @Override public boolean canBePolygon() { return false; }
    };
    assertTrue(process(source).isEmpty());
  }

  @Test void taggedOsmPointsAndUntaggedAuxiliaryPointsRemainEligible() throws Exception {
    var point = GeoUtils.JTS_FACTORY.createPoint(new Coordinate(18, 59));
    var tagged = SimpleFeature.createFakeOsmFeature(point,
      Map.of("amenity", "hospital", "name", "Clinic"), "osm", "", 123, List.of());
    var pois = process(tagged).stream().filter(f -> f.getLayer().equals("poi_point")).toList();
    assertEquals(1, pois.size());
    assertEquals("Clinic", pois.getFirst().getAttrsAtZoom(13).get("name"));
    var auxiliary = SimpleFeature.create(point, Map.of(), "admin_adm1_label", "", 456);
    var admin = process(auxiliary);
    assertEquals(1, admin.size());
    assertEquals("adm1_label", admin.getFirst().getLayer());
    assertTrue(admin.getFirst().getGeometry().isValid());
  }
}
