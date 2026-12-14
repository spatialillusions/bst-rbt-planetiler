package org.releasablebasemaptiles.rbt.geometry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Workers share the caller's no-swap cgroup. Its cap also bounds each worker. */
final class LinuxWorkerMemory {
  private static final Path ROOT = Path.of("/sys/fs/cgroup");
  private final Path group;
  private final long maximum;

  LinuxWorkerMemory(long requestedLimit) throws IOException {
    group = currentGroup();
    maximum = value("memory.max");
    if (maximum < 1 || maximum > requestedLimit || value("memory.swap.max") != 0) {
      throw new IOException("Linux geometry worker requires a cgroup v2 with memory.max at or below "
        + requestedLimit + " bytes and memory.swap.max=0");
    }
  }

  Map<String, Long> snapshot() throws IOException {
    if (!currentGroup().equals(group) || value("memory.max") != maximum || value("memory.swap.max") != 0) {
      throw new IOException("Linux geometry worker cgroup binding changed");
    }
    long peak = value("memory.peak");
    if (peak < 1) throw new IOException("Linux geometry worker could not read cgroup memory.peak");
    return Map.of("cgroupMemoryMaxBytes", maximum, "cgroupMemorySwapMaxBytes", 0L,
      "cgroupPeakMemoryBytes", peak);
  }

  private static Path currentGroup() throws IOException {
    for (String line : Files.readAllLines(Path.of("/proc/self/cgroup"))) {
      if (!line.startsWith("0::/")) continue;
      Path path = ROOT.resolve(line.substring("0::/".length())).normalize();
      if (path.startsWith(ROOT)) return path;
    }
    throw new IOException("Linux geometry worker requires cgroup v2");
  }

  private long value(String name) throws IOException {
    Path file = group.resolve(name);
    if (!Files.isRegularFile(file)) return -1;
    String raw = Files.readString(file).strip();
    return raw.equals("max") ? -1 : Long.parseLong(raw);
  }
}
