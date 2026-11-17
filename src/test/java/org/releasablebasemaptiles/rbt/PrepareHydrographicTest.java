package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class PrepareHydrographicTest {
  @Test void preservesPreviousAdaptedSqlExactly() throws Exception {
    String sql = PrepareHydrographic.query(Files.readString(Path.of("vendor/rbt-schema/carto_sql/006_geonames_hydrographic.sql")));
    String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sql.getBytes(StandardCharsets.UTF_8)));
    assertEquals("82db87e5eba9fcffac22c2bfc98d531013f4f9d1e4a6effd4f8ae8308b71837a", digest);
    assertFalse(sql.contains("ST_SetSRID"));
  }

  @Test void rejectsUnreviewedCrsAndSelectChanges() {
    assertThrows(IllegalArgumentException.class, () -> PrepareHydrographic.query("unrecognized SQL"));
    assertThrows(IllegalArgumentException.class, () -> PrepareHydrographic.query("WITH geonames_hydro AS (SELECT ST_Transform(g,4326)) SELECT * FROM combined c;"));
    assertThrows(IllegalArgumentException.class, () -> PrepareHydrographic.longitude("x;DROP TABLE y", true));
  }
}
