package org.releasablebasemaptiles.rbt.geometry;

import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Launches workers with the parent's Java distribution and explicit native bindings. */
public final class JavaWorkerRuntime {
  public static final String LINUX_WORKER_GROUP_MEMORY_MIB_PROPERTY = "rbt.linux_worker_group_memory_mib";
  private static final long MIB = 1024L * 1024L;
  static final long FRAMED_WORKER_MEMORY_BYTES = 2048 * MIB;

  private static volatile WorkerMemoryLimit currentProcessLimit;
  private JavaWorkerRuntime() {}

  public static Map<String,Long> currentProcessMemorySnapshot() throws Exception {
    var limit=currentProcessLimit;
    if(limit==null)throw new IOException("No current process WorkerMemoryLimit was installed");
    return limit.snapshot();
  }

  public static boolean enabled() {
    String backend = System.getProperty("rbt.geometry_worker_backend", "java");
    if (!Set.of("java", "python").contains(backend)) throw new IllegalArgumentException("Unknown native worker backend");
    return backend.equals("java");
  }

  public static Map<String,Long> limitCurrentProcess(long bytes) throws Exception {
    if(bytes<64L*1024*1024)throw new IllegalArgumentException("Process memory ceiling must be at least 64 MiB");
    var limit=new WorkerMemoryLimit(bytes,true);
    currentProcessLimit=limit;
    return limit.snapshot();
  }

  static Process start(ProcessBuilder builder) throws IOException {
    if (enabled() && System.getProperty("rbt.native_identity_root") != null) {
      if (isLinux()) throw new IOException("The Windows worker identity launcher is unavailable on Linux");
      return org.releasablebasemaptiles.rbt.runtime.NativeProcessLauncherV2.start(builder);
    }
    return builder.start();
  }

  public static List<String> command(String... arguments) {
    var result = new ArrayList<String>();
    result.add(Path.of(System.getProperty("java.home"), "bin", isLinux() ? "java" : "java.exe").toString());
    result.add("-Xmx1g");
    result.add("-XX:ActiveProcessorCount=2");
    result.add("--enable-native-access=ALL-UNNAMED");
    for (String property : List.of("rbt.geodesic_config", "rbt.geometry_geos_config", "rbt.geos_library", "rbt.geos_version", "rbt.wagyu_config", "java.io.tmpdir", "org.sqlite.lib.path", "org.sqlite.lib.name")) {
      if (System.getProperty(property) != null) result.add("-D" + property + "=" + System.getProperty(property));
    }
    Long groupMemory = linuxWorkerGroupMemoryMiB();
    if (groupMemory != null) result.add("-D" + LINUX_WORKER_GROUP_MEMORY_MIB_PROPERTY + "=" + groupMemory);
    result.add("-cp");
    result.add(System.getProperty("java.class.path"));
    result.add(JavaGeometryWorker.class.getName());
    result.addAll(List.of(arguments));
    return result;
  }

  static boolean isLinux() {
    return System.getProperty("os.name").equals("Linux");
  }

  public static Long linuxWorkerGroupMemoryMiB() {
    String value = System.getProperty(LINUX_WORKER_GROUP_MEMORY_MIB_PROPERTY);
    if (!isLinux() || value == null) return null;
    try {
      long mib = Long.parseLong(value);
      if (mib > 0 && mib <= Long.MAX_VALUE / MIB) return mib;
    } catch (NumberFormatException ignored) {
      // The same diagnostic covers malformed and out-of-range values.
    }
    throw new IllegalArgumentException(LINUX_WORKER_GROUP_MEMORY_MIB_PROPERTY + " requires a positive integer MiB ceiling");
  }

  public static void requireLinuxWorkerGroupAtMost(long bytes) throws IOException {
    new LinuxWorkerMemory(bytes);
  }

  static long framedWorkerMemoryCeiling() {
    Long groupMemory = linuxWorkerGroupMemoryMiB();
    return groupMemory == null ? FRAMED_WORKER_MEMORY_BYTES : groupMemory * MIB;
  }

  static String memoryCeilingField() {
    return isLinux() ? "sharedCgroupMemoryCeilingBytes" : "processMemoryLimitBytes";
  }

  static void describeMemoryCeiling(Map<String, Object> receipt, long ceiling) {
    receipt.put(memoryCeilingField(), ceiling);
    if (isLinux()) receipt.put("memoryScope", "shared-linux-cgroup-v2");
  }

  public static String codeSha() throws IOException {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      for (Class<?> type : List.of(JavaGeometryWorker.class, JavaWorkerRuntime.class, GeosKernel.class,
          WagyuKernel.class, WorkerMemoryLimit.class, LinuxWorkerMemory.class, GdalRepairWorker.class)) {
        try (var input = type.getResourceAsStream(type.getSimpleName() + ".class")) {
          if (input == null) throw new IOException("Missing worker class resource");
          digest.update(input.readAllBytes());
        }
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
  }
}
