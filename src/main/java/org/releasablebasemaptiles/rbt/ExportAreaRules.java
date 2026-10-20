package org.releasablebasemaptiles.rbt;

import java.nio.file.Path;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Generate the extractor's eligibility rules using the same reviewed YAML parser as the profile. */
public final class ExportAreaRules {
  private ExportAreaRules() {}
  public static void main(String[] args) throws Exception {
    var mappings = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"));
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of("config/osm-area-rules.json").toFile(), mappings.areaRules());
  }
}
