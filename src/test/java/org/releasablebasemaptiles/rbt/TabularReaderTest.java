package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TabularReaderTest {
  @TempDir Path temporary;
  @Test void bomQuotingAndLeadingZerosArePreserved() throws Exception {
    Path input = temporary.resolve("sample.csv"); Files.writeString(input, "\ufeffID,NAME\n001,\"A, B\"\n002,\"line\nnext\"\n");
    var rows = new ArrayList<Map<String,Object>>();
    assertEquals(2, TabularReader.read(input, ',', Set.of("id", "name"), rows::add));
    assertEquals("001", rows.getFirst().get("id")); assertEquals("A, B", rows.getFirst().get("name")); assertEquals("line\nnext", rows.getLast().get("name"));
  }
  @Test void missingHeadersAndMalformedRowsFail() throws Exception {
    Path input = temporary.resolve("bad.tsv"); Files.writeString(input, "id\n1\n");
    assertThrows(IllegalArgumentException.class, () -> TabularReader.read(input, '\t', Set.of("id", "name"), row -> {}));
    Files.writeString(input, "id\tname\n1\tname\textra\n");
    assertThrows(Exception.class, () -> TabularReader.read(input, '\t', Set.of("id", "name"), row -> {}));
  }
  @Test void explicitlyEmptyRegionalSourcesStillRequireTheirHeaders() throws Exception {
    Path input = temporary.resolve("empty.tsv"); Files.writeString(input,"id\tname\n");
    assertEquals(0,TabularReader.read(input,'\t',Set.of("id","name"),row -> fail("No rows expected"),true));
    assertThrows(IllegalArgumentException.class,() -> TabularReader.read(input,'\t',Set.of("id","name"),row -> {}));
    Files.writeString(input,"id\n");
    assertThrows(IllegalArgumentException.class,() -> TabularReader.read(input,'\t',Set.of("id","name"),row -> {},true));
  }
}
