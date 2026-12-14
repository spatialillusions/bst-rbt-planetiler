package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Linux package bindings for the regional OSM and buildings workflows. */
final class LinuxDistributionRuntime {
  static final String X86_64 = "linux-x86_64";
  static final String AARCH64 = "linux-aarch64";
  private static final Set<String> COMMANDS = Set.of("acquire", "import-osm", "extract-osm",
    "import-overture-buildings", "build", "render", "plan", "run", "verify");
  private static final Set<String> X86_64_DAM_COMMANDS = Set.of("prepare-dam-targets", "prepare-dams");
  private static final Set<String> GIS_COMMANDS = Set.of("import-overture-landcover", "prepare-adapters",
    "prepare-admin", "prepare-auxiliary", "prepare-building-inputs", "prepare-hydrographic", "prepare-landcover",
    "prepare-nga", "prepare-places", "prepare-readers", "prepare-sources");
  private static final String SQLITE = "libsqlitejdbc.so";
  private static final String SPATIAL = "spatial.duckdb_extension";

  private LinuxDistributionRuntime() {}

  static boolean supportsPlatform(String platform) {
    return platform.equals(X86_64) || platform.equals(AARCH64);
  }

  static void help(JsonNode manifest) {
    var supported = new TreeSet<>(COMMANDS);
    supported.add("init");
    if (X86_64.equals(manifest.path("platform").asText())) supported.addAll(X86_64_DAM_COMMANDS);
    if (gis(manifest)) supported.addAll(GIS_COMMANDS);
    if (gis(manifest) && geometry(manifest)) supported.add("doctor");
    String architecture = manifest.path("platform").asText().equals(AARCH64) ? "arm64" : "x64";
    System.out.println("Planetiler RBT Linux " + architecture + " producer\n"
      + "Usage: java -jar planetiler-rbt.jar COMMAND [OPTIONS]\n"
      + "Commands: " + String.join(", ", supported) + "\n"
      + (gis(manifest) ? "Acquisition: osm, static, overture, nga.\n" : "Acquisition: osm.\n")
      + "OSM import and extraction use caller-installed Osmium. Producing render and run require a bounded cgroup v2.");
  }

  static void requireCommand(List<String> arguments, JsonNode manifest) throws IOException {
    require(!arguments.isEmpty(), "A Linux producer command is required");
    String command = arguments.getFirst();
    if (command.startsWith("--")) return;
    boolean gis = gis(manifest);
    require(COMMANDS.contains(command) || (X86_64.equals(manifest.path("platform").asText()) && X86_64_DAM_COMMANDS.contains(command)) ||
      (gis && GIS_COMMANDS.contains(command)) ||
      (gis && geometry(manifest) && command.equals("doctor")),
      "Linux package does not include runtime support for " + command);
    if (command.equals("acquire")) {
      var families = gis ? Set.of("osm", "static", "overture", "nga") : Set.of("osm");
      require(arguments.size() > 1 && families.contains(arguments.get(1)), "Linux package acquisition is limited to " + families);
    }
  }

  static void requireManifest(JsonNode manifest) throws IOException {
    JsonNode runtime = manifest.path("runtime");
    String platform = manifest.path("platform").asText();
    require(supportsPlatform(platform) && manifest.path("schema").asText().equals("bst.java-rbt-distribution/v1") &&
      manifest.path("entrypoint").asText().equals("planetiler-rbt.jar") &&
      runtime.path("profile").asText().equals("regional-osm-and-buildings") &&
      (!runtime.has("nativeGis") || runtime.path("nativeGis").isBoolean()) &&
      (!runtime.has("nativeGeometry") || runtime.path("nativeGeometry").isBoolean()), "Invalid Linux runtime manifest");
    require(platform.equals(X86_64) || !gis(manifest) && !geometry(manifest),
      "Linux GIS and geometry assets require the x86_64 package");
    if (runtime.has("spatialDelivery")) {
      require(externalSpatial(manifest) && gis(manifest) && platform.equals(X86_64),
        "External Spatial requires a Linux x86_64 GIS package");
      for (JsonNode entry : manifest.path("files")) {
        require(!entry.path("path").asText().equals("native/" + SPATIAL),
          "External Spatial must be absent from the package manifest");
      }
    }
  }

  private static boolean gis(JsonNode manifest) {
    return manifest.path("runtime").path("nativeGis").asBoolean();
  }

  private static boolean geometry(JsonNode manifest) {
    return manifest.path("runtime").path("nativeGeometry").asBoolean();
  }

  private static boolean externalSpatial(JsonNode manifest) {
    return manifest.path("runtime").path("spatialDelivery").asText().equals("external");
  }

  static boolean launch(Path distribution, Path context, List<String> arguments, JsonNode manifest) throws Exception {
    Path jar = child(distribution, "planetiler-rbt.jar");
    Path sqlite = child(distribution, "native/" + SQLITE);
    require(sha(sqlite).equals(text(manifest.path("runtime"), "sqliteSha256")), "Packaged Linux SQLite differs from its manifest");
    requireSqliteArchitecture(sqlite, text(manifest, "platform"));
    Path temporary = Files.createTempDirectory("rbt-linux-").toRealPath();
    try {
      var command = new ArrayList<String>();
      command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
      command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
      command.addAll(List.of("--enable-native-access=ALL-UNNAMED", "-Drbt.distribution.bound=true",
        "-Dorg.sqlite.lib.path=" + sqlite.getParent(), "-Dorg.sqlite.lib.name=" + SQLITE,
        "-Djava.io.tmpdir=" + temporary, "-Drbt.profile.path=" + jar, "-Drbt.profile.sha256=" + sha(jar)));
      Map<String, String> gisEnvironment = gis(manifest)
        ? configureGis(distribution, manifest, command, temporary) : Map.of();
      if (geometry(manifest)) configureGeometry(distribution, manifest, command);
      command.addAll(List.of("-cp", jar.toString(), RbtCli.class.getName()));
      command.addAll(arguments);
      Path commandContext = arguments.getFirst().equals("doctor")
        ? Files.createDirectories(context.resolve(".rbt-runtime/doctor")) : context;
      var builder = new ProcessBuilder(command).directory(commandContext.toFile()).inheritIO();
      builder.environment().put("TMPDIR", temporary.toString());
      builder.environment().putAll(gisEnvironment);
      Process worker = builder.start();
      try {
        require(worker.waitFor() == 0, "Linux producer command failed. Inspect the preceding error and receipts.");
      } finally {
        if (worker.isAlive()) {
          worker.destroyForcibly();
          worker.waitFor();
        }
      }
    } finally {
      try (var paths = Files.walk(temporary)) {
        for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
      }
    }
    return true;
  }

  static void requireSqliteArchitecture(Path sqlite, String platform) throws IOException {
    requireElfArchitecture(sqlite, platform, "Packaged Linux SQLite");
  }

  private static void requireElfArchitecture(Path library, String platform, String description) throws IOException {
    int machine = switch (platform) {
      case X86_64 -> 62;
      case AARCH64 -> 183;
      default -> throw new IOException("Unknown ELF platform " + platform);
    };
    byte[] header;
    try (var source = Files.newInputStream(library)) {
      header = source.readNBytes(20);
    }
    // ELF64, little-endian, shared object, and the platform's ELF machine type.
    require(header.length == 20 && header[0] == 0x7f && header[1] == 'E' && header[2] == 'L' &&
      header[3] == 'F' && header[4] == 2 && header[5] == 1 && header[16] == 3 && header[17] == 0 &&
      Byte.toUnsignedInt(header[18]) == machine && header[19] == 0,
      description + " ELF architecture differs from " + platform);
  }

  private static void configureGeometry(Path distribution, JsonNode manifest, List<String> command) throws Exception {
    Path geos = verifiedAsset(distribution, manifest, "geos-worker/geos-worker.json");
    Path wagyu = verifiedAsset(distribution, manifest, "wagyu-worker/wagyu.json");
    JsonNode geosBinding = read(geos), wagyuBinding = read(wagyu);
    verifiedAsset(distribution, manifest, "geos-worker/" + text(geosBinding, "library"));
    verifiedAsset(distribution, manifest, "geos-worker/" + text(geosBinding, "coreLibrary"));
    verifiedAsset(distribution, manifest, "wagyu-worker/" + text(wagyuBinding, "library"));
    command.addAll(List.of("-Drbt.geometry_geos_config=" + geos, "-Drbt.wagyu_config=" + wagyu));
  }

  private static Map<String, String> configureGis(Path distribution, JsonNode manifest, List<String> command,
    Path temporary) throws Exception {
    JsonNode lock = read(verifiedAsset(distribution, manifest, "linux-gis-lock.json"));
    require("bst.rbt.linux-gis-lock/v1".equals(lock.path("schema").asText()), "Invalid Linux GIS lock");
    Path layoutFile = verifiedAsset(distribution, manifest, "native-geodesic-linux.json");
    Path preparationFile = verifiedAsset(distribution, manifest, "abt-geos.json");
    Path header = verifiedAsset(distribution, manifest, "geodesic.h");
    JsonNode layout = read(layoutFile), prep = read(preparationFile);
    JsonNode gdal = lock.path("gdal"), proj = lock.path("proj"), geos = lock.path("preparationGeos");
    require(X86_64.equals(text(layout, "platform")) && "geodesic.h".equals(text(layout, "header")) &&
      sha(header).equals(text(proj, "headerSha256")),
      "Linux staged GIS files differ from their lock");
    require(layout.path("gdalData").equals(gdal.path("data")) && layout.path("projData").equals(proj.path("data")) &&
      layout.path("gdalLibrary").equals(gdal.path("library")) && layout.path("library").equals(proj.path("library")) &&
      same(prep, geos), "Linux GIS layouts differ from their lock");
    for (JsonNode pinned : List.of(gdal, proj, geos)) {
      require(sha(Path.of(text(pinned, "library"))).equals(text(pinned, "librarySha256")),
        "Host Linux GIS library differs from its pin: " + text(pinned, "library"));
    }
    require(sha(Path.of(text(geos, "coreLibrary"))).equals(text(geos, "coreLibrarySha256")),
      "Host Linux preparation GEOS core differs from its pin");
    verifyData(gdal);
    verifyData(proj);
    JsonNode spatialPin = lock.path("spatial");
    Path spatial;
    if (externalSpatial(manifest)) {
      require(text(manifest.path("runtime"), "duckdbJdbcVersion").startsWith(text(spatialPin, "version") + "."),
        "Linux Spatial version differs from the packaged DuckDB JDBC version");
      spatial = stageExternalSpatial(Path.of(System.getProperty("user.home")), temporary, spatialPin);
      command.add("-D" + SpatialExtensionBinding.EXTERNAL_DIGEST + "=" + text(spatialPin, "sha256"));
    } else {
      spatial = verifiedAsset(distribution, manifest, SPATIAL);
      require(sha(spatial).equals(text(spatialPin, "sha256")), "Packaged Linux Spatial differs from its lock");
    }
    command.addAll(List.of("-Drbt.geodesic_config=" + layoutFile, "-Drbt.preparation_geos_config=" + preparationFile,
      "-D" + SpatialExtensionBinding.LOCATION + "=" + spatial));
    return Map.of("GDAL_DATA", text(gdal, "data"), "PROJ_DATA", text(proj, "data"), "PROJ_NETWORK", "OFF");
  }

  static Path stageExternalSpatial(Path home, Path temporary, JsonNode pin) throws Exception {
    String version = text(pin, "version");
    require(version.matches("[0-9]+\\.[0-9]+\\.[0-9]+"), "Invalid Linux Spatial version in the GIS lock");
    String url = text(pin, "url");
    String variant = "v" + version + "/linux_amd64";
    require(url.equals("https://extensions.duckdb.org/" + variant + "/" + SPATIAL + ".gz"),
      "Linux Spatial origin in the GIS lock differs from the official x86_64 endpoint");
    Path source = home.resolve(".duckdb/extensions").resolve(variant).resolve(SPATIAL);
    require(Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS),
      "External Linux Spatial required at " + source + ". Obtain the pinned extension from " + url);
    long bytes = number(pin, "bytes", -1);
    String sha256 = text(pin, "sha256");
    require(bytes > 0 && sha256.matches("[0-9a-f]{64}"), "Invalid external Linux Spatial size or digest in the GIS lock");
    String mismatch = "External Linux Spatial differs from its pin: " + source + ". Obtain the pinned extension from " + url;
    require(Files.size(source) == bytes, mismatch);
    // Load only from the private launcher directory to avoid binding a replacement after verification.
    Path staged = temporary.resolve(SPATIAL);
    try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS);
         var output = Files.newOutputStream(staged, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
      byte[] buffer = new byte[64 * 1024];
      long remaining = bytes;
      while (remaining > 0) {
        int length = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
        require(length >= 0, mismatch);
        output.write(buffer, 0, length);
        remaining -= length;
      }
      require(input.read() == -1, mismatch);
    }
    require(sha(staged).equals(sha256), mismatch);
    requireElfArchitecture(staged, X86_64, "External Linux Spatial");
    return staged;
  }

  private static void verifyData(JsonNode lock) throws Exception {
    Path root = Path.of(text(lock, "data"));
    require(root.isAbsolute() && root.toRealPath().equals(root) && Files.isDirectory(root), "Pinned GIS data directory required: " + root);
    long count = 0;
    var digest = MessageDigest.getInstance("SHA-256");
    try (var tree = Files.walk(root)) {
      for (Path path : tree.sorted().toList()) {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue;
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS), "Unexpected entry in Linux GIS data: " + path);
        count++;
        digest.update(root.relativize(path).toString().getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(HexFormat.of().parseHex(sha(path)));
      }
    }
    require(count == number(lock, "dataFileCount", -1) && HexFormat.of().formatHex(digest.digest()).equals(text(lock, "dataSha256")),
      "Host Linux GIS data inventory differs from its pin: " + root);
  }

  private static Path verifiedAsset(Path distribution, JsonNode manifest, String name) throws Exception {
    Path asset = child(distribution, "native/" + name);
    for (JsonNode entry : manifest.path("files")) {
      if (!entry.path("path").asText().equals("native/" + name)) continue;
      require(Files.isRegularFile(asset) && Files.size(asset) == number(entry, "bytes", -1) &&
        sha(asset).equals(text(entry, "sha256")), "Packaged Linux native file differs from its manifest: " + name);
      return asset;
    }
    throw new IOException("Packaged Linux native file is missing from its manifest: " + name);
  }
}
