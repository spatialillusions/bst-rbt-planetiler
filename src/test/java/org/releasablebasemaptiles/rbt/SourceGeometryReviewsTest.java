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
  @Test void europeDamReviewDoesNotAuthorizeItsFilteredInputOrAnotherParent() throws Exception {
    var config=Path.of("config/source-geometry-exceptions.json");
    var reviews=SourceGeometryReviews.load(config,"bdfbb169f702d498d17fe600973b78969119b1bdb25574f7d216c5eb7e40e0a6");
    assertEquals(java.util.Set.of(19671106L,10626307L,20082614L),reviews.keySet());
    assertEquals("error building multipolygon 19671106: 1 unclosed rings discarded while retaining 4 closed rings",reviews.get(19671106L));
    assertTrue(SourceGeometryReviews.load(config,"e9185e123a3996560252cdcdf0d5790ac22c3b1661b38a99099068476fac5839").isEmpty());
    assertTrue(SourceGeometryReviews.load(config,"d63355446b7b580b4c616b158c9caaf473e6e4a2efefbab57edcbae5630534db").isEmpty());
    assertTrue(SourceGeometryReviews.load(config,"bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed").isEmpty());
  }
  @Test void europeKnownBadGraphsRequireExactParentAndTheirOwnGeometryCauses() throws Exception {
    var config=Path.of("config/source-geometry-exceptions.json");
    var europe=SourceGeometryReviews.load(config,"bdfbb169f702d498d17fe600973b78969119b1bdb25574f7d216c5eb7e40e0a6");
    var sweden=SourceGeometryReviews.load(config,"312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e");
    for(long id:List.of(10626307L,20082614L)) {
      assertEquals(sweden.get(id),europe.get(id));
      var cause=new com.onthegomap.planetiler.geo.GeometryException("osm_invalid_multipolygon",europe.get(id));
      assertTrue(RbtProfile.matchesDiagnosedSourceFailure(id,new IllegalArgumentException("Cannot calculate projected source area",cause),europe));
      assertFalse(RbtProfile.matchesDiagnosedSourceFailure(id,new IllegalArgumentException(europe.get(id)),europe));
      assertFalse(RbtProfile.matchesDiagnosedSourceFailure(id,new com.onthegomap.planetiler.geo.GeometryException("other","unrelated geometry cause"),europe));
      assertFalse(RbtProfile.matchesDiagnosedSourceFailure(id+1,cause,europe));
    }
    assertTrue(SourceGeometryReviews.load(config,"d5cddc99e9c38bf7d2fbe71eed9622e2ad4d030be74e372cf4973b3de68f2d89").isEmpty());
    assertTrue(SourceGeometryReviews.load(config,"bbfc6b4cadaf86e854fcae040e1db709f837f2f1e91c527139391edf661e60ed").isEmpty());
  }
  @Test void reviewedSwedenFailuresRemainBoundToExactInputIdsAndSdkGeometryCauses() throws Exception {
    var input="312615902ee60032241d3aef146ea7e72eb294f7720b91948fa4392479c9517e";
    var reviews=SourceGeometryReviews.load(Path.of("config/source-geometry-exceptions.json"),input);
    assertEquals(java.util.Set.of(10626307L,20082614L),reviews.keySet());
    for(long id:reviews.keySet()) {
      var geometry=new com.onthegomap.planetiler.geo.GeometryException("osm_invalid_multipolygon",reviews.get(id));
      assertTrue(RbtProfile.matchesDiagnosedSourceFailure(id,new IllegalArgumentException("Cannot calculate projected source area",geometry),reviews));
      assertFalse(RbtProfile.matchesDiagnosedSourceFailure(id,new IllegalArgumentException(reviews.get(id)),reviews));
      assertFalse(RbtProfile.matchesDiagnosedSourceFailure(id,new com.onthegomap.planetiler.geo.GeometryException("other","unrelated failure"),reviews));
    }
    assertTrue(SourceGeometryReviews.load(Path.of("config/source-geometry-exceptions.json"),"d5cddc99e9c38bf7d2fbe71eed9622e2ad4d030be74e372cf4973b3de68f2d89").isEmpty());
  }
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
