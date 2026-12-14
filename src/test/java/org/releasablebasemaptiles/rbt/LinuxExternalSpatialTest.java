package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LinuxExternalSpatialTest {
  private static final String ORIGIN = "https://extensions.duckdb.org/v1.5.6/linux_amd64/spatial.duckdb_extension.gz";
  private static final String CACHE = ".duckdb/extensions/v1.5.6/linux_amd64/spatial.duckdb_extension";

  @TempDir Path root;

  @Test
  void bundledBindingProvidesTheDefaultAndPreservesLegacyOverrides() throws Exception {
    Path bundled = root.resolve("bundled.duckdb_extension"), explicit = root.resolve("explicit.duckdb_extension");
    String binding = SpatialExtensionBinding.LOCATION, digest = SpatialExtensionBinding.EXTERNAL_DIGEST;
    String savedBinding = System.setProperty(binding, bundled.toString()), savedDigest = System.clearProperty(digest);
    try {
      assertEquals(bundled, SpatialExtensionBinding.select(null));
      assertEquals(explicit, SpatialExtensionBinding.select(explicit));
      System.clearProperty(binding);
      assertThrows(IOException.class, () -> SpatialExtensionBinding.select(null));
    } finally {
      restoreProperty(binding, savedBinding);
      restoreProperty(digest, savedDigest);
    }
  }

  @Test
  void stagesPinnedBytesOutsideTheDuckdbCache() throws Exception {
    byte[] expected = elf(62);
    Path source = install(expected);
    Path staged = LinuxDistributionRuntime.stageExternalSpatial(root, Files.createDirectory(root.resolve("worker")),
      pin(expected));
    assertNotEquals(source, staged);
    Files.write(source, elf(183));
    assertArrayEquals(expected, Files.readAllBytes(staged));
  }

  @Test
  void preparationUsesThePinnedCopyEvenWhenAnIdenticalOverrideIsGiven() throws Exception {
    byte[] expected = elf(62);
    Path requested = install(expected);
    Path staged = LinuxDistributionRuntime.stageExternalSpatial(root, Files.createDirectory(root.resolve("worker")),
      pin(expected)).toRealPath();
    String binding = SpatialExtensionBinding.LOCATION, digest = SpatialExtensionBinding.EXTERNAL_DIGEST;
    String savedBinding = System.setProperty(binding, staged.toString());
    String savedDigest = System.setProperty(digest, sha(expected));
    try {
      assertEquals(staged, SpatialExtensionBinding.select(null));
      assertEquals(staged, SpatialExtensionBinding.select(requested));
      Files.write(requested, elf(183));
      assertThrows(IOException.class, () -> SpatialExtensionBinding.select(requested));
      Files.write(staged, elf(183));
      assertThrows(IOException.class, () -> SpatialExtensionBinding.select(null));
    } finally {
      restoreProperty(binding, savedBinding);
      restoreProperty(digest, savedDigest);
    }
  }

  @Test
  void rejectsMissingAndTamperedExtensions() throws Exception {
    byte[] expected = elf(62), altered = expected.clone();
    altered[19] = 1;
    Path worker = Files.createDirectory(root.resolve("worker"));
    var missing = assertThrows(IOException.class,
      () -> LinuxDistributionRuntime.stageExternalSpatial(root, worker, pin(expected)));
    assertTrue(missing.getMessage().contains(ORIGIN));
    install(altered);
    var tampered = assertThrows(IOException.class,
      () -> LinuxDistributionRuntime.stageExternalSpatial(root, worker, pin(expected)));
    assertTrue(tampered.getMessage().contains("differs from its pin"));
  }

  @Test
  void requiresTheOfficialX64OriginAndElfPlatform() throws Exception {
    byte[] arm64 = elf(183);
    Path worker = Files.createDirectory(root.resolve("worker"));
    ObjectNode spatialPin = pin(arm64);
    spatialPin.put("url", ORIGIN.replace("linux_amd64", "linux_arm64"));
    var wrongOrigin = assertThrows(IOException.class,
      () -> LinuxDistributionRuntime.stageExternalSpatial(root, worker, spatialPin));
    assertTrue(wrongOrigin.getMessage().contains("official x86_64 endpoint"));
    spatialPin.put("url", ORIGIN);
    install(arm64);
    var wrongElf = assertThrows(IOException.class,
      () -> LinuxDistributionRuntime.stageExternalSpatial(root, worker, spatialPin));
    assertTrue(wrongElf.getMessage().contains("ELF architecture"));
  }

  @Test
  void allowsExternalModeOnlyOnX64GisAndDisallowsBundlingSpatialWithIt() throws Exception {
    ObjectNode manifest = JsonNodeFactory.instance.objectNode()
      .put("schema", "bst.java-rbt-distribution/v1")
      .put("platform", "linux-x86_64")
      .put("entrypoint", "planetiler-rbt.jar");
    ObjectNode runtime = manifest.putObject("runtime").put("profile", "regional-osm-and-buildings")
      .put("nativeGis", true).put("spatialDelivery", "external");
    LinuxDistributionRuntime.requireManifest(manifest);
    runtime.put("nativeGis", false);
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireManifest(manifest));
    manifest.put("platform", "linux-aarch64");
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireManifest(manifest));
    manifest.put("platform", "linux-x86_64");
    runtime.put("nativeGis", true);
    manifest.putArray("files").addObject().put("path", "native/spatial.duckdb_extension");
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireManifest(manifest));
  }

  private Path install(byte[] payload) throws IOException {
    Path source = root.resolve(CACHE);
    Files.createDirectories(source.getParent());
    return Files.write(source, payload);
  }

  private static ObjectNode pin(byte[] payload) throws Exception {
    return JsonNodeFactory.instance.objectNode().put("version", "1.5.6").put("url", ORIGIN)
      .put("bytes", payload.length).put("sha256", sha(payload));
  }

  private static byte[] elf(int machine) {
    return new byte[] {0x7f, 'E', 'L', 'F', 2, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0, (byte) machine, 0};
  }

  private static void restoreProperty(String name, String value) {
    if (value == null) System.clearProperty(name);
    else System.setProperty(name, value);
  }
}
