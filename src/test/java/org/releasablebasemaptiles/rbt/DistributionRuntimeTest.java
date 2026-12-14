package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DistributionRuntimeTest {
  private static final String PLATFORM = "windows-x86_64";

  @Test
  void damPreparationCommandsAreAvailableInLinuxX64WithoutOptionalGis() {
    var manifest = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    for (String command : List.of("prepare-dam-targets", "prepare-dams")) {
      var arguments = List.of(command);
      manifest.put("platform", "linux-x86_64");
      assertDoesNotThrow(() -> LinuxDistributionRuntime.requireCommand(arguments, manifest));
      manifest.put("platform", "linux-aarch64");
      assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireCommand(arguments, manifest));
    }
  }

  @Test
  void acceptsWindowsX64JvmArchitectureAliases() throws IOException {
    DistributionRuntime.requireCompatiblePlatform(PLATFORM, "Windows 11", "amd64");
    DistributionRuntime.requireCompatiblePlatform(PLATFORM, "Windows Server 2025", "x86_64");
  }

  @Test
  void rejectsUnsupportedHostsWithPackageAndJvmPlatform() {
    for (String[] host : new String[][] {
      {"Linux", "amd64"}, {"Mac OS X", "aarch64"}, {"Windows 11", "aarch64"}
    }) {
      var failure = assertThrows(IOException.class,
        () -> DistributionRuntime.requireCompatiblePlatform(PLATFORM, host[0], host[1]));
      assertTrue(failure.getMessage().contains(PLATFORM), failure.getMessage());
      assertTrue(failure.getMessage().contains(host[0] + " (" + host[1] + ")"), failure.getMessage());
    }
  }

  @Test
  void linuxPackageAcceptsOnlyMatchingX64AndItsSupportedWorkflow() throws IOException {
    DistributionRuntime.requireCompatiblePlatform("linux-x86_64", "Linux", "amd64");
    DistributionRuntime.requireCompatiblePlatform("linux-x86_64", "Linux", "x86_64");
    assertThrows(IOException.class, () -> DistributionRuntime.requireCompatiblePlatform("linux-x86_64", "Linux", "aarch64"));
    assertThrows(IOException.class, () -> DistributionRuntime.requireCompatiblePlatform("linux-x86_64", "Windows 11", "amd64"));
    assertThrows(IOException.class, () -> DistributionRuntime.requireCompatiblePlatform("linux-x86_64", "Mac OS X", "amd64"));
    var manifest = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
    LinuxDistributionRuntime.requireCommand(List.of("acquire", "osm"), manifest);
    LinuxDistributionRuntime.requireCommand(List.of("render", "--request", "country.json"), manifest);
    LinuxDistributionRuntime.requireCommand(List.of("import-overture-buildings", "--request", "buildings.json"), manifest);
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireCommand(List.of("acquire", "overture"), manifest));
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireCommand(List.of("prepare-admin"), manifest));
    manifest.putObject("runtime").put("nativeGis", true);
    LinuxDistributionRuntime.requireCommand(List.of("acquire", "overture"), manifest);
    LinuxDistributionRuntime.requireCommand(List.of("prepare-admin"), manifest);
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireCommand(List.of("doctor"), manifest));
    ((com.fasterxml.jackson.databind.node.ObjectNode) manifest.get("runtime")).put("nativeGeometry", true);
    LinuxDistributionRuntime.requireCommand(List.of("doctor"), manifest);
  }

  @Test
  void linuxArm64PackageUsesOnlyTheRegionalWorkflowOnItsOwnArchitecture() throws IOException {
    String platform = "linux-aarch64";
    DistributionRuntime.requireCompatiblePlatform(platform, "Linux", "aarch64");
    DistributionRuntime.requireCompatiblePlatform(platform, "Linux", "arm64");
    assertThrows(IOException.class, () -> DistributionRuntime.requireCompatiblePlatform(platform, "Linux", "amd64"));
    assertThrows(IOException.class, () -> DistributionRuntime.requireCompatiblePlatform(platform, "Linux", "arm"));
    assertThrows(IOException.class, () -> DistributionRuntime.requireCompatiblePlatform(platform, "Mac OS X", "aarch64"));
    var manifest = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
      .put("schema", "bst.java-rbt-distribution/v1").put("entrypoint", "planetiler-rbt.jar").put("platform", platform);
    var runtime = manifest.putObject("runtime").put("profile", "regional-osm-and-buildings");
    LinuxDistributionRuntime.requireManifest(manifest);
    LinuxDistributionRuntime.requireCommand(List.of("render", "--request", "country.json"), manifest);
    LinuxDistributionRuntime.requireCommand(List.of("import-overture-buildings", "--request", "buildings.json"), manifest);
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireCommand(List.of("doctor"), manifest));
    runtime.put("nativeGis", true);
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireManifest(manifest));
    runtime.put("nativeGis", false).put("nativeGeometry", true);
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireManifest(manifest));
  }

  @Test
  void linuxRequiresMatchingLittleEndianElf64Sqlite(@TempDir Path temp) throws IOException {
    byte[] header = {0x7f, 'E', 'L', 'F', 2, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0, (byte) 183, 0};
    Path sqlite = Files.write(temp.resolve("libsqlitejdbc.so"), header);
    LinuxDistributionRuntime.requireSqliteArchitecture(sqlite, "linux-aarch64");
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireSqliteArchitecture(sqlite, "linux-x86_64"));
    header[18] = 62;
    Files.write(sqlite, header);
    LinuxDistributionRuntime.requireSqliteArchitecture(sqlite, "linux-x86_64");
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireSqliteArchitecture(sqlite, "linux-aarch64"));
    header[5] = 2;
    Files.write(sqlite, header);
    assertThrows(IOException.class, () -> LinuxDistributionRuntime.requireSqliteArchitecture(sqlite, "linux-x86_64"));
  }
}
