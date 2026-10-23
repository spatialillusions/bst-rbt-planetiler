package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Exact parent-input scope; these decisions never authorize arbitrary geometry omissions. */
public final class SourceGeometryReviews {
  public static final Path CONFIG=Path.of("config/source-geometry-exceptions.json");
  private SourceGeometryReviews() {}
  public static Map<Long,String> load(Path config,String inputSha256) throws Exception {
    if(!Files.isRegularFile(config))return Map.of();
    var result=new LinkedHashMap<Long,String>();
    for(var entry:new ObjectMapper().readTree(config.toFile()).path("exceptions")) {
      if(!entry.path("inputSha256").asText().equals(inputSha256) || !entry.path("source").asText().equals("osm") || !entry.path("type").asText().equals("relation"))continue;
      long id=entry.path("id").asLong();String message=entry.path("errorContains").asText();
      if(id<=0 || message.isBlank() || !message.contains(Long.toString(id)) || result.putIfAbsent(id,message)!=null)throw new IllegalArgumentException("Invalid/duplicate scoped source review for relation "+id);
    }
    return Map.copyOf(result);
  }
}
