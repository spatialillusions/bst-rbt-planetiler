package org.releasablebasemaptiles.rbt;

import com.google.common.hash.Hashing;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;

/** Reviewed mapping substrate; individual layer processors implement the subsequent cartographic SQL. */
public final class OsmMappings {
  public static final double EARTH_CIRCUMFERENCE = 40075016.6855785;
  static final String UPSTREAM_TAGS = "upstream";
  static final String REFERENCE_TAGS = "reference-2026-09";
  private record Table(String type, Map<String, List<Object>> mapping, List<String> matchKeys, List<Map<String, Object>> columns,
                       Map<String, Map<String, List<Object>>> filters) {}
  private final Map<String, Table> tables = new LinkedHashMap<>();
  private final OsmTagFilter tagFilter;
  private final String compatibility;

  @SuppressWarnings("unchecked")
  public OsmMappings(Path folder) throws IOException {
    this(folder, UPSTREAM_TAGS);
  }
  public OsmMappings(Path folder, String compatibility) throws IOException {
    this(folder, compatibility, "");
  }

  @SuppressWarnings("unchecked")
  OsmMappings(Path folder, String compatibility, String expectedBaseSha256) throws IOException {
    if (!supportsTagCompatibility(compatibility)) throw new IllegalArgumentException("Unknown tag compatibility: " + compatibility);
    this.compatibility = compatibility;
    var rawTables = new LinkedHashMap<String,Map<String,Object>>();
    var loader = new Load(LoadSettings.builder().build());
    try (var paths = Files.list(folder)) {
      for (Path file : paths.filter(p -> p.toString().endsWith(".yml")).sorted().toList()) {
        var root = (Map<String, Map<String, Object>>) loader.loadFromString(Files.readString(file));
        for (var entry : root.entrySet()) {
          Map<String, Object> row = entry.getValue();
          rawTables.put(entry.getKey(), row);
          if (row.get("mapping") instanceof Map<?, ?>) {
            var mapping=(Map<String,List<Object>>)row.get("mapping");
            // ABT exports the combined mapping with PyYAML safe_dump's default
            // sort_keys=True. Imposm chooses the earliest emitted match, so its
            // effective priority is sorted keys, not the original YAML order.
            // Preserve the original map for inclusion-only extraction recipes.
            tables.put(entry.getKey(), new Table(
            row.get("type").toString(), mapping, mapping.keySet().stream().sorted().toList(),
            (List<Map<String, Object>>) row.get("columns"),
            (Map<String, Map<String, List<Object>>>) row.getOrDefault("filters", Map.of())));
          }
        }
      }
    }
    Path basePath = folder.resolveSibling("imposm_base.yml");
    Map<String,Object> base = Map.of();
    if (!expectedBaseSha256.isEmpty() && (!expectedBaseSha256.matches("[0-9a-f]{64}")
        || !compatibility.equals(UPSTREAM_TAGS) || !Files.isRegularFile(basePath))) {
      throw new IOException("Reviewed Imposm base mapping requires upstream tag compatibility and imposm_base.yml");
    }
    if (compatibility.equals(UPSTREAM_TAGS) && Files.isRegularFile(basePath)) {
      byte[] baseBytes = Files.readAllBytes(basePath);
      if (!expectedBaseSha256.isEmpty() && !expectedBaseSha256.equals(Hashing.sha256().hashBytes(baseBytes).toString())) {
        throw new IOException("Imposm base mapping differs from the reviewed render plan");
      }
      base = (Map<String,Object>) loader.loadFromString(new String(baseBytes, java.nio.charset.StandardCharsets.UTF_8));
    }
    tagFilter = new OsmTagFilter(rawTables, base);
  }

  public SourceFeature prepare(SourceFeature source) { return tagFilter.prepare(source); }
  public String compatibility() { return compatibility; }
  static boolean supportsTagCompatibility(String compatibility) {
    return UPSTREAM_TAGS.equals(compatibility) || REFERENCE_TAGS.equals(compatibility);
  }

  public static boolean truth(Object value) {
    return com.onthegomap.planetiler.util.Imposm3Parsers.bool(value);
  }

  private static boolean matches(Object value, List<Object> choices) {
    return value != null && choices.stream().anyMatch(choice -> "__any__".equals(choice.toString()) || choice.toString().equals(value.toString()));
  }

  public Map<String, Object> row(String tableName, SourceFeature source) {
    return row(tableName,source,true);
  }
  /** Mapping/filter/attribute inspection before an eligible caller requests geometry. */
  public Map<String,Object> rowWithoutArea(String tableName,SourceFeature source) {
    return row(tableName,source,false);
  }
  private Map<String,Object> row(String tableName,SourceFeature source,boolean includeArea) {
    Table table = tables.get(tableName);
    if (table == null) throw new IllegalArgumentException("Unknown OSM mapping table " + tableName);
    if (!(switch (table.type()) {
      case "point" -> source.isPoint();
      case "linestring" -> source.canBeLine();
      case "polygon" -> source.canBePolygon();
      default -> false;
    })) return null;
    return values(table, source.tags(), source, null,includeArea);
  }

  public Map<String,Object> relationMemberRow(String tableName, com.onthegomap.planetiler.reader.osm.OsmElement.Relation relation) {
    Table table = tables.get(tableName);
    if (table == null || !table.type().equals("relation_member")) throw new IllegalArgumentException("Not a relation-member mapping: " + tableName);
    return values(table,tagFilter.filter("relation",relation.tags()),null,-relation.id());
  }

  private Map<String,Object> values(Table table, Map<String,Object> tags, SourceFeature source, Long explicitId) {
    return values(table,tags,source,explicitId,true);
  }
  private Map<String,Object> values(Table table, Map<String,Object> tags, SourceFeature source, Long explicitId,boolean includeArea) {
    for (var filter : table.filters().entrySet()) {
      boolean any = filter.getValue().entrySet().stream().anyMatch(e -> matches(tags.get(e.getKey()), e.getValue()));
      if (filter.getKey().equals("reject") && any || filter.getKey().equals("require") && !any) return null;
    }
    String key = null, value = null;
    for (String candidateKey : table.matchKeys()) {
      if (matches(tags.get(candidateKey), table.mapping().get(candidateKey))) { key = candidateKey; value = tags.get(key).toString(); break; }
    }
    if (key == null) return null;
    Map<String, Object> result = new LinkedHashMap<>();
    for (Map<String, Object> column : table.columns()) {
      String name = column.get("name").toString(), type = column.get("type").toString();
      Object raw = tags.get(String.valueOf(column.get("key")));
      Object converted = switch (type) {
        case "mapping_key" -> key;
        case "mapping_value" -> value;
        case "id" -> explicitId == null ? imposmId(source) : explicitId;
        case "hstore_tags" -> tags;
        case "bool" -> truth(raw);
        case "string" -> raw == null ? "" : raw.toString();
        case "integer" -> integer(raw);
        case "direction" -> com.onthegomap.planetiler.util.Imposm3Parsers.direction(raw);
        case "area" -> includeArea?projectedArea(source):null;
        case "geometry", "validated_geometry", "wayzorder", "member_role", "member_id" -> null;
        default -> throw new IllegalArgumentException("Unhandled mapping column type " + type);
      };
      if (converted != null) result.put(name, converted);
    }
    return result;
  }

  private static Long integer(Object raw) {
    if (raw == null) return null;
    try { return (long) Integer.parseInt(raw.toString()); } catch (NumberFormatException ignored) { return null; }
  }

  public List<Map<String,Object>> areaRules() {
    return tables.entrySet().stream().filter(e -> e.getValue().type().equals("polygon"))
      .map(e -> Map.<String,Object>of("table", e.getKey(), "mapping", e.getValue().mapping(), "filters", e.getValue().filters())).toList();
  }
  public List<Map<String,Object>> relationMemberRules() {
    return tables.entrySet().stream().filter(e -> e.getValue().type().equals("relation_member"))
      .map(e -> Map.<String,Object>of("table",e.getKey(),"mapping",e.getValue().mapping(),"filters",e.getValue().filters())).toList();
  }
  public List<String> extractionFilters(Set<String> selectedTables) {
    var result=new java.util.TreeSet<String>();
    for(String name:selectedTables) {
      Table table=tables.get(name);if(table==null)throw new IllegalArgumentException("Unknown extraction table: "+name);
      var types=switch(table.type()){case "point"->List.of("n");case "polygon"->List.of("w","r");default->throw new IllegalArgumentException("Unsupported extraction table: "+name);};
      for(var entry:table.mapping().entrySet()) {
        String values=entry.getValue().stream().map(Object::toString).collect(java.util.stream.Collectors.joining(","));
        if(values.contains("__any__"))values="";
        for(String type:types)result.add(type+"/"+entry.getKey()+(values.isEmpty()?"":"="+values));
      }
    }
    return List.copyOf(result);
  }

  /** Conservative base-map superset; ordinary OSM buildings are not the visible building source. */
  public List<String> baseExtractionFilters() {
    var keys=new java.util.TreeMap<String,java.util.TreeSet<String>>();
    for(var entry:tables.entrySet()) {
      if(Set.of("building_polygon","building_relation").contains(entry.getKey()))continue;
      for(var mapping:entry.getValue().mapping().entrySet())for(var value:mapping.getValue())keys.computeIfAbsent(mapping.getKey(),key->new java.util.TreeSet<>()).add(value.toString());
    }
    // Internal building paths depend on tags beyond the visible mapping keys.
    keys.computeIfAbsent("man_made",key->new java.util.TreeSet<>()).addAll(org.releasablebasemaptiles.rbt.layers.UtilityRules.buildingTypes());
    keys.computeIfAbsent("tower:type",key->new java.util.TreeSet<>()).add("radar");
    var expressions=new java.util.TreeSet<String>();expressions.add("r/route=road");
    for(var entry:keys.entrySet()) {
      boolean any=entry.getValue().contains("__any__") || entry.getValue().stream().anyMatch(v->v.contains(","));
      // Retain all geometry kinds conservatively, then let the profile apply
      // geometry, name, reject/require and SQL eligibility rules unchanged.
      expressions.add("nwr/"+entry.getKey()+(any?"":"="+String.join(",",entry.getValue())));
    }
    return List.copyOf(expressions);
  }

  public static long imposmId(SourceFeature source) {
    return source instanceof com.onthegomap.planetiler.reader.osm.OsmSourceFeature<?> osm && osm.originalElement().type() == com.onthegomap.planetiler.reader.osm.OsmElement.Type.RELATION ? -source.id() : source.id();
  }

  public static double projectedArea(SourceFeature source) {
    try { return source.polygon().getArea() * EARTH_CIRCUMFERENCE * EARTH_CIRCUMFERENCE; }
    catch (Exception e) { throw new IllegalArgumentException("Cannot calculate projected source area", e); }
  }

  public static double projectedLength(SourceFeature source) {
    try { return source.line().getLength() * EARTH_CIRCUMFERENCE; }
    catch (Exception e) { throw new IllegalArgumentException("Cannot calculate projected source length", e); }
  }
}
