package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImportOsmSourceTest {
  @TempDir Path temporary;

  @Test void rebindsArchivedExtractProofAndKeepsItsVerificationAndSelection() throws Exception {
    Path root = temporary.toRealPath();
    Path input = Files.writeString(root.resolve("copied.osm.pbf"), "OSM payload identity fixture");
    Path proof = root.resolve("transferred-proof.json");
    Path output = root.resolve("local-osm.json");
    ObjectNode saved = proof(input, root, ExtractOsmSource.SCHEMA, "complete");
    saved.put("receipt", root.resolve("old/extract.osm.pbf.source.json").toString());
    saved.put("parentSourceSha256", "a".repeat(64));
    saved.putObject("sourceSelection").putArray("completeLayers").add("barrier_line");
    publish(proof, saved);
    var request = request(input, proof, output);

    var accepted = ImportOsmSource.importSource(request);
    assertEquals(input.toString(), accepted.path("path").asText());
    assertEquals(output.toString(), accepted.path("receipt").asText());
    assertEquals(saved.path("validation"), accepted.path("validation"));
    assertEquals(saved.path("sourceSelection"), accepted.path("sourceSelection"));
    assertEquals(saved.path("parentSourceSha256"), accepted.path("parentSourceSha256"));
    assertEquals(sha(proof), accepted.path("rebind").path("receiptSha256").asText());
    assertTrue(SourceAcquisitionSupport.matchesIdentity(input, accepted.path("source_stamp")));
    assertTrue(same(accepted, ImportOsmSource.importSource(request)));
    assertTrue(same(saved, read(proof)));
  }

  @Test void rejectsUnpinnedProofChangedBytesAndWrongScope() throws Exception {
    Path root = temporary.toRealPath();
    Path input = Files.writeString(root.resolve("copied.osm.pbf"), "original bytes");
    Path proof = root.resolve("transferred-proof.json");
    Path output = root.resolve("local-osm.json");
    var saved = proof(input, root, "bst.rbt.osm-import/v1", "complete");
    saved.putObject("import").put("scope", "regional");
    publish(proof, saved);
    var request = request(input, proof, output);

    assertThrows(IOException.class, () -> ImportOsmSource.importSource(request.deepCopy()
      .put("fromReceiptSha256", "0".repeat(64))));
    assertThrows(IOException.class, () -> ImportOsmSource.importSource(request.deepCopy().put("scope", "planet")));
    Files.writeString(input, "different data");
    assertEquals(saved.path("bytes").asLong(), Files.size(input));
    assertThrows(IOException.class, () -> ImportOsmSource.importSource(request));
    assertFalse(Files.exists(output));
  }

  private static ObjectNode proof(Path input, Path root, String schema, String status) throws Exception {
    var saved = object().put("schema", schema).put("status", status).put("path", root.resolve("old/input.osm.pbf").toString())
      .put("size", Files.size(input)).put("bytes", Files.size(input)).put("sha256", sha(input));
    saved.putObject("validation").put("full_parse", true).put("references_checked", "all");
    return saved;
  }

  private static ObjectNode request(Path input, Path proof, Path output) throws Exception {
    return object().put("schema", "bst.rbt.osm-import/v1").put("scope", "regional").put("input", input.toString())
      .put("receipt", output.toString()).put("fromReceipt", proof.toString()).put("fromReceiptSha256", sha(proof));
  }
}
