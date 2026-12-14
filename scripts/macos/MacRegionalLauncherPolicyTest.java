package org.releasablebasemaptiles.rbt.macos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/** Portable, no-build policy checks for the macOS-only launcher. */
public final class MacRegionalLauncherPolicyTest {
  private MacRegionalLauncherPolicyTest() {}

  @FunctionalInterface
  interface CheckedCall { void run() throws Exception; }

  public static void main(String[] args) throws Exception {
    Path work = Path.of(args[0]).toRealPath();
    for (String arm : List.of("arm64", "aarch64")) {
      compare("aarch64", MacRegionalLauncher.requirePlatform("macos-universal", "Mac OS X", arm, "26.0.1", 26));
    }
    for (String intel : List.of("amd64", "x86_64")) {
      compare("x86_64", MacRegionalLauncher.requirePlatform("macos-universal", "macOS", intel, "27.0", 26));
    }
    rejects("current Java reports", () -> MacRegionalLauncher.requirePlatform("macos-universal", "Linux", "aarch64", "26", 26));
    rejects("current Java reports", () -> MacRegionalLauncher.requirePlatform("macos-universal", "Windows 11", "amd64", "26", 26));
    rejects("current Java reports", () -> MacRegionalLauncher.requirePlatform("macos-universal", "macOS", "riscv64", "26", 26));
    rejects("current Java reports", () -> MacRegionalLauncher.requirePlatform("linux-x86_64", "macOS", "amd64", "26", 26));
    rejects("macOS 26", () -> MacRegionalLauncher.requirePlatform("macos-universal", "macOS", "arm64", "15.7.4", 26));
    rejects("macOS 26", () -> MacRegionalLauncher.requirePlatform("macos-universal", "macOS", "arm64", "26x", 26));

    Path config = Files.createDirectory(work.resolve("config"));
    Files.createFile(config.resolve("layer-contract.json"));
    Files.createFile(work.resolve("local.osm.pbf"));
    List<String> options = List.of("--osm-path=local.osm.pbf", "--layers=park_polygon", "--output=out.mbtiles",
      "--bounds=-77.2,38.7,-76.8,39.1");
    var explicit = new java.util.ArrayList<>(options);
    explicit.addFirst("build");
    compare(explicit, MacRegionalLauncher.invocation(explicit.toArray(String[]::new), work).arguments());
    compare(options, MacRegionalLauncher.invocation(options.toArray(String[]::new), work).arguments());
    for (String option : List.of("--native-polygon-repair=true", "--water_union=geos-oversized",
        "--landcover-simplifier=postgis", "--military-cleaner=wagyu", "--building-area=proj",
        "--config=indirect.properties", "--download", "--only-download", "--refresh-osm")) {
      var unsupported = new java.util.ArrayList<>(explicit);
      unsupported.add(option);
      rejects("macOS candidate", () -> MacRegionalLauncher.invocation(unsupported.toArray(String[]::new), work));
    }
    rejects("explicit local", () -> MacRegionalLauncher.invocation(new String[]{"build", "--layers=park_polygon"}, work));
    rejects("macOS regional candidate does not support run", () -> command(work, "run", "--request", "missing.json"));
    rejects("macOS regional candidate does not support render", () -> command(work, "render", "--request", "missing.json"));
    rejects("macOS regional candidate does not support doctor", () -> command(work, "doctor"));
    rejects("macOS regional candidate does not support prepare-sources", () -> command(work, "prepare-sources"));
    rejects("macOS regional candidate does not support acquire", () -> command(work, "acquire", "osm"));

    compare(List.of("init", "--directory", work.resolve("new-context").toString()),
      MacRegionalLauncher.invocation(new String[]{"init", "--directory", "new-context"}, work).arguments());
    Path other = Files.createDirectory(work.resolve("other"));
    compare(other, MacRegionalLauncher.invocation(new String[]{"verify", "out.mbtiles", "qa.json",
      "--working-directory=other"}, work).directory());
    compare(List.of("import-overture-buildings", "--request", work.resolve("buildings.json").toString()),
      MacRegionalLauncher.invocation(new String[]{"import-overture-buildings", "--request", "buildings.json"}, work).arguments());
    Path regional = Files.writeString(work.resolve("regional.json"), "{\"scope\":\"regional\"}");
    Path planet = Files.writeString(work.resolve("planet.json"), "{\"scope\":\"planet\"}");
    var accepted = MacRegionalLauncher.invocation(new String[]{"import-osm", "--request", "regional.json"}, work);
    if (!Arrays.equals(Files.readAllBytes(regional), accepted.regionalOsmRequest())) {
      throw new AssertionError("regional request bytes were not pinned");
    }
    rejects("only a bounded regional OSM", () -> command(work, "import-osm", "--request", planet.toString()));
    System.out.println("macOS platform, regional command policy and managed-command exclusions passed");
  }

  private static void command(Path work, String... args) throws Exception {
    MacRegionalLauncher.invocation(args, work);
  }

  private static void compare(Object expected, Object actual) {
    if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + ", got " + actual);
  }

  private static void rejects(String diagnostic, CheckedCall call) throws Exception {
    try {
      call.run();
    } catch (IOException expected) {
      if (expected.getMessage().contains(diagnostic)) return;
      throw new AssertionError("Expected diagnostic " + diagnostic, expected);
    }
    throw new AssertionError("Expected rejection: " + diagnostic);
  }
}

