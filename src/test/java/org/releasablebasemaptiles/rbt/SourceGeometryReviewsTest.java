package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceGeometryReviewsTest {
  @TempDir Path temporary;
  @Test void reviewsRequireExactParentSourceRelationAndIdSpecificDiagnostic() throws Exception {
    Path file=temporary.resolve("reviews.json");var entry=Map.of("inputSha256","parent","source","osm","type","relation","id",123,"errorContains","multipolygon 123: no rings");
    new ObjectMapper().writeValue(file.toFile(),Map.of("exceptions",List.of(entry)));
    assertEquals(Map.of(123L,"multipolygon 123: no rings"),SourceGeometryReviews.load(file,"parent"));
    assertTrue(SourceGeometryReviews.load(file,"different-parent").isEmpty());
    assertTrue(SourceGeometryReviews.load(temporary.resolve("absent.json"),"parent").isEmpty());
    new ObjectMapper().writeValue(file.toFile(),Map.of("exceptions",List.of(entry,entry)));
    assertThrows(IllegalArgumentException.class,()->SourceGeometryReviews.load(file,"parent"));
    var invalid=new java.util.HashMap<String,Object>(entry);invalid.put("errorContains","all geometry failures");
    new ObjectMapper().writeValue(file.toFile(),Map.of("exceptions",List.of(invalid)));
    assertThrows(IllegalArgumentException.class,()->SourceGeometryReviews.load(file,"parent"));
  }
}
