package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CountryRenderCommandTest {
  @TempDir Path temporary;

  @Test void printedRequestReplaysTheSamePlanWithoutCreatingAWorkspace() throws Exception {
    Path root = temporary.toRealPath();
    Path context = Files.createDirectory(root.resolve("source context"));
    for (String name : List.of("config/layer-contract.json", "config/toolchain-lock.json",
        "config/source-credits.json", "vendor/rbt-schema-provenance.json", "vendor/rbt-schema/import/osm/water_polygon.yml",
        "vendor/rbt-schema/import/imposm_base.yml")) {
      Files.createDirectories(context.resolve(name).getParent());
      Files.copy(Path.of(name), context.resolve(name));
    }
    Path osm = Files.writeString(root.resolve("prepared.osm.pbf"), "planning fixture");
    Path receipt = root.resolve("verified.json");
    var pin = object().put("schema", "bst.rbt.osm-import/v1").put("status", "complete")
        .put("path", osm.toString()).put("bytes", Files.size(osm)).put("sha256", sha(osm));
    pin.putObject("validation").put("full_parse", true);
    pin.putObject("import").put("scope", "regional");
    pin.set("source_stamp", JSON.valueToTree(SourceAcquisitionSupport.identity(osm)));
    publish(receipt, pin);

    Path work = root.resolve("render work");
    var flags = new ArrayList<>(List.of("--context", context.toString(), "--work-directory=" + work,
        "--osm-receipt", receipt.toString(), "--bounds", "-10, 20, -9, 21", "--scratch-bytes", "1048576",
        "--maximum-archive-bytes=1048576", "--minimum-free-bytes", "0", "--memory-mib", "1024",
        "--heap-mib", "512", "--threads", "1", "--layers", "barrier_line", "--format", "mbtiles",
        "--region", "candidate"));
    var invocation = CountryRenderCommand.parse(flags);
    assertFalse(invocation.inspection());
    var expected = PublicRender.plan(invocation.request()).document();

    flags.add("--print-request");
    var print = CountryRenderCommand.parse(flags);
    assertTrue(print.inspection());
    var replay = JSON.readTree(JSON.writeValueAsBytes(print.request()));
    assertEquals("country", replay.path("scope").asText());
    assertEquals("upstream", replay.path("tagCompatibility").asText());
    assertEquals(expected, PublicRender.plan(replay).document());

    flags.removeLast();
    flags.add("--plan-only");
    var preview = CountryRenderCommand.parse(flags);
    assertTrue(preview.inspection());
    assertEquals(expected, PublicRender.run(preview.request()));
    assertFalse(Files.exists(work));
    flags.add("--tag-compatibility=reference-2026-09");
    var legacy = CountryRenderCommand.parse(flags);
    assertEquals("reference-2026-09", PublicRender.plan(legacy.request()).document().path("render").path("tagCompatibility").asText());
    flags.set(flags.size()-1, "--tag-compatibility=unknown");
    assertThrows(IllegalArgumentException.class, () -> CountryRenderCommand.parse(flags));

    pin.putObject("import").put("scope", "planet");
    checkpoint(receipt, pin);
    assertThrows(java.io.IOException.class, print::execute);
    assertFalse(Files.exists(work));
  }

  @Test void malformedOptionsFailClosed() {
    for (List<String> flags : List.of(List.of("--context", "--plan-only"),
        List.of("--scratch-bytes", "9223372036854775808"), List.of("--planet"),
        List.of("--bounds=1,2,NAN,4"), List.of("--plan-only=true"),
        List.of("--context=a", "--context=b"), List.of("--request", "alternate.json"))) {
      assertThrows(IllegalArgumentException.class, () -> CountryRenderCommand.parse(flags), flags.toString());
    }
    var failure = assertThrows(IllegalArgumentException.class, () -> CountryRenderCommand.parse(List.of()));
    assertTrue(failure.getMessage().contains("--context"));
  }
}
