package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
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
}
