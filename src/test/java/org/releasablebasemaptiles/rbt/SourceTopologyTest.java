package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceTopologyTest {
  @TempDir Path temporary;
  @Test void completeTokyoBoundaryMembersStillHaveFiveUnclosedSourceRings() throws Exception {
    Set<Long> expected = Set.of(8439456L,15820311L,15820312L,18184211L,18184212L);
    Set<Long> observed = java.util.concurrent.ConcurrentHashMap.newKeySet();
    var profile = new com.onthegomap.planetiler.Profile() {
      @Override public void processFeature(com.onthegomap.planetiler.reader.SourceFeature source, com.onthegomap.planetiler.FeatureCollector features) {
        if (source.isPoint()) features.point("diagnostic").setZoomRange(13,13);
        if (source instanceof com.onthegomap.planetiler.reader.osm.OsmSourceFeature<?> osm && osm.originalElement().type()==com.onthegomap.planetiler.reader.osm.OsmElement.Type.RELATION && expected.contains(source.id())) {
          try { source.polygon(); fail("Source boundary should still be open: "+source.id()); }
          catch (com.onthegomap.planetiler.geo.GeometryException e) {
            assertTrue(e.getMessage().contains("no rings to process after fixing")); observed.add(source.id());
          }
        }
      }
    };
    com.onthegomap.planetiler.Planetiler.create(com.onthegomap.planetiler.config.Arguments.fromArgs("--bounds=139.2,35.2,140.25,36.15","--threads=2","--minzoom=13","--maxzoom=13","--tmpdir="+temporary.resolve("work")))
      .setProfile(profile).addOsmSource("osm",Path.of("src/test/resources/fixtures/tokyo-open-boundaries.osm.pbf")).setOutput(temporary.resolve("diagnostic.mbtiles")).run();
    assertEquals(expected,observed);
  }
}
