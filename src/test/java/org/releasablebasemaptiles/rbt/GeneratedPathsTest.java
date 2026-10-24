package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GeneratedPathsTest {
  @TempDir Path temporary;

  @Test void canonicalDestinationDoesNotCreateDirectories() throws Exception {
    Path future = temporary.resolve("not-created/nested/report.json");
    assertEquals(temporary.toRealPath().resolve("not-created/nested/report.json"), GeneratedPaths.canonical(future));
    assertFalse(Files.exists(future.getParent()));
  }

  @Test void logicalAndPhysicalOutputNamesShareTheSameBoundary() throws Exception {
    Path logical = Path.of("test-output");
    Path physical = logical.toRealPath();
    assertEquals(GeneratedPaths.canonical(logical.resolve("storage-path-control/future.json")),
      GeneratedPaths.canonical(physical.resolve("storage-path-control/future.json")));
  }

  @Test void archiveWriterRejectsAnUnrelatedOutputBeforeReadingInput() {
    Path outside = temporary.resolve("report.json");
    assertThrows(IllegalArgumentException.class, () ->
      ValidateArchive.main(new String[] {temporary.resolve("missing.mbtiles").toString(), outside.toString()}));
    assertFalse(Files.exists(outside));
  }
}
