package org.releasablebasemaptiles.rbt.runtime;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;

/** Exact OS birth identity, deliberately distinct from a rounded Java start Instant or a bare PID. */
public record NativeProcessIdentityV1(long pid, String kind, String birth, String bootId) {
  public NativeProcessIdentityV1 {
    if (pid <= 0 || birth == null || !birth.matches("[0-9]+") || Long.parseLong(birth) <= 0) {
      throw new IllegalArgumentException("Invalid process identity");
    }
    if (!("windows-filetime".equals(kind) && "".equals(bootId)) &&
        !("linux-proc-startticks".equals(kind) && UUID.fromString(bootId).toString().equals(bootId))) {
      throw new IllegalArgumentException("Unsupported process identity kind/boot binding");
    }
  }

  public static NativeProcessIdentityV1 capture(long pid) throws IOException {
    if (pid <= 0 || pid > Integer.MAX_VALUE) throw new IOException("Invalid OS PID: " + pid);
    String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
    if (os.startsWith("windows")) return Windows.capture(pid);
    if (os.equals("linux")) {
      // Boot ID and start ticks form the identity; clock rate and wall-clock conversions are unnecessary.
      String boot = Files.readString(Path.of("/proc/sys/kernel/random/boot_id"), StandardCharsets.US_ASCII).strip();
      String stat = Files.readString(Path.of("/proc", Long.toString(pid), "stat"), StandardCharsets.ISO_8859_1);
      return new NativeProcessIdentityV1(pid, "linux-proc-startticks", linuxStartTicks(stat, pid), boot);
    }
    throw new IOException("Exact native process identity is unsupported on " + os);
  }

  public boolean matchesCurrent() throws IOException {
    return equals(capture(pid)); // Inaccessible/absent is an error, not permission to retire files.
  }

  static String linuxStartTicks(String stat, long expectedPid) throws IOException {
    int open = stat.indexOf('('), close = stat.lastIndexOf(')');
    if (open < 1 || close <= open || !stat.substring(0, open).strip().equals(Long.toString(expectedPid))) {
      throw new IOException("Malformed /proc PID/comm");
    }
    String[] fields = stat.substring(close + 1).strip().split("\\s+");
    // After the final ')' field 3 (state) is index 0; field 22 (starttime) is index 19.
    if (fields.length < 20 || !fields[19].matches("[0-9]+")) throw new IOException("Missing /proc starttime");
    try {
      if (Long.parseLong(fields[19]) <= 0) throw new IOException("Nonpositive /proc starttime");
      return fields[19];
    } catch (NumberFormatException error) { throw new IOException("Invalid /proc starttime", error); }
  }

  private static final class Windows {
    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup KERNEL = SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
    private static final MethodHandle OPEN = bind("OpenProcess", FunctionDescriptor.of(ValueLayout.ADDRESS,
      ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
    private static final MethodHandle TIMES = bind("GetProcessTimes", FunctionDescriptor.of(ValueLayout.JAVA_INT,
      ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
    private static final MethodHandle CLOSE = bind("CloseHandle", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));

    private static MethodHandle bind(String name, FunctionDescriptor descriptor) {
      return LINKER.downcallHandle(KERNEL.find(name).orElseThrow(), descriptor);
    }

    private static NativeProcessIdentityV1 capture(long pid) throws IOException {
      MemorySegment handle = MemorySegment.NULL;
      Throwable failure = null;
      try (Arena arena = Arena.ofConfined()) {
        handle = (MemorySegment) OPEN.invokeExact(0x1000, 0, (int) pid); // QUERY_LIMITED_INFORMATION only.
        if (handle.address() == 0) throw new IOException("OpenProcess failed for PID " + pid);
        MemorySegment times = arena.allocate(32, 8);
        int ok = (int) TIMES.invokeExact(handle, times.asSlice(0, 8), times.asSlice(8, 8),
          times.asSlice(16, 8), times.asSlice(24, 8));
        if (ok == 0) throw new IOException("GetProcessTimes failed for PID " + pid);
        long filetime = times.get(ValueLayout.JAVA_LONG_UNALIGNED, 0);
        return new NativeProcessIdentityV1(pid, "windows-filetime", Long.toString(filetime), "");
      } catch (Throwable error) {
        failure = error;
        if (error instanceof Error fatal) throw fatal;
        if (error instanceof IOException io) throw io;
        throw new IOException("Cannot read Windows process birth", error);
      } finally {
        if (handle.address() != 0) {
          try {
            if ((int) CLOSE.invokeExact(handle) == 0) throw new IOException("CloseHandle failed for PID " + pid);
          } catch (Throwable close) {
            if (failure != null) failure.addSuppressed(close);
            else if (close instanceof Error fatal) throw fatal;
            else throw new IOException("Cannot close identity query handle", close);
          }
        }
      }
    }
  }
}
