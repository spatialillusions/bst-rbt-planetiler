package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.reader.osm.OsmInputFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Map;

/** Disk-bounded sorted-way merge with the original area and waterway membership policy. */
public final class DamReferenceCheck {
  private DamReferenceCheck() {}
  public record Reports(ObjectNode area, ObjectNode waterway) {}

  public static Reports check(Path source, Path work, Path areaPath, Path riverPath, long maximum, String digest) throws Exception {
    require(maximum >= 1024 * 1024 && maximum <= 64L * 1024 * MIB, "Finite context database budget required");
    Files.createDirectories(work);
    Path database = work.resolve("context-" + java.util.UUID.randomUUID() + ".sqlite");
    JsonNode areaRules = read(areaPath), waterwayRules = read(riverPath), river = null;
    for (JsonNode rule : waterwayRules) if (rule.path("table").asText().equals("waterway_relation")) river = rule;
    require(river != null, "Waterway relation rule missing");
    String areaSha = sha(areaPath), riverSha = sha(riverPath);
    long[] totals = new long[4];
    Class.forName("org.sqlite.JDBC");
    try (var guard = new SourceAcquisitionSupport.SourceGuard(source);
         var store = DriverManager.getConnection("jdbc:sqlite:" + database)) {
      try (var sql = store.createStatement()) {
        sql.execute("PRAGMA journal_mode=OFF"); sql.execute("PRAGMA synchronous=OFF"); sql.execute("PRAGMA cache_size=-65536");
        sql.execute("PRAGMA temp_store=FILE");
        sql.execute("PRAGMA temp_store_directory='" + work.toAbsolutePath().toString().replace("'", "''") + "'");
        try (var rows = sql.executeQuery("PRAGMA page_size")) { require(rows.next(), "SQLite page size unavailable"); sql.execute("PRAGMA max_page_count=" + maximum / rows.getLong(1)); }
        sql.execute("CREATE TABLE relations(id INTEGER PRIMARY KEY,type TEXT,name TEXT)");
        sql.execute("CREATE TABLE members(way INTEGER,relation INTEGER,role TEXT,kind INTEGER)");
        sql.execute("CREATE TABLE needed(way INTEGER PRIMARY KEY)"); sql.execute("CREATE TABLE missing(way INTEGER PRIMARY KEY)");
      }
      store.setAutoCommit(false);
      JsonNode riverRule = river;
      try (var relationInsert = store.prepareStatement("INSERT INTO relations VALUES(?,?,?)");
           var memberInsert = store.prepareStatement("INSERT INTO members VALUES(?,?,?,?)");
           var blocks = OsmInputFile.readFrom(source)) {
        blocks.forEachBlock(block -> {
          try {
            int batch = 0;
            for (OsmElement element : block) {
              if (!(element instanceof OsmElement.Relation relation)) continue;
              boolean area = java.util.Set.of("multipolygon", "boundary").contains(String.valueOf(relation.tags().get("type")));
              boolean required = false;
              if (area) for (JsonNode rule : areaRules) required |= matches(relation.tags(), rule.path("mapping"));
              boolean waterway = matches(relation.tags(), riverRule.path("mapping"));
              if (!area && !waterway) continue;
              if (area) totals[0]++; if (waterway) totals[1]++;
              relationInsert.setLong(1, relation.id()); relationInsert.setString(2, nullable(relation.tags().get("type")));
              relationInsert.setString(3, nullable(relation.tags().get("name"))); relationInsert.executeUpdate();
              for (var member : relation.members()) {
                if (member.type() != OsmElement.Type.WAY) continue;
                int kind = (required ? 1 : 0) | (waterway && java.util.Set.of("", "main_stream").contains(member.role()) ? 2 : 0);
                if (!area && kind == 0) continue;
                require(member.ref() > 0, "Positive relation way references required");
                if ((kind & 1) != 0) totals[2]++; if ((kind & 2) != 0) totals[3]++;
                memberInsert.setLong(1, member.ref()); memberInsert.setLong(2, relation.id()); memberInsert.setString(3, member.role()); memberInsert.setInt(4, kind);
                memberInsert.addBatch();
                if (++batch % 10000 == 0) memberInsert.executeBatch();
              }
            }
            memberInsert.executeBatch(); store.commit(); require(Files.size(database) <= maximum, "Context database budget exceeded");
          } catch (Exception error) { throw new IllegalStateException("Cannot collect relation members", error); }
        });
      }
      try (var sql = store.createStatement()) { sql.execute("CREATE INDEX members_way ON members(way)"); sql.execute("INSERT INTO needed SELECT DISTINCT way FROM members"); store.commit(); }
      long[] ways = {0}, last = {0}, current = {0}; boolean[] present = {false};
      try (var needed = store.createStatement(); var required = needed.executeQuery("SELECT way FROM needed ORDER BY way");
           var absent = store.prepareStatement("INSERT INTO missing VALUES(?)"); var blocks = OsmInputFile.readFrom(source)) {
        present[0] = required.next(); if (present[0]) current[0] = required.getLong(1);
        blocks.forEachBlock(block -> {
          try {
            for (OsmElement element : block) {
              if (!(element instanceof OsmElement.Way way)) continue;
              require(way.id() > last[0], "Sorted positive unique way IDs required"); last[0] = way.id(); ways[0]++;
              while (present[0] && current[0] < way.id()) {
                absent.setLong(1, current[0]); absent.addBatch(); present[0] = required.next(); if (present[0]) current[0] = required.getLong(1);
              }
              if (present[0] && current[0] == way.id()) { present[0] = required.next(); if (present[0]) current[0] = required.getLong(1); }
              if (ways[0] % 1_000_000 == 0) System.err.println("Dam context checked ways " + ways[0]);
            }
            absent.executeBatch(); require(Files.size(database) <= maximum, "Context database budget exceeded");
          } catch (Exception error) { throw new IllegalStateException("Cannot merge required ways", error); }
        });
        int trailing = 0;
        while (present[0]) {
          absent.setLong(1, current[0]); absent.addBatch(); present[0] = required.next(); if (present[0]) current[0] = required.getLong(1);
          if (++trailing % 10000 == 0) absent.executeBatch();
        }
        absent.executeBatch(); store.commit();
      }
      long areaMissing = count(store, "(kind&1)!=0"), riverMissing = count(store, "(kind&2)!=0"), ignored = count(store, "kind=0");
      ObjectNode area = object().put("status", areaMissing == 0 ? "complete" : "incomplete").put("areaRelations", totals[0]).put("ways", ways[0])
        .put("requiredWayMembers", totals[2]).put("missingRequiredWayMembers", areaMissing).put("missingIgnoredWayMembers", ignored);
      ObjectNode waterway = object().put("status", riverMissing == 0 ? "complete" : "incomplete").put("ways", ways[0]).put("matchedRelations", totals[1])
        .put("requiredWayMembers", totals[3]).put("missingRequiredWayMembers", riverMissing).put("ruleSha256", riverSha);
      examples(store, area, "(kind&1)!=0"); examples(store, waterway, "(kind&2)!=0");
      var relations = waterway.putArray("missingRelations");
      try (var sql = store.createStatement(); var rows = sql.executeQuery("SELECT m.relation,r.type,r.name,count(*) FROM members m JOIN missing x USING(way) JOIN relations r ON r.id=m.relation WHERE (kind&2)!=0 GROUP BY m.relation ORDER BY m.relation LIMIT 100")) {
        while (rows.next()) relations.addObject().put("relation", rows.getLong(1)).put("type", rows.getString(2)).put("name", rows.getString(3)).put("missingMembers", rows.getLong(4));
      }
      try (var sql = store.createStatement(); var rows = sql.executeQuery("SELECT count(DISTINCT m.relation) FROM members m JOIN missing x USING(way) WHERE (kind&2)!=0")) { require(rows.next(), "Missing relation count unavailable"); waterway.put("missingRelationsCount", rows.getLong(1)); }
      for (ObjectNode report : java.util.List.of(area, waterway)) report.put("inputSha256", digest).put("inputBytes", Files.size(source))
        .put("checker", "java-disk-bounded-merge-v1").put("checkerSha256", SourceAcquisitionSupport.codeIdentity(DamReferenceCheck.class))
        .put("areaRulesSha256", areaSha).put("sqlitePageCacheBytes", 64 * MIB).put("maximumDatabaseBytes", maximum).put("scratchBytes", Files.size(database));
      require(sha(areaPath).equals(areaSha) && sha(riverPath).equals(riverSha), "Context rules changed"); guard.recheck(); return new Reports(area, waterway);
    } finally {
      for (String suffix : new String[]{"", "-journal", "-wal", "-shm"}) {
        Path file = Path.of(database + suffix);
        if (Files.exists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) { require(Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS), "Linked context scratch forbidden"); Files.delete(file); }
      }
    }
  }

  private static String nullable(Object value) { return value == null ? null : value.toString(); }
  private static boolean matches(Map<String, Object> tags, JsonNode mapping) {
    var keys = mapping.fields();
    while (keys.hasNext()) {
      var item = keys.next(); Object value = tags.get(item.getKey()); if (value == null) continue;
      for (JsonNode accepted : item.getValue()) if (accepted.asText().equals("__any__") || accepted.asText().equals(value.toString())) return true;
    }
    return false;
  }
  private static long count(Connection store, String condition) throws Exception {
    try (var sql = store.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM members m JOIN missing x USING(way) WHERE " + condition)) { require(rows.next(), "Missing member count unavailable"); return rows.getLong(1); }
  }
  private static void examples(Connection store, ObjectNode report, String condition) throws Exception {
    var examples = report.putArray("examples");
    try (var sql = store.createStatement(); var rows = sql.executeQuery("SELECT relation,way,role FROM members m JOIN missing x USING(way) WHERE " + condition + " ORDER BY relation,way,role LIMIT 50")) {
      while (rows.next()) examples.addObject().put("relation", rows.getLong(1)).put("way", rows.getLong(2)).put("role", rows.getString(3));
    }
  }
}
