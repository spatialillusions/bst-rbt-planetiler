package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import java.util.List;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import com.onthegomap.planetiler.reader.SimpleFeature;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.layers.*;

/** Pinned SQL 001/003/004/018/021/026/034 semantic fixtures, not a global rendering qualification. */
class Abt220RulesTest {
  @Test void lifecyclePrecedenceAndNonBooleanFlagsMatchPinnedSql() {
    for (String base : List.of("highway", "railway", "power", "aeroway")) {
      assertEquals("abandoned",LifecycleRules.type("abandoned:"+base,"construction",Map.of("construction:"+base,"x"),base));
      assertEquals("construction",LifecycleRules.type(base,"construction",Map.of("disused:"+base,"x"),base));
      assertEquals("construction",LifecycleRules.type(base,"x",Map.of("construction:"+base,"no","disused","yes"),base));
      for (String flag : List.of("false","0","yes","rail")) assertEquals("disused",LifecycleRules.type(base,"x",Map.of("disused",flag),base));
      for (String flag : List.of("no"," NO ","")) assertEquals("intact",LifecycleRules.type(base,"x",Map.of("disused",flag),base));
      assertEquals("intact",LifecycleRules.type(base,"x",Map.of("construction","minor","proposed","yes"),base));
      assertEquals("abandoned",LifecycleRules.type(base," ruins ",Map.of(),base));
    }
  }
  @Test void lifecycleSubjectKeepsPhysicalTypeAndSqlNoValue() {
    assertEquals("runway",LifecycleRules.subject("abandoned:aeroway"," RUNWAY ",Map.of(),"aeroway","unknown"));
    assertEquals("primary",LifecycleRules.subject("highway","construction",Map.of("construction"," PRIMARY ","construction:highway","secondary"),"highway","road"));
    assertEquals("rail",LifecycleRules.subject("railway","disused",Map.of("disused","yes","disused:railway","rail"),"railway","unknown"));
    assertEquals("no",LifecycleRules.subject("railway","disused",Map.of("disused","no"),"railway","unknown"));
    assertEquals("unknown",LifecycleRules.subject("railway","ruins",Map.of(),"railway","unknown"));
  }
  @Test void futureLinesAreExcludedAndRailRuinsAreDropped() {
    for (String state : List.of("planned","proposed")) {
      assertNull(RoadRules.line(Map.of("class","highway","subclass",state),Map.of(state,"primary"),null,false));
      assertNull(RailLayers.line(Map.of("class","railway","subclass","rail"),Map.of(state+":railway","rail")));
      assertNull(InfrastructureLayers.powerline(Map.of("class",state+":power","subclass","line"),Map.of()));
      assertNull(RunwayRules.line(Map.of("class","aeroway","subclass","runway"),Map.of(state+":aeroway","runway")));
    }
    assertNull(RailLayers.line(Map.of("class","railway","subclass","ruins"),Map.of()));
    assertEquals("primary",RoadRules.line(Map.of("class","disused:highway","subclass","primary"),Map.of(),null,false).get("subclass"));
    assertEquals("line",InfrastructureLayers.powerline(Map.of("class","power","subclass","construction"),Map.of("construction","line")).get("subclass"));
    assertNull(InfrastructureLayers.powerline(Map.of("class","man_made","subclass","construction"),Map.of("construction","pipeline")));
    var runway=RunwayRules.line(Map.of("class","abandoned:aeroway","subclass","runway"),Map.of());
    assertEquals("aeroway",runway.get("class"));assertEquals("abandoned",runway.get("lifecycle_type"));
  }
  @Test void mappingWhitelistImportsPrefixesAndEveryBarrierWithGeometryDistinction() throws Exception {
    var mappings=new OsmMappings(Path.of("vendor/rbt-schema/import/osm"));
    var reader=new WKTReader();var line=reader.read("LINESTRING(18 59,18.01 59.01)");var point=reader.read("POINT(18 59)");
    var prefix=SimpleFeature.create(line,Map.of("abandoned:aeroway","runway","disused","no"),"osm","",500);
    var prepared=mappings.prepare(prefix);var row=mappings.row("aeroway_linestring",prepared);
    assertEquals("abandoned:aeroway",row.get("class"));assertEquals("runway",row.get("subclass"));
    assertEquals("no",prepared.tags().get("disused"));
    for(String barrier:List.of("bollard","border_control","cattle_grid","cycle_barrier","full-height_turnstile","gate","kissing_gate","lift_gate","motorcycle_barrier","sally_port","stile","swing_gate","toll_booth","turnstile")) {
      var f=SimpleFeature.create(point,Map.of("barrier",barrier),"osm","",501);
      assertEquals(barrier,mappings.row("barrier_point",f).get("subclass"));assertNull(mappings.row("barrier_linestring",f));
    }
    for(String barrier:List.of("bollard","city_wall","ditch","fence","gate","guard_rail","handrail","hedge","jersey_barrier","retaining_wall","wall")) {
      var f=SimpleFeature.create(line,Map.of("barrier",barrier),"osm","",502);
      assertEquals(barrier,mappings.row("barrier_linestring",f).get("subclass"));assertNull(mappings.row("barrier_point",f));
    }
    assertNull(mappings.row("barrier_point",SimpleFeature.create(point,Map.of("barrier","unknown"),"osm","",503)));
  }
  @Test void lifecycleImportCrossProductAndArbitraryHighwayValues() throws Exception {
    var mappings = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"));
    var geometry = new WKTReader().read("LINESTRING(18 59,18.01 59.01)");
    Map<String,List<String>> values=Map.of("highway",List.of("arbitrary_road_kind"),"railway",List.of("rail","narrow_gauge","preserved","funicular","subway","light_rail","monorail","tram","miniature"),"power",List.of("line","minor_line","cable"),"aeroway",List.of("runway","taxiway"));
    for(String state:List.of("construction","proposed","planned","disused","abandoned","destroyed","demolished","razed","removed")) for(var entry:values.entrySet()) {
      String base=entry.getKey(),table=base.equals("power")?"utility_linestring":base+"_linestring";
      for(String value:entry.getValue()) {
        var feature=mappings.prepare(SimpleFeature.createFakeOsmFeature(geometry,Map.of(state+":"+base,value),"osm","",100,List.of()));
        var row=mappings.row(table,feature);assertNotNull(row,state+":"+base+"="+value);assertEquals(value,row.get("subclass"));
      }
      if(!base.equals("highway")) {
        var excluded=mappings.prepare(SimpleFeature.createFakeOsmFeature(geometry,Map.of(state+":"+base,"invalid"),"osm","",101,List.of()));
        assertNull(mappings.row(table,excluded));
        var preserved=mappings.prepare(SimpleFeature.createFakeOsmFeature(geometry,Map.of(base,entry.getValue().getFirst(),state+":"+base,"no"),"osm","",102,List.of()));
        assertEquals("no",preserved.tags().get(state+":"+base));
      }
    }
  }
  @Test void cartographicPolicyHasNoCollisionAndCannotSynthesizeMissingOrRetaggedPlaces() {
    var rows=CartographicPlacePolicy.entries();
    assertEquals(rows.size(),rows.stream().map(CartographicPlacePolicy.Entry::osmId).distinct().count());
    for(var row:rows) {
      assertNull(CartographicPlacePolicy.capital(row.osmId(),false));
      assertFalse(CartographicPlacePolicy.suppress(row.osmId(),false));
    }
    assertNull(CartographicPlacePolicy.capital(Long.MAX_VALUE,true));
    assertFalse(CartographicPlacePolicy.suppress(Long.MAX_VALUE,true));
    assertTrue(CartographicPlacePolicy.suppress(12350920517L,true));
    assertFalse(CartographicPlacePolicy.suppress(12350920518L,true));
    // A same-name place with a different ID follows ordinary OSM capital tags.
    assertNull(PlaceLayers.capital(123456789,"The Hague","no",true));
    assertEquals(2,PlaceLayers.capital(123456789,"The Hague","yes",true));
  }
  @Test void capitalsAndBgnNamesFollowUpstreamOverridesWithoutGlobalIdWaivers() {
    for(long id:new long[]{60715062,266478791,26576175,50794342}) {
      assertEquals(2,PlaceLayers.capital(id,"name","no",true));assertNull(PlaceLayers.capital(id,"name","no",false));
    }
    for(long id:new long[]{1776467369,313764484,315390382,301351574,4415037938L,1046100133,2872238032L,235857686,32675806,26938845,3275779630L}) assertEquals(1,PlaceLayers.capital(id,"name","yes",true));
    assertNull(PlaceLayers.capital(999,"name","1",true));assertEquals(2,PlaceLayers.capital(999,"name","yes",true));
    assertEquals(2,PlaceLayers.rank("city","La Paz","no",null,null,2));
    var bgn=new PlaceLayers.Nga("1","PPL",4,"C",1,0,0,"Rangoon");
    assertEquals("Rangoon",PlaceLayers.conventionalName("Yangon",bgn));assertEquals("RANGOON",PlaceLayers.conventionalName("RANGOON",bgn));
    assertEquals("Yangon",PlaceLayers.conventionalName("Yangon",null));
  }
}
