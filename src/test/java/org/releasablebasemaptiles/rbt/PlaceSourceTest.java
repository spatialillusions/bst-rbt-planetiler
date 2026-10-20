package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.layers.PlaceLayers;

class PlaceSourceTest {
  @TempDir Path temporary;
  private static final String HEADER = "ufi\tfull_nm_nd\tlat_dd\tlong_dd\tdisplay\tdesig_cd\tname_rank\tnt\tterm_dt_f\n";
  private Path ne() throws Exception {
    Path ne = temporary.resolve("ne.gpkg");
    try (var connection = DriverManager.getConnection("jdbc:sqlite:"+ne); var sql = connection.createStatement()) {
      sql.execute("CREATE TABLE ne_10m_populated_places(name TEXT,nameascii TEXT,rank_max INTEGER,pop_max INTEGER,geom BLOB)");
    }
    return ne;
  }
  @Test void parsedNameVariantsResolveToPreferredConventionalRecord() throws Exception {
    Path nga = temporary.resolve("nga.tsv");
    Files.writeString(nga,HEADER+"001\tLocal\t10\t10\t1,2\tPPL\t1\tN\t\n001\tConventional\t10\t10\t1,3\tPPLC\t1\tC\t\n");
    var places = PlaceLayers.load(nga,ne()); var result = places.matchNga("Local","",10,10);
    assertEquals("001",result.ufi()); assertEquals("C",result.nameType()); assertEquals("PPLC",result.designation()); assertEquals(3,result.display());
  }
  @Test void rowBudgetStopsBeforeBuildingAnUnboundedGlobalLookup() throws Exception {
    Path nga = temporary.resolve("nga.tsv");
    Files.writeString(nga,HEADER+"001\tOne\t10\t10\t1\tPPL\t1\tN\t\n002\tTwo\t10\t10\t1\tPPL\t1\tN\t\n");
    var error = assertThrows(IllegalArgumentException.class,() -> PlaceLayers.load(nga,temporary.resolve("unused.gpkg"),1));
    assertTrue(error.getMessage().contains("row budget exceeded"));
  }
  @Test void anExplicitEmptyUsSubsetStillLoadsItsSchemaAndNaturalEarth() throws Exception {
    Path nga = temporary.resolve("us.tsv"); Files.writeString(nga,HEADER);
    assertNull(PlaceLayers.load(nga,ne()).matchNga("Anything","",-77,39));
  }
}
