package org.releasablebasemaptiles.rbt.acquisition;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.JSON;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.object;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StaticSourceSelectionTest {
  @TempDir Path root;

  @BeforeEach void catalog() throws Exception {
    var catalog = object();
    var entries = catalog.putArray("entries");
    for (String id : List.of("first", "second")) {
      Path source = root.resolve(id + ".csv").toAbsolutePath();
      Files.writeString(source, "id,name\n1,fixture\n");
      entries.addObject().put("id", id).put("format", "csv").put("localSource", source.toString());
    }
    entries.addObject().put("id", "overture").put("format", "geoparquet");
    Files.writeString(root.resolve("catalog.json"), catalog.toString());
  }

  @Test void refusesInvalidSelectionsBeforeCreatingStoreOrCohort() throws Exception {
    for (String selection : List.of("\"first\"", "null", "[]", "[1]", "[\"first\",\"typo\"]",
      "[\"first\",\"first\"]", "[\"first\",\"overture\"]")) {
      var request = request();
      request.set("only", JSON.readTree(selection));
      assertThrows(IOException.class, () -> AcquireSources.acquireStatic(request), selection);
      assertFalse(Files.exists(root.resolve("store")), selection);
      assertFalse(Files.exists(root.resolve("cohort")), selection);
    }
  }

  @Test void explicitSelectionAndOmissionRetainTheirCatalogSemantics() throws Exception {
    var request = request();
    request.putArray("only").add("second");
    var selected = AcquireSources.acquireStatic(request);
    assertEquals(1, selected.path("files").size());
    assertEquals("second", selected.path("files").get(0).path("id").asText());
    assertEquals(0, selected.path("downloadedBytes").asLong(-1));

    request.remove("only");
    request.put("cohort", root.resolve("all").toString());
    var all = AcquireSources.acquireStatic(request);
    assertEquals(2, all.path("files").size());
    assertEquals("first", all.path("files").get(0).path("id").asText());
    assertEquals("second", all.path("files").get(1).path("id").asText());
  }

  private ObjectNode request() {
    return object().put("catalog", root.resolve("catalog.json").toString()).put("offline", true)
      .put("store", root.resolve("store").toString()).put("cohort", root.resolve("cohort").toString());
  }
}
