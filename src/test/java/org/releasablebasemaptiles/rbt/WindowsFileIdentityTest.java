package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@EnabledOnOs(OS.WINDOWS)
class WindowsFileIdentityTest {
  @TempDir Path temporary;

  @Test void matchesPythonReceiptsAndExcludesWritersUntilClose() throws Exception {
    Path input = temporary.toRealPath().resolve("source.parquet");
    Files.writeString(input, "identity fixture");
    var process = new ProcessBuilder(System.getenv().getOrDefault("RBT_PYTHON", "python"), "-B", "-c",
      "import os,json,sys; s=os.stat(sys.argv[1]); print(json.dumps(dict(device=s.st_dev,inode=s.st_ino,size=s.st_size,mtime_ns=s.st_mtime_ns)))", input.toString()).start();
    byte[] expected = process.getInputStream().readAllBytes();
    assertEquals(0, process.waitFor(), new String(process.getErrorStream().readAllBytes()));
    try (var file = new WindowsFileIdentity(input)) {
      assertTrue(file.stamp().matches(new ObjectMapper().readTree(expected)));
      var before = file.stamp();
      assertThrows(java.io.IOException.class, () -> Files.writeString(input, "writer must fail"));
      assertEquals(before, file.stamp());
    }
    Files.writeString(input, "writer succeeds after close");
  }

  @Test void opensLongPhysicalPathWithSameIdentityAndExcludesWritersAndDeletion() throws Exception {
    Path folder = Files.createDirectories(temporary.toRealPath().resolve("a".repeat(104)).resolve("b".repeat(104)));
    String name = "source-å-🌍.osm.pbf";
    int padding = Math.max(0, 261 - folder.toString().length() - name.length() - 1);
    Path input = Files.writeString(folder.resolve("c".repeat(padding) + name), "long identity fixture").toRealPath();
    assertTrue(input.toString().length() > 260);
    Path normalizedAlias = folder.resolve("unused").resolve("..").resolve(input.getFileName());
    Path renamed = folder.resolve("source-renamed.osm.pbf");

    try (var file = new WindowsFileIdentity(normalizedAlias);
         var reopened = new WindowsFileIdentity(input)) {
      var stamp = file.stamp();
      assertEquals(stamp, reopened.stamp());
      assertEquals(Files.size(input), stamp.size());
      assertEquals(Files.getLastModifiedTime(input).to(TimeUnit.NANOSECONDS), stamp.modifiedNanos());
      assertThrows(IOException.class, () -> Files.writeString(input, "writer must fail"));
      assertThrows(IOException.class, () -> Files.delete(input));
      assertThrows(IOException.class, () -> Files.move(input, renamed));
      assertEquals(stamp, file.stamp());
    }
    Files.move(input, renamed);
    Files.writeString(renamed, "writer succeeds after close");
  }

  @Test void encodesLongUncPathAfterWin32Normalization() throws Exception {
    Path share = Path.of("\\\\fileserver\\share\\" + "a".repeat(124) + "\\" + "b".repeat(124));
    Path input = share.resolve("unused").resolve("..").resolve("source.pbf");
    assertEquals("\\\\?\\UNC\\" + share.resolve("source.pbf").toString().substring(2), WindowsFileIdentity.win32Path(input));
  }

  @Test void diagnosesMissingSourceUsingErrorFromFailingCall() {
    var error = assertThrows(IOException.class, () -> new WindowsFileIdentity(temporary.resolve("missing.pbf")));
    assertEquals("Open source failed, Windows error 2", error.getMessage());
  }
}
