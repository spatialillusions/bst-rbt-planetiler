package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Properties;
import java.util.Set;

/** Bounded JDBC footer/schema/CRS and 64-row checks matching acquisition receipts. */
public final class ParquetVerification {
  private ParquetVerification() {}

  public static ObjectNode verify(Path path, String product) throws Exception {
    require(Set.of("base/land_cover", "buildings/building").contains(product), "Unsupported Overture product");
    Properties properties = new Properties();
    properties.setProperty("threads", "1"); properties.setProperty("memory_limit", "256MB");
    properties.setProperty("autoload_known_extensions", "false"); properties.setProperty("autoinstall_known_extensions", "false");
    Class.forName("org.duckdb.DuckDBDriver");
    try (var database = DriverManager.getConnection("jdbc:duckdb:", properties)) {
      ObjectNode schema = object();
      try (var statement = database.prepareStatement("DESCRIBE SELECT * FROM read_parquet(?)")) {
        statement.setString(1, path.toString());
        try (var rows = statement.executeQuery()) { while (rows.next()) schema.put(rows.getString(1), rows.getString(2)); }
      }
      require(schema.has("id") && schema.has("geometry") && (schema.path("geometry").asText().equals("BLOB")
        || schema.path("geometry").asText().startsWith("GEOMETRY")), "GeoParquet required schema missing");
      if (product.equals("base/land_cover")) {
        require(schema.has("subtype") && schema.has("cartography"), "Land-cover required schema missing");
        try (var statement = database.prepareStatement("DESCRIBE SELECT cartography.min_zoom,cartography.max_zoom FROM read_parquet(?)")) {
          statement.setString(1, path.toString());
          try (var rows = statement.executeQuery()) {
            int fields = 0;
            while (rows.next()) { require(Set.of("TINYINT", "SMALLINT", "INTEGER", "BIGINT", "UTINYINT", "USMALLINT", "UINTEGER", "UBIGINT").contains(rows.getString(2)), "Integral land-cover zooms required"); fields++; }
            require(fields == 2, "Land-cover zoom fields missing");
          }
        }
      }
      JsonNode geo = object();
      try (var statement = database.prepareStatement("SELECT key,value FROM parquet_kv_metadata(?)")) {
        statement.setString(1, path.toString());
        try (var rows = statement.executeQuery()) {
          while (rows.next()) if (new String(rows.getBytes(1), java.nio.charset.StandardCharsets.UTF_8).equals("geo")) geo = JSON.readTree(rows.getBytes(2));
        }
      }
      JsonNode geometry = geo.path("columns").path("geometry");
      require(geo.path("primary_column").asText().equals("geometry") && geometry.path("encoding").asText().equals("WKB"), "Invalid GeoParquet geometry metadata");
      if (geometry.has("crs")) {
        JsonNode id = geometry.path("crs").path("id");
        require(id.path("authority").asText().equals("OGC") && id.path("code").asText().equals("CRS84")
          || id.path("authority").asText().equals("EPSG") && id.path("code").asText().equals("4326"), "GeoParquet longitude-latitude CRS required");
      }
      long count, groups;
      try (var statement = database.prepareStatement("SELECT num_rows,num_row_groups FROM parquet_file_metadata(?)")) {
        statement.setString(1, path.toString());
        try (var rows = statement.executeQuery()) { require(rows.next(), "Parquet footer missing"); count = rows.getLong(1); groups = rows.getLong(2); }
      }
      int samples = 0;
      try (var statement = database.prepareStatement("SELECT * FROM read_parquet(?) LIMIT 64")) {
        statement.setString(1, path.toString());
        try (var rows = statement.executeQuery()) { while (rows.next()) { for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) rows.getObject(i); samples++; } }
      }
      ObjectNode result = object().put("kind", "parquet-footer-sample-v1").put("product", product).put("rows", count)
        .put("rowGroups", groups).put("sampleRows", samples).put("sampleLimit", 64).put("crs", "OGC:CRS84").put("axisOrder", "longitude-latitude");
      result.set("schema", schema); return result;
    }
  }
}
