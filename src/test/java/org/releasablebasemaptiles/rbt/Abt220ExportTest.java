package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Abt220ExportTest {
  private final LayerContract contract = new LayerContract(Path.of("config/layer-contract.json"));
  Abt220ExportTest() throws Exception {}
  @Test void allElevenChangedExportBoundaries() {
    for(var row:Map.of("airport_label",7,"powerline_line",8,"runway_line",11,"barrier_line",13,"barrier_point",13).entrySet()) {
      var layer=contract.layer(row.getKey());
      assertFalse(layer.visible(Map.of(),row.getValue()-1),row.getKey());
      assertTrue(layer.visible(Map.of(),row.getValue()),row.getKey());
      assertEquals(row.getValue()<13,layer.visible(Map.of(),row.getValue()+1),row.getKey());
    }
    var rail=contract.layer("rail_line");
    assertFalse(rail.visible(Map.of("service","main"),6));assertTrue(rail.visible(Map.of("service","main"),7));
    assertFalse(rail.visible(Map.of("service","yard"),12));assertTrue(rail.visible(Map.of("service","yard"),13));
    var built=contract.layer("builtup_polygon");
    assertFalse(built.visible(Map.of("class","overture"),3));assertTrue(built.visible(Map.of("class","overture"),4));
    assertTrue(built.visible(Map.of("class","overture"),6));assertFalse(built.visible(Map.of("class","overture"),7));
    assertFalse(built.visible(Map.of("class","osm"),6));assertTrue(built.visible(Map.of("class","osm"),7));
    assertFalse(built.visible(Map.of("class","ne"),5));
    var water=contract.layer("inland_water_intermittent_polygon");
    for(int z=5;z<=7;z++){assertFalse(water.visible(Map.of("z_level",z),z-1));assertTrue(water.visible(Map.of("z_level",z),z));assertTrue(water.visible(Map.of("z_level",z),z+1));}
    assertFalse(water.visible(Map.of("z_level",8),7));assertTrue(water.visible(Map.of("z_level",8),8));
    var cover=contract.layer("landcover_small_polygon");
    for(int z=0;z<=9;z++){int level=Math.max(4,Math.min(7,z));assertTrue(cover.visible(Map.of("z_level",level),z));assertFalse(cover.visible(Map.of("z_level",level==7?6:7),z));}
    assertFalse(cover.visible(Map.of("z_level",7),10));
    var bathy=contract.layer("bathymetry_polygon");assertTrue(bathy.visible(Map.of("depth",10000),0));assertTrue(bathy.visible(Map.of("depth",200),8));assertFalse(bathy.visible(Map.of("depth",200),9));
    var place=contract.layer("place_labels");
    for(var row:Map.of(4,3,5,5,7,6,8,7,9,9,10,11,11,12).entrySet()) {
      assertFalse(place.visible(Map.of("rank",row.getKey()),row.getValue()-1));
      assertTrue(place.visible(Map.of("rank",row.getKey()),row.getValue()));
    }
    assertEquals(63,contract.layers().size());
  }
}
