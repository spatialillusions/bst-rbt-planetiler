package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

/** Binds the caller's installed Windows GIS stack to the package's exact runtime pins. */
final class WindowsExternalGis {
  static final String ROOT_ENV = "RBT_WINDOWS_GIS_ROOT";
  private static final Set<String> GIS_COMMANDS = Set.of("doctor", "prepare-admin", "prepare-auxiliary",
    "prepare-adapters", "prepare-sources", "prepare-hydrographic", "prepare-landcover", "import-overture-landcover",
    "prepare-matched");

  record Layout(ObjectNode gis, ObjectNode preparation, Path spatial, String externalSpatialSha256) {}

  private WindowsExternalGis() {}

  static boolean enabled(JsonNode manifest) {
    return manifest != null && "windows-x86_64".equals(manifest.path("platform").asText()) &&
      "external".equals(manifest.path("runtime").path("gis").asText());
  }

  static boolean mayUseGis(String command) {
    return GIS_COMMANDS.contains(command) || Set.of("build", "render", "run", "prepare-readers").contains(command) ||
      command.startsWith("--");
  }

  static void requireConfiguration(String command) throws IOException {
    if (GIS_COMMANDS.contains(command) && !configured()) throw missingRuntime();
  }

  static boolean configured() {
    return !System.getenv().getOrDefault(ROOT_ENV, "").isBlank();
  }

  static IOException missingRuntime() {
    return new IOException("Set " + ROOT_ENV + " to the absolute path of your qualified Windows GIS runtime.");
  }

  static Layout resolve(Path distribution, Path root, JsonNode pins) throws Exception {
    require(root.isAbsolute(), ROOT_ENV + " must be an absolute path");
    root = root.toRealPath();
    require(!root.startsWith(distribution), ROOT_ENV + " must be outside the producer package");
    Path layout = root.resolve("runtime-layout.json");
    if (!Files.isRegularFile(layout)) layout = root.resolve("native-geodesic-windows.json");
    ObjectNode gis = readLayout(layout);
    require("bst.installed-gis-layout/v2".equals(text(gis, "schema")) &&
      "windows-x86_64".equals(text(gis, "platform")) && "9.9.0".equals(text(gis, "projVersion")) &&
      gis.path("geodGeodesicBytes").asInt() == 408, "Unsupported external Windows GIS layout");
    Path library = bind(root, gis, "library", false);
    Path header = bind(root, gis, "header", false);
    Path gdalData = bind(root, gis, "gdalData", true);
    Path projData = bind(root, gis, "projData", true);
    Path gdal = file(library.resolveSibling("gdal.dll"));
    require("proj_9.dll".equals(library.getFileName().toString()), "External Windows GIS must provide proj_9.dll");
    require(!gis.has("gdalLibrary") || gdal.equals(bind(root, gis, "gdalLibrary", false)),
      "External GDAL and PROJ libraries must share a directory");
    verifyFile(header, pins, "native/geodesic.h");
    Path spatial = file(root.resolve("spatial.duckdb_extension"));
    String spatialSha256 = verifyFile(spatial, pins, "native/spatial.duckdb_extension");
    String gisDigest = verifyTree(library.getParent(), pins, "native/gis", true);
    String gdalDataDigest = verifyTree(gdalData, pins, "native/gdal-data", false);
    String projDataDigest = verifyTree(projData, pins, "native/proj-data", false);
    Path projDb = file(projData.resolve("proj.db"));
    gis.put("gdalLibrary", gdal.toString()).put("gdalLibrarySha256", sha(gdal)).put("gdalVersion", "3.13.3")
      .put("librarySha256", sha(library)).put("headerSha256", sha(header))
      .put("projDb", projDb.toString()).put("projDbSha256", sha(projDb))
      .put("gisInventorySha256", gisDigest).put("gdalDataInventorySha256", gdalDataDigest)
      .put("projDataInventorySha256", projDataDigest);
    gis.putArray("nativeDirectories").add(library.getParent().toString());

    ObjectNode preparation = readLayout(root.resolve("abt-geos.json"));
    Path capi = bind(root, preparation, "library", false);
    Path core = bind(root, preparation, "coreLibrary", false);
    require(!capi.equals(core) && capi.getParent().equals(core.getParent()) &&
      "3.14.1".equals(text(preparation, "version")), "Unsupported external Windows preparation GEOS layout");
    String preparationDigest = verifyTree(capi.getParent(), pins, "native/abt-geos", true);
    require(text(preparation, "librarySha256").equalsIgnoreCase(sha(capi)) &&
      text(preparation, "coreLibrarySha256").equalsIgnoreCase(sha(core)),
      "External preparation GEOS libraries differ from their layout pins");
    preparation.put("librarySha256", sha(capi)).put("coreLibrarySha256", sha(core))
      .put("inventorySha256", preparationDigest);
    return new Layout(gis, preparation, spatial, spatialSha256);
  }

  private static ObjectNode readLayout(Path path) throws IOException {
    JsonNode node = read(file(path));
    if (!(node instanceof ObjectNode object)) throw new IOException("Expected an object in external GIS layout " + path);
    return object;
  }

  private static Path file(Path path) throws IOException {
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && path.equals(path.toRealPath()),
      "External Windows GIS requires a physical file: " + path);
    return path;
  }

  private static Path bind(Path root, ObjectNode layout, String key, boolean directory) throws IOException {
    Path path = root.resolve(text(layout, key)).normalize();
    if (directory) {
      require(Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && path.equals(path.toRealPath()),
        "External Windows GIS requires a physical directory: " + path);
    } else file(path);
    layout.put(key, path.toString());
    return path;
  }

  private static String verifyFile(Path installed, JsonNode pins, String relative) throws Exception {
    for (JsonNode pinned : pins.path("gisFiles")) {
      if (relative.equals(pinned.path("path").asText()) && Files.size(installed) == pinned.path("bytes").asLong(-1)) {
        String digest = pinned.path("sha256").asText();
        if (sha(installed).equals(digest)) return digest;
      }
    }
    throw new IOException("External Windows GIS file differs from its pin: " + installed);
  }

  private static String verifyTree(Path root, JsonNode pins, String relative, boolean dllsOnly) throws Exception {
    var rows = new ArrayList<String>();
    try (var paths = dllsOnly ? Files.list(root) : Files.walk(root)) {
      for (Path path : paths.toList()) {
        if (dllsOnly && !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".dll")) continue;
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !dllsOnly) {
          require(path.equals(path.toRealPath()), "External Windows GIS data traverses a link: " + path);
          continue;
        }
        file(path);
        rows.add(root.relativize(path).toString().replace('\\', '/') + "\t" + Files.size(path) + "\t" + sha(path) + "\n");
      }
    }
    rows.sort(null);
    String digest = sha(String.join("", rows).getBytes(StandardCharsets.UTF_8));
    for (JsonNode pinned : pins.path("gisTrees")) {
      if (relative.equals(pinned.path("path").asText()) && rows.size() == pinned.path("fileCount").asInt(-1) &&
          digest.equals(pinned.path("inventorySha256").asText())) return digest;
    }
    throw new IOException("External Windows GIS inventory differs from its pin: " + root);
  }
}
