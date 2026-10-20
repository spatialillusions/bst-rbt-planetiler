package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceTopologyTest {
  @TempDir Path temporary;
  @Test void completeTokyoBoundaryMembersStillHaveFiveUnclosedSourceRings() throws Exception {
    checkUnclosed("tokyo-open-boundaries.osm.pbf","139.2,35.2,140.25,36.15",Set.of(8439456L,15820311L,15820312L,18184211L,18184212L));
  }
  @Test void completeWashingtonBuildingsHaveTwoUnclosedSourceRings() throws Exception {
    checkUnclosed("washington-open-buildings.osm.pbf","-77.7,38.4,-76.3,39.5",Set.of(21393188L,21393190L));
  }
  private void checkUnclosed(String fixture,String bounds,Set<Long> expected) throws Exception {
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
    com.onthegomap.planetiler.Planetiler.create(com.onthegomap.planetiler.config.Arguments.fromArgs("--bounds="+bounds,"--threads=2","--minzoom=13","--maxzoom=13","--tmpdir="+temporary.resolve("work")))
      .setProfile(profile).addOsmSource("osm",Path.of("src/test/resources/fixtures",fixture)).setOutput(temporary.resolve("diagnostic.mbtiles")).run();
    assertEquals(expected,observed);
  }
  @Test void utilitySelectionDoesNotAssembleOrdinaryBuildingsThatCannotProduceOutput() throws Exception {
    var delegate=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm"),"reference-2026-09"),Set.of("utility_point","radar_label"));
    var profile=new com.onthegomap.planetiler.Profile() {
      @Override public void processFeature(com.onthegomap.planetiler.reader.SourceFeature source,com.onthegomap.planetiler.FeatureCollector features) {
        delegate.processFeature(source,features);
        if(source.isPoint())features.point("diagnostic").setZoomRange(13,13);
      }
    };
    com.onthegomap.planetiler.Planetiler.create(com.onthegomap.planetiler.config.Arguments.fromArgs("--bounds=-77.7,38.4,-76.3,39.5","--threads=2","--minzoom=13","--maxzoom=13","--tmpdir="+temporary.resolve("utility-work")))
      .setProfile(profile).addOsmSource("osm",Path.of("src/test/resources/fixtures/washington-open-buildings.osm.pbf")).setOutput(temporary.resolve("utility.mbtiles")).run();
    assertEquals(0,delegate.processingFailures());assertTrue(delegate.failureExamples().isEmpty());
    assertTrue(org.releasablebasemaptiles.rbt.layers.UtilityRules.buildingEligible(java.util.Map.of("man_made","water_tower")));
    assertFalse(org.releasablebasemaptiles.rbt.layers.UtilityRules.buildingEligible(java.util.Map.of("building","yes")));
  }
}
