package org.releasablebasemaptiles.rbt.geometry;

import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Launches workers with the parent's Java distribution and explicit native bindings. */
public final class JavaWorkerRuntime {
  private JavaWorkerRuntime() {}

  public static boolean enabled() {
    String backend = System.getProperty("rbt.geometry_worker_backend", "java");
    if (!Set.of("java", "python").contains(backend)) throw new IllegalArgumentException("Unknown native worker backend");
    return backend.equals("java");
  }

  public static Map<String,Long> limitCurrentProcess(long bytes) throws Exception {
    if(bytes<64L*1024*1024)throw new IllegalArgumentException("Process memory ceiling must be at least 64 MiB");
    return new WorkerMemoryLimit(bytes,true).snapshot();
  }

  static Process start(ProcessBuilder builder) throws IOException {
    if (enabled() && System.getProperty("rbt.native_identity_root") != null) {
      return org.releasablebasemaptiles.rbt.runtime.NativeProcessLauncherV2.start(builder);
    }
    return builder.start();
  }

  public static List<String> command(String... arguments) {
    var result = new ArrayList<String>();
    result.add(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString());
    result.add("-Xmx1g");
    result.add("-XX:ActiveProcessorCount=2");
    result.add("--enable-native-access=ALL-UNNAMED");
    for (String property : List.of("rbt.geodesic_config", "rbt.geos_library", "rbt.geos_version", "rbt.wagyu_config", "java.io.tmpdir", "org.sqlite.lib.path", "org.sqlite.lib.name")) {
      if (System.getProperty(property) != null) result.add("-D" + property + "=" + System.getProperty(property));
    }
    result.add("-cp");
    result.add(System.getProperty("java.class.path"));
    result.add(JavaGeometryWorker.class.getName());
    result.addAll(List.of(arguments));
    return result;
  }

  public static String codeSha() throws IOException {
    try {
      var digest = MessageDigest.getInstance("SHA-256");
      for (Class<?> type : List.of(JavaGeometryWorker.class, JavaWorkerRuntime.class, GeosKernel.class,
          WagyuKernel.class, WorkerMemoryLimit.class, GdalRepairWorker.class)) {
        try (var input = type.getResourceAsStream(type.getSimpleName() + ".class")) {
          if (input == null) throw new IOException("Missing worker class resource");
          digest.update(input.readAllBytes());
        }
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
  }
}
