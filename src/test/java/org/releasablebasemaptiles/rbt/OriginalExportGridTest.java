package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;

class OriginalExportGridTest {
  @TempDir Path temporary;
  @Test void maximumZoomMatchesEveryOriginalOgrTippecanoePolygonPathAndAttribute() throws Exception {
    checkOriginal(false);
  }
  @Test void allZoomsMatchEveryOriginalTileWithLandcoverReduction() throws Exception {
    checkOriginal(true);
  }
  private void checkOriginal(boolean reduction) throws Exception {
    String before=System.getProperty("rbt.polygon_grid"),segments=System.getProperty("rbt.multipolygon_segments"),tiny=System.getProperty("rbt.tiny_polygon_reduction");
    try {
      Path output=temporary.resolve("native-grid.mbtiles");
      RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/landcover-duplicate-edges.osm.pbf","--output="+output,
        "--layers=landcover_polygon,landcover_label","--minzoom="+(reduction?4:13),"--maxzoom=13","--bounds=world","--threads=2",
        "--tag-compatibility=upstream","--multipolygon-segments=imposm-duplicates","--polygon-grid=tippecanoe","--tiny-polygon-reduction="+(reduction?"landcover":"off")});
      var json=new ObjectMapper();var fixture=json.readTree(Path.of("src/test/resources/fixtures/landcover-duplicate-edges-original-tiles.json").toFile());
      var factory=new GeometryFactory();int compared=0;
      try(var db=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output);var query=db.prepareStatement("SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?")) {
        for(var tile:fixture.path("tiles")) {
          int zoom=tile.path("xyz").get(0).asInt();if(!reduction&&zoom!=13)continue;
          query.setInt(1,zoom);query.setInt(2,tile.path("xyz").get(1).asInt());query.setInt(3,(1<<zoom)-tile.path("xyz").get(2).asInt()-1);
          try(var rows=query.executeQuery()) {
            assertTrue(rows.next(),"Missing original tile "+tile.path("xyz"));byte[] data=rows.getBytes(1);
            if((data[0]&255)==0x1f)try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))){data=gzip.readAllBytes();}
            var actual=VectorTile.decode(data);assertEquals(tile.path("features").size(),actual.size());
            for(int i=0;i<actual.size();i++) {
              var expected=tile.path("features").get(i);var feature=actual.get(i);
              assertEquals(expected.path("properties").size(),feature.tags().size());
              for(var field:expected.path("properties").properties()) {
                if(field.getValue().isNumber())assertEquals(field.getValue().asLong(),((Number)feature.tags().get(field.getKey())).longValue());
                else assertEquals(field.getValue().asText(),feature.tags().get(field.getKey()));
              }
              var ring=expected.path("geometry").get(0);var coordinates=new Coordinate[ring.size()];double factor=tile.path("extent").asDouble()/256;
              for(int n=0;n<coordinates.length;n++)coordinates[n]=new Coordinate(ring.get(n).get(0).asDouble()/factor,ring.get(n).get(1).asDouble()/factor);
              assertTrue(factory.createPolygon(coordinates).norm().equalsExact(feature.geometry().decode().norm()),"Original export grid differs at "+tile.path("xyz"));compared++;
            }
          }
        }
      }
      assertEquals(reduction?5:3,compared);
      var qa=ValidateArchive.scan(output,new LayerContract(Path.of("config/layer-contract.json")));assertEquals("pass",qa.get("status"));
      assertEquals(reduction?5:3,((Number)qa.get("tiles")).intValue());assertEquals(reduction?5:3,((Number)qa.get("features")).intValue());
    } finally {
      if(before==null)System.clearProperty("rbt.polygon_grid");else System.setProperty("rbt.polygon_grid",before);
      if(segments==null)System.clearProperty("rbt.multipolygon_segments");else System.setProperty("rbt.multipolygon_segments",segments);
      if(tiny==null)System.clearProperty("rbt.tiny_polygon_reduction");else System.setProperty("rbt.tiny_polygon_reduction",tiny);
    }
  }
}
