package org.releasablebasemaptiles.diagnostics;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Agent-only output guard: aliases and physical central storage resolve identically. */
public final class TraceOutputPaths {
  private TraceOutputPaths() {}
  public static Path createFresh(String name) throws IOException {
    if(name.isBlank())throw new IOException("Choose an explicit fresh capture directory");
    Path requested=Path.of(name).toAbsolutePath().normalize();
    Path generated=Path.of("test-output").toRealPath();
    Path parent=requested.getParent();
    if(parent==null||!Files.isDirectory(parent))throw new IOException("Create the owned generated capture parent first");
    parent=parent.toRealPath();
    Path target=parent.resolve(requested.getFileName());
    if(target.equals(generated)||!parent.startsWith(generated)||Files.exists(target))
      throw new IOException("Use a fresh capture directory within generated output");
    return Files.createDirectory(target);
  }
}
