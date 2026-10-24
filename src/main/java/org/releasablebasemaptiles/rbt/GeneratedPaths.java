package org.releasablebasemaptiles.rbt;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;

/** Resolve existing junctions before checking a possibly new output path. */
public final class GeneratedPaths {
  private GeneratedPaths() {}

  public static Path canonical(Path path) throws IOException {
    Path existing = path.toAbsolutePath().normalize();
    var tail = new ArrayDeque<Path>();
    while (!Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
      if (existing.getParent() == null) throw new IOException("No existing path ancestor: " + path);
      tail.addFirst(existing.getFileName());
      existing = existing.getParent();
    }
    Path result = existing.toRealPath();
    for (Path part : tail) result = result.resolve(part);
    return result;
  }
}
