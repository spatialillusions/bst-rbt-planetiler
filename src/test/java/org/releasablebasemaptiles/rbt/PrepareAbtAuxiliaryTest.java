package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrepareAbtAuxiliaryTest {
  @TempDir Path temp;

  @Test void lookupAndGeneratedKeyStatementsSurviveRollbackWithoutChangingRows() throws Exception {
    try(var db=java.sql.DriverManager.getConnection("jdbc:sqlite::memory:");
        var sql=db.createStatement();var statements=new PrepareAbtAuxiliary.Statements(db)) {
      sql.execute("CREATE TABLE sample(id INTEGER PRIMARY KEY,g BLOB)");
      db.setAutoCommit(false);
      var insert=statements.get("INSERT INTO sample(g) VALUES(?)",java.sql.Statement.RETURN_GENERATED_KEYS);
      insert.setBytes(1,new byte[]{1,2});
      insert.executeUpdate();
      try(var key=insert.getGeneratedKeys()){assertTrue(key.next());assertEquals(1,key.getLong(1));}
      db.rollback();
      assertSame(insert,statements.get("INSERT INTO sample(g) VALUES(?)",java.sql.Statement.RETURN_GENERATED_KEYS));
      insert.setBytes(1,new byte[]{3,4});
      insert.executeUpdate();
      try(var key=insert.getGeneratedKeys()){assertTrue(key.next());assertEquals(1,key.getLong(1));}
      db.commit();
      var select=statements.get("SELECT g FROM sample WHERE id=?");
      select.setLong(1,1);
      try(var result=select.executeQuery()){
        assertTrue(result.next());assertArrayEquals(new byte[]{3,4},result.getBytes(1));assertFalse(result.next());
      }
    }
  }

  @Test void smallestSmallcoverThresholdHasTheSameInclusiveBoundary() {
    double smallest=PrepareAbtAuxiliary.smallcoverThreshold(7);
    for(int zoom=4;zoom<=7;zoom++) {
      double original=Math.pow(3*2*Math.PI*org.releasablebasemaptiles.rbt.geometry.AbtGeometry.RADIUS/(256*Math.pow(2,zoom)),2);
      assertEquals(Double.doubleToRawLongBits(original),Double.doubleToRawLongBits(PrepareAbtAuxiliary.smallcoverThreshold(zoom)));
      assertTrue(Math.nextDown(smallest)<original);
    }
    assertFalse(smallest<PrepareAbtAuxiliary.smallcoverThreshold(7));
  }

  @Test void contextWithGebcoSelectionPinsOnlyOvertureForLandPreparation() throws Exception {
    Path context = temp.toRealPath();
    Path selector = context.resolve(GebcoBathymetryInputs.DEFAULT_SELECTOR);
    Files.createDirectories(selector.getParent());
    Files.writeString(selector, "{}\n");
    Path extract = context.resolve("landcover.fgb");
    Files.writeString(extract, "fixture");
    Files.writeString(Path.of(extract + ".source.json"), "{}\n");

    Path request = PrepareAbtAuxiliary.fromContext(context, extract, 1024, 1, 268435456);
    var config = new ObjectMapper().readTree(request.toFile());
    assertTrue(config.has("include_natural_earth_bathymetry"));
    assertFalse(config.path("include_natural_earth_bathymetry").asBoolean());
    assertFalse(config.has("bathymetry"));
    assertEquals(2, config.path("inputs").size());
    assertEquals("overture_extract", config.path("inputs").get(0).path("role").asText());
    assertEquals("overture_extract_receipt", config.path("inputs").get(1).path("role").asText());
    assertEquals(request, PrepareAbtAuxiliary.fromContext(context, extract, 1024, 1, 268435456));
  }

  @Test void sourceModeKeepsNaturalEarthFallbackAndLegacyReceiptContract() {
    assertTrue(PrepareAbtAuxiliary.naturalEarthBathymetry(temp, "auto"));
    assertTrue(PrepareAbtAuxiliary.naturalEarthBathymetry(temp, "natural-earth"));
    assertFalse(PrepareAbtAuxiliary.naturalEarthBathymetry(temp, "gebco"));
    assertThrows(IllegalArgumentException.class, () -> PrepareAbtAuxiliary.naturalEarthBathymetry(temp, "unknown"));
    var land = Set.of("builtup_polygon", "landcover_small_polygon");
    var legacy = Set.of("builtup_polygon", "landcover_small_polygon", "bathymetry_polygon");
    assertTrue(AbtAuxiliaryOutputs.validInventory(land, false));
    assertFalse(AbtAuxiliaryOutputs.validInventory(land, true));
    assertTrue(AbtAuxiliaryOutputs.validInventory(legacy, true));
    assertFalse(AbtAuxiliaryOutputs.validInventory(Set.of("bathymetry_polygon"), true));
  }
}
