package org.releasablebasemaptiles.rbt;

import java.nio.file.Path;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Generate the extractor's eligibility rules using the same reviewed YAML parser as the profile. */
public final class ExportAreaRules {
  private ExportAreaRules() {}
  public static void main(String[] args) throws Exception {
    var mappings = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"));
    var json = new ObjectMapper();
    for (var item : java.util.Map.of("config/osm-area-rules.json",mappings.areaRules(),"config/osm-relation-member-rules.json",mappings.relationMemberRules(),"config/osm-global-place-filters.json",mappings.extractionFilters(java.util.Set.of("city_point","island_point","island_polygon")),"config/osm-base-filters.json",mappings.baseExtractionFilters()).entrySet()) {
      var file = Path.of(item.getKey());
      if (java.util.Arrays.asList(args).contains("--check")) {
        if (!json.readTree(file.toFile()).equals(json.valueToTree(item.getValue()))) throw new IllegalStateException("Generated OSM rules differ: " + file);
      } else if(!java.nio.file.Files.exists(file) || !json.readTree(file.toFile()).equals(json.valueToTree(item.getValue()))) {
        // Map.of iteration order varies between JVMs. Do not rewrite unchanged
        // logical rules and invalidate source provenance merely because keys move.
        json.copy().enable(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).writerWithDefaultPrettyPrinter().writeValue(file.toFile(),item.getValue());
      }
    }
  }
}
