package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.require;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha;

import java.nio.file.Files;
import java.nio.file.Path;

/** Selects the launcher default or a caller-supplied extension for native preparation commands. */
final class SpatialExtensionBinding {
  static final String LOCATION = "rbt.spatial_extension";
  static final String EXTERNAL_DIGEST = "rbt.external_spatial_sha256";

  private SpatialExtensionBinding() {}

  static Path select(Path requested) throws Exception {
    String digest = System.getProperty(EXTERNAL_DIGEST);
    if (digest == null && requested != null) return requested;
    String location = System.getProperty(LOCATION, "");
    require(!location.isBlank(), "Configure the standalone DuckDB Spatial runtime or supply a Spatial extension");
    if (digest == null) return Path.of(location);
    Path pinned = Path.of(location).toRealPath();
    require(Files.isRegularFile(pinned) && sha(pinned).equals(digest),
      "Bound DuckDB Spatial extension differs from the runtime pin: " + pinned);
    if (requested != null && !pinned.equals(requested.toAbsolutePath().normalize())) {
      require(Files.isRegularFile(requested) && Files.size(requested) == Files.size(pinned) &&
        sha(requested).equals(digest),
        "Requested DuckDB Spatial extension differs from the runtime pin. Use the default pinned binding.");
    }
    return pinned;
  }
}
