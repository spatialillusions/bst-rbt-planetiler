package org.releasablebasemaptiles.rbt;

import com.onthegomap.planetiler.geo.GeometryException;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.reader.osm.OsmReader;
import com.onthegomap.planetiler.reader.osm.OsmRelationInfo;
import com.onthegomap.planetiler.reader.osm.OsmSourceFeature;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.locationtech.jts.geom.Geometry;

/** Imposm read-time filtering, modeled by the pinned upstream tests/imposm_tag_filter.py. */
public final class OsmTagFilter {
  private record Filter(Map<String,Set<String>> mappings, Set<String> extra, boolean loadAll, Set<String> exclude) {
    boolean keeps(String key, Object value) {
      if (loadAll) return !exclude.contains(key);
      var values = mappings.get(key);
      return extra.contains(key) || values != null && (values.contains("__any__") || value != null && values.contains(value.toString()));
    }
  }
  private final Map<String,Filter> filters = new HashMap<>();
  @SuppressWarnings("unchecked")
  public OsmTagFilter(Map<String,Map<String,Object>> tables, Map<String,Object> base) {
    var tags = (Map<String,Object>) base.getOrDefault("tags", Map.of());
    for (String element : List.of("node", "way", "relation")) {
      Set<String> mappingTypes = switch(element) { case "node" -> Set.of("point"); case "way" -> Set.of("linestring", "polygon"); default -> Set.of("linestring", "polygon", "relation", "relation_member"); };
      Set<String> extraTypes = element.equals("node") ? Set.of("point", "relation_member") : element.equals("way") ? Set.of("linestring", "polygon", "relation_member") : mappingTypes;
      var mappings = new HashMap<String,Set<String>>(); var extra = new HashSet<String>(); extra.add("area");
      for (Object value : (List<Object>) tags.getOrDefault("include", List.of())) extra.add(value.toString());
      if (element.equals("relation")) mappings.put("type", new HashSet<>(Set.of("multipolygon", "boundary", "land_area")));
      for (var table : tables.values()) {
        String type = table.get("type").toString();
        if (mappingTypes.contains(type) || type.equals("geometry")) {
          addMapping(mappings, (Map<String,List<Object>>) table.getOrDefault("mapping", Map.of()));
          for (var sub : ((Map<String,Map<String,Object>>) table.getOrDefault("mappings", Map.of())).values()) addMapping(mappings, (Map<String,List<Object>>) sub.getOrDefault("mapping", Map.of()));
          var typed = (Map<String,Map<String,List<Object>>>) table.getOrDefault("type_mappings", Map.of());
          if (element.equals("node")) addMapping(mappings, typed.getOrDefault("points", Map.of()));
          if (element.equals("way")) addMapping(mappings, typed.getOrDefault("linestrings", typed.getOrDefault("polygons", Map.of())));
        }
        if (extraTypes.contains(type) || type.equals("geometry")) {
          for (var column : (List<Map<String,Object>>) table.getOrDefault("columns", List.of())) {
            if (column.get("key") != null) extra.add(column.get("key").toString());
            for (Object key : (List<Object>) column.getOrDefault("keys", List.of())) extra.add(key.toString());
          }
          var tableFilters = (Map<String,Object>) table.getOrDefault("filters", Map.of());
          for (var pair : (List<List<Object>>) tableFilters.getOrDefault("exclude_tags", List.of())) extra.add(pair.getFirst().toString());
          if (Set.of("polygon", "relation", "relation_member").contains(type) && table.containsKey("relation_types")) extra.add("type");
        }
      }
      var exclude = new HashSet<String>(); for (Object value : (List<Object>) tags.getOrDefault("exclude", List.of())) exclude.add(value.toString());
      filters.put(element, new Filter(mappings, extra, Boolean.TRUE.equals(tags.get("load_all")), exclude));
    }
  }
  private static void addMapping(Map<String,Set<String>> target, Map<String,List<Object>> input) {
    input.forEach((key,values) -> { var destination = target.computeIfAbsent(key, unused -> new HashSet<>()); if (values != null) values.forEach(v -> destination.add(v.toString())); });
  }
  public Map<String,Object> filter(String element, Map<String,Object> tags) {
    var result = new LinkedHashMap<String,Object>(); var rule = filters.get(element);
    tags.forEach((key,value) -> { if (rule.keeps(key,value)) result.put(key,value); }); return result;
  }
  public SourceFeature prepare(SourceFeature source) {
    String kind = source instanceof OsmSourceFeature<?> osm ? switch(osm.originalElement().type()) {
      case NODE -> "node"; case WAY -> "way"; case RELATION -> "relation"; default -> source.isPoint() ? "node" : "way";
    } : source.isPoint() ? "node" : "way";
    return new FilteredFeature(source, filter(kind, source.tags()));
  }
  private static final class FilteredFeature extends SourceFeature implements OsmSourceFeature<OsmElement> {
    private final SourceFeature original;
    FilteredFeature(SourceFeature original, Map<String,Object> tags) { super(tags,original.getSource(),original.getSourceLayer(),null,original.id()); this.original = original; }
    @Override public Geometry worldGeometry() throws GeometryException { return original.worldGeometry(); }
    @Override public Geometry latLonGeometry() throws GeometryException { return original.latLonGeometry(); }
    @Override public boolean isPoint() { return original.isPoint(); }
    @Override public boolean canBeLine() { return original.canBeLine(); }
    @Override public boolean canBePolygon() { return original.canBePolygon(); }
    @Override protected Geometry computeLine() throws GeometryException { return original.line(); }
    @Override protected Geometry computePolygon() throws GeometryException { return original.polygon(); }
    @Override public <T extends OsmRelationInfo> List<OsmReader.RelationMember<T>> relationInfo(Class<T> type, boolean includeSuperRelations) { return original.relationInfo(type,includeSuperRelations); }
    @Override public boolean hasRelationInfo() { return original.hasRelationInfo(); }
    @Override public OsmElement originalElement() { return original instanceof OsmSourceFeature<?> osm ? osm.originalElement() : new OsmElement.Other(original.id(), original.tags(), null); }
  }
}
