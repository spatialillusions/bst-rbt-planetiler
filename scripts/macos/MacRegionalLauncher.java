package org.releasablebasemaptiles.rbt.macos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.config.Arguments;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Native regional candidate bootstrap. The unchanged producer handles each local leaf command. */
public final class MacRegionalLauncher {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String PLATFORM = "macos-universal";
  private static final String PROFILE = "macos-regional-candidate";
  private static final String WORK_DIRECTORY = "--working-directory=";
  private static final String SQLITE = "libsqlitejdbc.dylib";
  private static final Set<String> COMMANDS = Set.of("init", "import-osm", "import-overture-buildings", "build", "verify");
  private static final Map<String, String> JAVA_GEOMETRY = Map.of(
    "building_area", "java", "landcover_union", "jts", "military_cleaner", "jts", "water_union", "jts"
  );
  private static final Set<String> IMPLICIT_JAVA = Set.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS");

  private MacRegionalLauncher() {}

  record Invocation(Path directory, List<String> arguments, byte[] regionalOsmRequest) {}

  public static void main(String[] args) throws Exception {
    Path jar = Path.of(MacRegionalLauncher.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    Path distribution = jar.getParent();
    JsonNode manifest = JSON.readTree(distribution.resolve("distribution.json").toFile());
    JsonNode runtime = manifest.path("runtime");
    require(manifest.path("schema").asText().equals("bst.java-rbt-distribution/v1") &&
      manifest.path("entrypoint").asText().equals("planetiler-rbt.jar") &&
      runtime.path("profile").asText().equals(PROFILE) &&
      runtime.path("nativeQualification").asText().equals("pending") &&
      runtime.path("nativeGis").isBoolean() && !runtime.path("nativeGis").asBoolean() &&
      runtime.path("nativeGeometry").isBoolean() && !runtime.path("nativeGeometry").asBoolean(),
      "Invalid macOS regional candidate manifest");
    String architecture = requirePlatform(manifest.path("platform").asText(), System.getProperty("os.name"),
      System.getProperty("os.arch"), System.getProperty("os.version"), runtime.path("minimumMacOSMajor").asInt());
    if (args.length == 0 || Set.of("help", "--help").contains(args[0])) {
      System.out.println("""
        Planetiler RBT macOS regional qualification candidate
        Usage: java -jar planetiler-rbt.jar COMMAND [OPTIONS]
        Commands: init, import-osm, import-overture-buildings, build, verify
        A direct build requires local --osm-path, --layers, --output and --bounds.
        Native qualification remains pending. Managed run and render require a supported production platform.
        """);
      return;
    }
    Invocation invocation = invocation(args, Path.of("").toAbsolutePath());
    Path profile = verifyAsset(distribution, manifest, "lib/planetiler-rbt-profile.jar");
    Path sqlite = verifyAsset(distribution, manifest, "native/" + architecture + "/" + SQLITE);
    verifyAsset(distribution, manifest, "lib/planetiler-sdk.jar");
    String jdbc = runtime.path("duckdbJdbcVersion").asText();
    require(jdbc.matches("[0-9]+(?:\\.[0-9]+){3}"), "Invalid candidate DuckDB JDBC version");
    verifyAsset(distribution, manifest, "lib/duckdb-jdbc-" + jdbc + ".jar");
    int exit = launch(jar, profile, runtime.path("thinProfileSha256").asText(), sqlite, invocation);
    if (exit != 0) System.exit(exit);
  }

  static String requirePlatform(String platform, String os, String arch, String version, int minimumMajor) throws IOException {
    String architecture = switch (arch.toLowerCase(Locale.ROOT)) {
      case "amd64", "x86_64" -> "x86_64";
      case "aarch64", "arm64" -> "aarch64";
      default -> "";
    };
    require(platform.equals(PLATFORM) && Set.of("mac os x", "macos").contains(os.toLowerCase(Locale.ROOT)) &&
      !architecture.isEmpty(), "Standalone candidate targets macOS Apple Silicon or Intel; current Java reports " + os + " (" + arch + ")");
    require(minimumMajor == 26 && version.matches("[0-9]{1,3}(?:\\.[0-9]+)*") &&
      Integer.parseInt(version.split("\\.", 2)[0]) >= minimumMajor, "Native candidate requires macOS 26 or newer");
    return architecture;
  }

  static Invocation invocation(String[] args, Path originalDirectory) throws Exception {
    List<String> forwarded = new ArrayList<>();
    Path context = originalDirectory;
    boolean contextSelected = false;
    for (String arg : args) {
      if (arg.startsWith(WORK_DIRECTORY)) {
        require(!contextSelected && arg.length() > WORK_DIRECTORY.length(), "Use one --working-directory=CONTEXT");
        context = originalDirectory.resolve(arg.substring(WORK_DIRECTORY.length())).normalize();
        contextSelected = true;
      } else {
        forwarded.add(arg);
      }
    }
    require(!forwarded.isEmpty(), "A macOS regional candidate command is required");
    String command = forwarded.getFirst();
    boolean implicitBuild = command.startsWith("--");
    if (implicitBuild) command = "build";
    require(COMMANDS.contains(command), "macOS regional candidate does not support " + command +
      "; managed run and render require a supported production platform");
    if (command.equals("init")) {
      require(!contextSelected && forwarded.size() == 3 && forwarded.get(1).equals("--directory"),
        "Usage: init --directory CONTEXT");
      forwarded.set(2, originalDirectory.resolve(forwarded.get(2)).normalize().toString());
    }
    if (command.equals("build")) {
      require(Files.isRegularFile(context.resolve("config/layer-contract.json")), "Initialize a candidate context first with init");
      verifyBuild(forwarded.subList(implicitBuild ? 0 : 1, forwarded.size()), context);
    }
    byte[] request = null;
    if (command.equals("import-osm") || command.equals("import-overture-buildings")) {
      require(forwarded.size() == 3 && forwarded.get(1).equals("--request"), "Usage: " + command + " --request REQUEST.json");
      Path path = originalDirectory.resolve(forwarded.get(2)).normalize();
      forwarded.set(2, path.toString());
      if (command.equals("import-osm")) {
        try (var stream = Files.newInputStream(path)) {
          request = stream.readNBytes(1024 * 1024 + 1);
        }
        require(request.length <= 1024 * 1024 && JSON.readTree(request).path("scope").asText().equals("regional"),
          "macOS candidate accepts only a bounded regional OSM import request");
      }
    }
    require(Files.isDirectory(context), "Candidate working directory does not exist: " + context);
    return new Invocation(context, List.copyOf(forwarded), request);
  }

  private static void verifyBuild(List<String> arguments, Path context) throws IOException {
    var options = Arguments.fromArgs(arguments.toArray(String[]::new)).silence();
    require(options.getString("config", "config file", "").isBlank(),
      "Use explicit command-line options for macOS candidate builds");
    for (var option : JAVA_GEOMETRY.entrySet()) {
      require(options.getString(option.getKey(), "Java geometry mode", option.getValue()).equals(option.getValue()),
        "macOS candidate requires the Java default for --" + option.getKey().replace('_', '-'));
    }
    require(!options.getBoolean("native_polygon_repair", "native polygon repair", false) &&
      Set.of("jts", "heap").contains(options.getString("landcover_simplifier", "land cover simplifier", "jts")),
      "macOS candidate requires Java polygon repair and simplification");
    for (String option : List.of("download", "only_download", "refresh_sources", "download_osm_tile_weights", "refresh_osm")) {
      require(!options.getBoolean(option, "source downloading", false), "macOS candidate builds use local sources");
    }
    String input = options.getString("osm_path", "local regional PBF", "");
    require(!input.isBlank() && Files.isRegularFile(context.resolve(input)) &&
      !options.getString("layers", "selected layers", "").isBlank() &&
      !options.getString("output", "output archive", "").isBlank(),
      "A candidate build needs explicit local --osm-path, --layers and --output");
    var bounds = options.bounds("bounds", "regional bounds");
    require(bounds != null && !bounds.isNull() && bounds.getWidth() > 0 && bounds.getWidth() < 360 &&
      bounds.getHeight() > 0 && bounds.getMinX() >= -180 && bounds.getMaxX() <= 180 &&
      bounds.getMinY() >= -90 && bounds.getMaxY() <= 90, "A candidate build needs explicit regional --bounds");
  }

  private static Path verifyAsset(Path distribution, JsonNode manifest, String relative) throws Exception {
    Path asset = distribution.resolve(relative);
    require(Files.isRegularFile(asset) && asset.toRealPath().equals(asset), "Missing or relocated candidate asset: " + relative);
    for (JsonNode member : manifest.path("files")) {
      if (relative.equals(member.path("path").asText())) {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var stream = Files.newInputStream(asset)) {
          byte[] chunk = new byte[65536];
          for (int read; (read = stream.read(chunk)) != -1;) digest.update(chunk, 0, read);
        }
        require(Files.size(asset) == member.path("bytes").asLong(-1) &&
          HexFormat.of().formatHex(digest.digest()).equals(member.path("sha256").asText()),
          "Candidate asset differs from its manifest: " + relative);
        return asset;
      }
    }
    throw new IOException("Candidate manifest is missing " + relative);
  }

  private static int launch(Path jar, Path profile, String profileSha, Path sqlite, Invocation invocation) throws Exception {
    Path temporary = Files.createTempDirectory("rbt-macos-candidate-").toRealPath();
    try {
      List<String> command = new ArrayList<>();
      command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
      ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
        .filter(arg -> arg.startsWith("-Xmx") || arg.startsWith("-Xms") || arg.startsWith("-XX:ActiveProcessorCount="))
        .forEach(command::add);
      command.addAll(List.of("--enable-native-access=ALL-UNNAMED", "-Drbt.distribution.bound=true",
        "-Dorg.sqlite.lib.path=" + sqlite.getParent(), "-Dorg.sqlite.lib.name=" + SQLITE,
        "-Djava.io.tmpdir=" + temporary, "-Drbt.profile.path=" + profile, "-Drbt.profile.sha256=" + profileSha,
        "-cp", jar.toString(), "org.releasablebasemaptiles.rbt.RbtCli"));
      List<String> arguments = new ArrayList<>(invocation.arguments());
      if (invocation.regionalOsmRequest() != null) {
        Path bound = Files.write(temporary.resolve("regional-osm.json"), invocation.regionalOsmRequest());
        arguments.set(2, bound.toString());
      }
      command.addAll(arguments);
      var builder = new ProcessBuilder(command).directory(invocation.directory().toFile()).inheritIO();
      builder.environment().keySet().removeIf(key -> IMPLICIT_JAVA.contains(key) || key.startsWith("PLANETILER_"));
      builder.environment().put("TMPDIR", temporary.toString());
      Process child = builder.start();
      try {
        return child.waitFor();
      } finally {
        if (child.isAlive()) {
          child.destroyForcibly();
          child.waitFor();
        }
      }
    } finally {
      try (var files = Files.walk(temporary)) {
        for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
      }
    }
  }

  private static void require(boolean valid, String message) throws IOException {
    if (!valid) throw new IOException(message);
  }
}

