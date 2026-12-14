package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.io.WKBWriter;

class SourceReadersAndDamTargetsTest {
  @TempDir Path root;

  @Test void spatialIndexPublishesUsableIndexAndUnchangedMemberPins() throws Exception {
    String configuration = System.getProperty("rbt.test.gdalConfiguration"); Assumptions.assumeTrue(configuration != null);
    Path context = root.resolve("context"), prepared = context.resolve("test-data/prepared/auxiliary/osm_ocean"); Files.createDirectories(prepared);
    Path gpkg = root.resolve("source.gpkg"), shp = prepared.resolve("ocean.shp");
    var geometry = new GeometryFactory().createPolygon(new Coordinate[]{new Coordinate(18, 59), new Coordinate(19, 59), new Coordinate(19, 60), new Coordinate(18, 59)});
    try (var gdal = new GdalVectorIo(Path.of(configuration))) {
      try (var writer = gdal.create(gpkg, "source", List.of(new GdalVectorIo.Field("name", 4)), 3)) {
        writer.write(new GdalVectorIo.Feature(Map.of("name", "ocean"), new WKBWriter().write(geometry)));
      }
      gdal.translate(gpkg, "source", shp, "ocean", "POLYGON", false, true, "ESRI Shapefile");
    }
    ObjectNode state = object().put("status", "complete"); state.putArray("validations").addObject().put("path", shp.toString());
    var members = state.putArray("members");
    for (String suffix : List.of(".shp", ".shx", ".dbf", ".prj", ".cpg")) {
      Path path = prepared.resolve("ocean" + suffix);
      var member = members.addObject().put("path", path.toString()).put("bytes", Files.size(path)).put("sha256", sha(path));
      member.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
    }
    publish(prepared.resolve("prepared.json"), state);
    Path receipt = context.resolve("index.json");
    ObjectNode request = object().put("action", "ocean-index").put("context", context.toString()).put("output", receipt.toString()).put("gdalConfiguration", configuration);
    JsonNode result = PrepareSourceReaders.prepare(request);
    assertEquals(1, result.path("features").asInt()); assertEquals(5, result.path("source_members").size());
    assertTrue(same(result, PrepareSourceReaders.prepare(request)));
    assertFalse(Files.exists(Path.of(shp.toString().replace(".shp", ".qix.pending.json"))));
  }

  @Test void baselineContainsAllRequiredGroupsAndRejectsDrift() throws Exception {
    Path context = root.resolve("context"); Files.createDirectories(context);
    Path payload = context.resolve("payload.bin"); Files.writeString(payload, "fixture");
    for (var entry : PrepareSourceReaders.manifests().entrySet()) {
      ObjectNode state = object().put("status", "complete");
      if (entry.getKey().equals("admin")) {
        var outputs = state.putArray("outputs");
        for (String layer : List.of("adm0_line", "adm0_label", "adm1_line", "adm1_label", "adm2_line", "adm2_label")) outputs.addObject().put("layer", layer)
          .put("path", payload.toString()).put("bytes", Files.size(payload)).put("sha256", sha(payload));
      } else {
        state.put("path", payload.toString()).put("bytes", Files.size(payload)).put("sha256", sha(payload));
        state.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(payload)));
      }
      publish(context.resolve(entry.getValue()), state);
    }
    ObjectNode request = object().put("action", "baseline").put("context", context.toString()).put("output", context.resolve("baseline.json").toString());
    JsonNode result = PrepareSourceReaders.prepare(request); assertEquals(13, result.path("groups").size());
    Files.writeString(payload, "changed"); request.put("output", context.resolve("changed.json").toString());
    assertThrows(Exception.class, () -> PrepareSourceReaders.prepare(request));
  }

  @Test void damTargetsUseNativeFilterAndJavaMemberChecksWithCompatibleReceipts() throws Exception {
    Path osmium = osmium();
    Path context = Files.createDirectory(root.resolve("context")).toRealPath();
    Files.createDirectories(context.resolve("config"));
    for (String name : List.of("dam-target-filters.json", "osm-area-rules.json", "osm-relation-member-rules.json")) Files.copy(Path.of("config", name), context.resolve("config").resolve(name));
    Path input = pbf(osmium, "complete", "<relation id='20'><member type='way' ref='10' role='outer'/><tag k='type' v='multipolygon'/><tag k='waterway' v='dam'/></relation>");
    ObjectNode parent = object().put("status", "complete").put("bytes", Files.size(input)).put("sha256", sha(input));
    Path parentReceipt = Path.of(input + ".source.json");
    parent.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(input)));
    publish(parentReceipt, parent);
    Path output = context.resolve("extracts/dams.osm.pbf");
    ObjectNode request = object().put("context", context.toString()).put("input", input.toString()).put("output", output.toString())
      .put("workDirectory", context.resolve("work").toString()).put("osmium", osmium.toString()).put("maximumOutputBytes", 1024 * 1024)
      .put("maximumContextBytes", 1024 * 1024).put("reserveBytes", 0);
    JsonNode state = PrepareDamTargets.prepare(request); assertEquals("complete", state.path("status").asText());
    PrepareDamContext.validateTargetReceipt(output, sha(input), sha(output));
    assertTrue(same(state, PrepareDamTargets.prepare(request)));
    Files.delete(parentReceipt);
    assertTrue(same(state, PrepareDamTargets.prepare(request)));
    assertFalse(Files.exists(Path.of(input + ".identity.json")));
    parent.remove("fileIdentity");
    parent.put("sha256", "0".repeat(64));
    publish(parentReceipt, parent);
    assertThrows(java.io.IOException.class, () -> PrepareDamTargets.prepare(request));
    try (var paths = Files.list(context.resolve("work/context"))) { assertEquals(0, paths.count()); }
  }

  @Test void javaMembershipCheckerPreservesIgnoredAreasAndWaterwayRoles() throws Exception {
    Path osmium = osmium();
    Path missingArea = pbf(osmium, "missing-area", "<relation id='20'><member type='way' ref='999' role='outer'/><tag k='type' v='multipolygon'/><tag k='waterway' v='dam'/></relation>");
    var result = check(missingArea, "missing"); assertEquals(1, result.area().path("missingRequiredWayMembers").asInt());
    Path ignoredArea = pbf(osmium, "ignored-area", "<relation id='20'><member type='way' ref='999' role='outer'/><tag k='type' v='multipolygon'/></relation>");
    result = check(ignoredArea, "ignored"); assertEquals(0, result.area().path("missingRequiredWayMembers").asInt()); assertEquals(1, result.area().path("missingIgnoredWayMembers").asInt());
    Path sideStream = pbf(osmium, "side-stream", "<relation id='20'><member type='way' ref='999' role='side_stream'/><tag k='type' v='waterway'/><tag k='waterway' v='river'/></relation>");
    result = check(sideStream, "side"); assertEquals(0, result.waterway().path("missingRequiredWayMembers").asInt());
    Path mainStream = pbf(osmium, "main-stream", "<relation id='20'><member type='way' ref='999' role='main_stream'/><tag k='type' v='waterway'/><tag k='waterway' v='river'/></relation>");
    result = check(mainStream, "main"); assertEquals(1, result.waterway().path("missingRequiredWayMembers").asInt());
  }

  private DamReferenceCheck.Reports check(Path source, String name) throws Exception {
    return DamReferenceCheck.check(source, root.resolve(name), Path.of("config/osm-area-rules.json"), Path.of("config/osm-relation-member-rules.json"), 1024 * 1024, sha(source));
  }
  private Path osmium() {
    String executable = System.getProperty("rbt.test.osmium"); Assumptions.assumeTrue(executable != null, "Set rbt.test.osmium for native filter qualification"); return Path.of(executable);
  }
  private Path pbf(Path osmium, String name, String relation) throws Exception {
    Path xml = root.resolve(name + ".osm"), pbf = root.resolve(name + ".osm.pbf");
    Files.writeString(xml, "<osm version='0.6'><node id='1' lat='59' lon='18'/><node id='2' lat='59' lon='19'/><node id='3' lat='60' lon='19'/>"
      + "<way id='10'><nd ref='1'/><nd ref='2'/><nd ref='3'/><nd ref='1'/><tag k='waterway' v='dam'/></way>" + relation + "</osm>");
    Process process = new ProcessBuilder(osmium.toString(), "cat", xml.toString(), "-o", pbf.toString()).redirectError(root.resolve(name + ".stderr.log").toFile()).start();
    assertEquals(0, process.waitFor()); return pbf;
  }
}
