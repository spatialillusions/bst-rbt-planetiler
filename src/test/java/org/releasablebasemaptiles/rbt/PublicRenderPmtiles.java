package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Set;

/** The former MBTiles-to-PMTiles bridge, kept as a small fixture parity reference. */
final class PublicRenderPmtiles {
  private PublicRenderPmtiles() {}

  static void write(Path source, Path archive, Path work, String renderPlan, long reserve, long maximum)
      throws Exception {
    Files.createDirectories(work);
    Path root = work.getParent().toRealPath();
    Path report = child(work, "pmtiles-result.json");
    var metadata = object();
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + source.toUri() + "?mode=ro");
         var sql = db.createStatement(); var rows = sql.executeQuery(
             "SELECT substr(name,1,257),substr(value,1,131073) FROM metadata LIMIT 257")) {
      while (rows.next()) {
        String name = rows.getString(1), value = rows.getString(2);
        require(name != null && name.length() <= 256 && value != null && value.length() <= 131072
            && metadata.size() < 256 && !metadata.has(name), "Invalid public archive metadata");
        metadata.put(name, value);
      }
    }
    var plan = object().put("schema", "bst.rbt.owned-layer-merge/v1").put("ownedRoot", root.toString())
        .put("archiveFormat", "pmtiles").put("publicSingleArchive", true).put("verificationMode", "routine")
        .put("output", archive.toString()).put("report", report.toString())
        .put("minimumFreeBytes", reserve).put("maximumOutputBytes", maximum);
    var layers = Set.of(text(metadata, "rbt:implemented_layers").split(","));
    var sourceLayers = plan.putArray("sources").addObject().put("archive", source.toString()).putArray("layers");
    new java.util.TreeSet<>(layers).forEach(sourceLayers::add);
    plan.set("metadata", metadata.put("rbt:public_render_plan_sha256", renderPlan));
    var proof = JSON.valueToTree(MergeOwnedArchives.merge(plan));
    var direct = proof.path("directPmtiles");
    try (var pm = new DirectPmtilesReader(archive)) {
      require(pm.addressed > 0 && pm.addressed == direct.path("addressedTiles").asLong()
          && pm.metadataGzipSha256.equals(direct.path("metadataGzipSha256").asText())
          && Files.size(archive) == direct.path("outputBytes").asLong(), "Public PMTiles readback differs");
      var declared = ValidateArchive.vectorLayerIds(pm.metadata.path("vector_layers"), layers);
      ValidateArchive.requireMergeVectorLayers(declared, proof);
    }
  }
}
