package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.layers.AirportRules;
import org.releasablebasemaptiles.rbt.sources.AirportData;

class DeferredAirportTest {
  @TempDir Path temporary;
  private static final String HEADER = "id,ident,type,name,latitude_deg,longitude_deg,elevation_ft,gps_code,iata_code,local_code\n";
  private AirportData data() throws Exception {
    Path airports = temporary.resolve("airports.csv"), runways = temporary.resolve("runways.csv");
    Files.writeString(airports,HEADER + "001,A,small_airport,Airport A,10,10,501,AAA1,,A\n002,H,heliport,Hospital Helipad,10.2,10.2,20,HOSP,,H\n003,C,closed,Hospital Helipad Closed,10.3,10.3,30,CLSD,,C\n004,G,small_airport,Ghost,0,0,0,,,\n005,N,small_airport,No Runway,20,20,,,,\n006,B,small_airport,Boundary,0,2,,,,\n");
    Files.writeString(runways,"id,airport_ref,length_ft,surface\nr1,001,2000,grass\nr2,001,,\norphan,999,1000,ice\n");
    return AirportData.load(airports,runways);
  }
  @Test void labelsRetainSqlJoinMultiplicationFallbacksAndRawEmptyCodes() throws Exception {
    var data = data(); assertEquals("001",data.airports().getFirst().id()); assertEquals(1,data.orphanRunwayReferences);
    var layers = Set.of("airport_polygon","runway_line","airport_label","heliport_point");
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),layers);
    profile.enableGeometryJoins(temporary.resolve("airports.sqlite"),100,1000); profile.setAirportData(data,new AirportRules(Path.of("config/runway-surfaces.json")),1000);
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory()); var reader = new WKTReader(); var output = new ArrayList<FeatureCollector.Feature>();
    var inputs = Map.of(
      1,SimpleFeature.create(reader.read("POLYGON((10 10,10.01 10,10.01 10.01,10 10.01,10 10))"),Map.of("aeroway","aerodrome","icao","AAA1","name","Local","name:en","English"),"osm","",1),
      2,SimpleFeature.create(reader.read("LINESTRING(10.001 10.001,10.008 10.001)"),Map.of("aeroway","runway","surface","asphalt"),"osm","",2),
      3,SimpleFeature.create(reader.read("LINESTRING(10.001 10.002,10.003 10.002)"),Map.of("aeroway","runway","surface","concrete"),"osm","",3));
    for (var source : inputs.values()) { var collector = factory.get(source); profile.processFeature(source,collector); for (var feature : collector) output.add(feature); }
    profile.finish("osm",factory,output::add);
    var labels = output.stream().filter(f -> f.getLayer().equals("airport_label")).toList(); assertEquals(3,labels.size());
    var label = labels.stream().filter(f -> "Airport A".equals(f.getAttrsAtZoom(13).get("name"))).findFirst().orElseThrow().getAttrsAtZoom(13);
    assertEquals(2.0,label.get("category")); assertEquals("501",label.get("elevation_ft")); assertEquals("",label.get("iata")); assertEquals("1",label.get("rank"));
    assertEquals("ASP",label.get("runway_surface")); assertTrue(Float.parseFloat(label.get("runway_length_ft").toString()) > 2500);
    var unknown = labels.stream().filter(f -> "No Runway".equals(f.getAttrsAtZoom(13).get("name"))).findFirst().orElseThrow().getAttrsAtZoom(13);
    assertEquals(4.0,unknown.get("category")); assertFalse(unknown.containsKey("runway_length_ft")); assertFalse(unknown.containsKey("elevation_ft"));
    var heliports = output.stream().filter(f -> f.getLayer().equals("heliport_point")).toList(); assertEquals(2,heliports.size());
    assertEquals(Set.of("1","3"),heliports.stream().map(f -> f.getAttrsAtZoom(13).get("rank")).collect(java.util.stream.Collectors.toSet()));
    assertEquals(2L,((Map<?,?>)profile.deferredDiagnostics().get("airports")).get("osmMatchTuples"));
  }
  @Test void duplicateSourceIdentifiersFailInsteadOfSilentlyChoosingARow() throws Exception {
    Path airport = temporary.resolve("duplicate.csv"); String row="001,A,small_airport,Name,10,10,10,AAA1,,A\n";
    Files.writeString(airport,HEADER+row+row);
    assertThrows(IllegalArgumentException.class,() -> AirportData.load(airport,null));
  }
}
