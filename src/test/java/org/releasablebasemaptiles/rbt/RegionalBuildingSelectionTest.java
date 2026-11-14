package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.layers.BuildingRules;

class RegionalBuildingSelectionTest {
  @TempDir Path directory;
  BuildingSelection selection(String geometry) throws Exception {
    Path path=directory.resolve("selection.json");
    Files.writeString(path,"{\"formatVersion\":1,\"purpose\":\"regional-building-selection\",\"geometry\":"+geometry+"}");
    return BuildingSelection.load(path);
  }
  @Test void polygonHolesDisjointPartsAndBoundaryFilterBeforeAreaCalculation() throws Exception {
    var selected=selection("{\"type\":\"MultiPolygon\",\"coordinates\":[[[[0,0],[4,0],[4,4],[0,4],[0,0]],[[1,1],[1,3],[3,3],[3,1],[1,1]]],[[[10,0],[11,0],[11,1],[10,1],[10,0]]]]}");
    var areaCalls=new AtomicInteger();
    for(String wkt:List.of("POLYGON((1.5 1.5,2 1.5,2 2,1.5 2,1.5 1.5))","POLYGON((6 0,7 0,7 1,6 1,6 0))")) {
      var source=SimpleFeature.create(new WKTReader().read(wkt),Map.of(),"overture","",1);
      assertNull(BuildingRules.attributes(source,selected.geometry(),geometry->{areaCalls.incrementAndGet();return 10;}));
    }
    assertEquals(0,areaCalls.get());
    for(String wkt:List.of("POLYGON((0 0,1 0,1 1,0 1,0 0))","POLYGON((10.1 0.1,10.2 0.1,10.2 0.2,10.1 0.2,10.1 0.1))","POLYGON((4 0,5 0,5 1,4 1,4 0))")) {
      var source=SimpleFeature.create(new WKTReader().read(wkt),Map.of(),"overture","",1);
      assertNotNull(BuildingRules.attributes(source,selected.geometry(),geometry->{areaCalls.incrementAndGet();return 10;}));
    }
    assertEquals(3,areaCalls.get());selected.verifyUnchanged();
    Files.writeString(selected.path(),"{}");assertThrows(IllegalArgumentException.class,selected::verifyUnchanged);
  }
  @Test void realParquetFileOutsideRegionIsPrunedBeforeReaderProcessing() throws Exception {
    var selected=selection("{\"type\":\"Polygon\",\"coordinates\":[[[18,59],[19,59],[19,60],[18,60],[18,59]]]}");
    Path source=Path.of("src/test/resources/fixtures/building-dateline-synthetic.parquet");
    var verified=new RawBuildingInputs.Selection(List.of(source),Map.of("files",List.of(Map.of("id","synthetic","path",source.toString()))));
    var bounded=RawBuildingInputs.pruneToSourceSelection(verified,selected);
    assertTrue(bounded.paths().isEmpty());assertEquals(verified.provenance().get("files"),bounded.provenance().get("files"));
  }
  @Test void rejectsInvalidGeoJson() {
    assertThrows(IllegalArgumentException.class,()->selection("{\"type\":\"Point\",\"coordinates\":[18,59]}"));
    assertThrows(IllegalArgumentException.class,()->selection("{\"type\":\"Polygon\",\"coordinates\":[[[0,0],[1,1],[1,0],[0,1],[0,0]]]}"));
  }
}
