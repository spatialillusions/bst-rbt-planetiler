package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Envelope;
import org.releasablebasemaptiles.rbt.acquisition.OvertureAcquisition;

class PrepareOvertureInputsTest {
  private static final String RELEASE = "2026-11-17.0";
  private static final String BUILDINGS = "buildings/building";
  private static final String LAND_COVER = "base/land_cover";
  private static final String BUCKET = "https://overturemaps-us-west-2.s3.us-west-2.amazonaws.com/release/";

  @TempDir Path temp;

  @Test void bindsNativeReceiptToTheExistingGlobalManifestContract() throws Exception {
    var fixture = fixture();
    Path output = Path.of(text(fixture.request(), "output"));
    Path sourceReceipt = Path.of(fixture.building() + ".source.json");
    String sourceReceiptSha = sha(sourceReceipt);
    ObjectNode prepared = PrepareOvertureInputs.prepare(fixture.request());
    assertEquals(1, prepared.path("formatVersion").asInt());
    assertEquals("overture-raw-inputs", prepared.path("id").asText());
    assertEquals(sha(fixture.syncReceipt()), prepared.path("pins").path("overtureSyncReceiptSha256").asText());
    assertEquals(read(fixture.plan()).path("planSha256"), prepared.path("pins").path("overturePlanSha256"));
    var file = prepared.path("files").get(0);
    assertEquals(1, prepared.path("files").size());
    assertEquals(Files.size(fixture.building()), file.path("bytes").asLong());
    assertEquals(sha(fixture.building()), file.path("sha256").asText());
    assertEquals(sourceReceiptSha, file.path("downloadManifestSha256").asText());
    assertEquals(sourceReceiptSha, sha(sourceReceipt));
    assertFalse(Files.exists(Path.of(fixture.building() + ".identity.json")));
    assertTrue(same(prepared, PrepareOvertureInputs.prepare(fixture.request())));
    assertEquals(List.of(fixture.building()), RawBuildingInputs.load(output, new Envelope(-180, 180, -85, 85), fixture.context()).paths());

    var legacy = fixture.request().deepCopy().put("output", temp.resolve("legacy.json").toString());
    legacy.remove(List.of("plan", "syncReceipt"));
    var legacyManifest = PrepareOvertureInputs.prepare(legacy);
    assertFalse(legacyManifest.path("pins").has("overtureSyncReceiptSha256"));
    assertEquals(prepared.path("files"), legacyManifest.path("files"));
  }

  @Test void rejectsUnpairedInputsAndAReceiptForAnotherPlanReleaseOrStore() throws Exception {
    var fixture = fixture();
    var incomplete = fixture.request().deepCopy();
    incomplete.remove("plan");
    assertRejected(fixture, incomplete, "Supply both plan and syncReceipt");
    assertRejected(fixture, fixture.request().deepCopy().put("scope", "regional"), "requires global scope");
    var receipt = (ObjectNode) read(fixture.syncReceipt());
    var forgedStore = Files.createDirectory(temp.resolve("another-store"));
    for (var change : List.of(
        receipt.deepCopy().put("release", "2026-11-18.0"),
        receipt.deepCopy().put("store", forgedStore.toString()),
        receipt.deepCopy().put("planSha256", "a".repeat(64)),
        receipt.deepCopy().put("status", "failed"))) {
      checkpoint(fixture.syncReceipt(), change);
      assertRejected(fixture, fixture.request(), "selected plan, release and store");
    }
    checkpoint(fixture.syncReceipt(), receipt);
    Path proof = fixture.plan().resolveSibling("listing-buildings.xml");
    Files.writeString(proof, "Changed listing proof");
    assertRejected(fixture, fixture.request(), "Listing proof changed");
  }

  @Test void rejectsDuplicateMissingExtraOrCorruptSyncMembers() throws Exception {
    var fixture = fixture();
    var receipt = (ObjectNode) read(fixture.syncReceipt());
    var building = (ObjectNode) receipt.path("files").get(1);
    var changed = receipt.deepCopy();
    changed.withArray("files").add(building);
    checkpoint(fixture.syncReceipt(), changed);
    assertRejected(fixture, fixture.request(), "Unexpected or duplicate");
    changed = receipt.deepCopy();
    changed.withArray("files").remove(1);
    checkpoint(fixture.syncReceipt(), changed);
    assertRejected(fixture, fixture.request(), "complete, nonempty building product");
    changed = receipt.deepCopy();
    changed.withArray("files").add(building.deepCopy().put("path", RELEASE + "/products/buildings/building/extra.parquet"));
    checkpoint(fixture.syncReceipt(), changed);
    assertRejected(fixture, fixture.request(), "Unexpected or duplicate");
    changed = receipt.deepCopy();
    ((ObjectNode) changed.path("files").get(1)).remove("parquet");
    checkpoint(fixture.syncReceipt(), changed);
    assertRejected(fixture, fixture.request(), "lacks native GeoParquet verification");
    changed = receipt.deepCopy();
    ((ObjectNode) changed.path("files").get(1)).put("sha256", "a".repeat(64));
    checkpoint(fixture.syncReceipt(), changed);
    assertRejected(fixture, fixture.request(), "differs from download provenance");
    checkpoint(fixture.syncReceipt(), receipt);
    var sidecarPath = Path.of(fixture.building() + ".source.json");
    var sidecar = (ObjectNode) read(sidecarPath);
    checkpoint(sidecarPath, sidecar.deepCopy().put("etag", "wrong-etag"));
    assertRejected(fixture, fixture.request(), "differs from download provenance");
    checkpoint(sidecarPath, sidecar);
    byte[] changedBytes = Files.readAllBytes(fixture.building());
    changedBytes[16] ^= 1;
    Files.write(fixture.building(), changedBytes);
    assertRejected(fixture, fixture.request(), "file identity changed");
  }

  @Test void checksTheCurrentContextCatalogAgainstThePlanMembers() throws Exception {
    var fixture = fixture();
    Path catalog = fixture.context().resolve("config/auxiliary-sources.json");
    var source = (ObjectNode) read(catalog);
    var duplicate = source.deepCopy();
    duplicate.withArray("entries").add(source.path("entries").get(1));
    checkpoint(catalog, duplicate);
    assertRejected(fixture, fixture.request(), "context catalog differ");
    var missing = source.deepCopy();
    missing.withArray("entries").remove(1);
    checkpoint(catalog, missing);
    assertRejected(fixture, fixture.request(), "context catalog inventory differ");
    var extra = source.deepCopy();
    extra.withArray("entries").add(((ObjectNode) source.path("entries").get(1)).deepCopy()
      .put("id", "overture/buildings/building/extra.parquet").put("path", "overture/" + RELEASE + "/products/buildings/building/extra.parquet"));
    checkpoint(catalog, extra);
    assertRejected(fixture, fixture.request(), "context catalog differ");
  }

  private static void assertRejected(Fixture fixture, ObjectNode request, String reason) throws Exception {
    IOException problem = assertThrows(IOException.class, () -> PrepareOvertureInputs.prepare(request));
    assertTrue(problem.getMessage().contains(reason), problem.getMessage());
    assertFalse(Files.exists(Path.of(text(fixture.request(), "output"))));
  }

  private Fixture fixture() throws Exception {
    Path root = temp.toRealPath();
    Path context = Files.createDirectory(root.resolve("context"));
    Path store = Files.createDirectory(root.resolve("store"));
    Path discovery = Files.createDirectory(root.resolve("discovery"));
    ObjectNode catalog = object().put("overtureRelease", RELEASE);
    var entries = catalog.putArray("entries");
    var plan = object().put("kind", "overture-update-plan-v2").put("release", RELEASE);
    var products = plan.putArray("products");
    var files = plan.putArray("files");
    var listings = plan.putArray("listings");
    for (String product : List.of(LAND_COVER, BUILDINGS)) {
      String relative = RELEASE + "/products/" + product + "/part.parquet";
      String[] parts = product.split("/");
      String url = BUCKET + RELEASE + "/theme%3D" + parts[0] + "/type%3D" + parts[1] + "/part.parquet";
      Path path = store.resolve(relative);
      writeParquet(path, product);
      ObjectNode entry = entries.addObject().put("id", "overture/" + product + "/part.parquet")
        .put("path", "overture/" + relative).put("format", "geoparquet").put("product", product)
        .put("expectedBytes", Files.size(path)).put("url", url).put("etag", "fixture-etag").put("expectedSha256", sha(path));
      files.addObject().put("relativePath", relative).set("entry", entry);
      products.add(product);
      Path listingProof = Files.writeString(discovery.resolve("listing-" + parts[0] + ".xml"), "<offline-listing-proof />");
      listings.addObject().put("product", product).put("complete", true).put("objects", 1).putArray("pages")
        .addObject().put("path", listingProof.getFileName().toString()).put("sha256", sha(listingProof));
      ObjectNode previous = object().put("status", "complete").put("url", url).put("etag", "fixture-etag")
        .put("sha256", text(entry, "expectedSha256")).put("bytes", Files.size(path)).put("planSha256", "b".repeat(64));
      previous.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
      publish(Path.of(path + ".source.json"), previous);
    }
    plan.put("catalogSha256", SourceAcquisitionSupport.fingerprint(catalog));
    plan.put("planSha256", SourceAcquisitionSupport.fingerprint(plan));
    Path planPath = discovery.resolve("plan.json");
    publish(discovery.resolve("catalog.json"), catalog);
    publish(context.resolve("config/auxiliary-sources.json"), catalog);
    publish(planPath, plan);

    Path syncPath = root.resolve("sync.json");
    ObjectNode acquisition = object().put("plan", planPath.toString()).put("receipt", syncPath.toString())
      .put("store", store.toString()).put("workers", 1).put("offline", true).put("reserveBytes", 0);
    assertEquals(0, OvertureAcquisition.synchronize(acquisition).path("downloadedBytes").asLong());

    ObjectNode request = object().put("context", context.toString()).put("store", store.toString())
      .put("scope", "global").put("output", root.resolve("buildings.json").toString())
      .put("plan", planPath.toString()).put("syncReceipt", syncPath.toString());
    request.putArray("processingBounds").add(-180).add(-90).add(180).add(90);
    return new Fixture(context, planPath, syncPath, store.resolve(RELEASE + "/products/" + BUILDINGS + "/part.parquet"), request);
  }

  private static void writeParquet(Path path, String product) throws Exception {
    Files.createDirectories(path.getParent());
    String geo = "{\"version\":\"1.0.0\",\"primary_column\":\"geometry\",\"columns\":{\"geometry\":{\"encoding\":\"WKB\",\"geometry_types\":[\"Point\"]}}}";
    var properties = new Properties();
    properties.setProperty("threads", "1");
    properties.setProperty("autoload_known_extensions", "false");
    properties.setProperty("autoinstall_known_extensions", "false");
    Class.forName("org.duckdb.DuckDBDriver");
    try (var db = DriverManager.getConnection("jdbc:duckdb:", properties); var sql = db.createStatement()) {
      String extra = product.equals(LAND_COVER) ? ", 'urban' AS subtype, struct_pack(min_zoom := 8, max_zoom := 10) AS cartography" : "";
      sql.execute("COPY (SELECT 'test' AS id, from_hex('010100000000000000000032400000000000804d40') AS geometry" + extra + ") TO '"
        + path.toString().replace("'", "''") + "' (FORMAT PARQUET, KV_METADATA {geo: '" + geo + "'})");
    }
  }

  private record Fixture(Path context, Path plan, Path syncReceipt, Path building, ObjectNode request) {}
}
