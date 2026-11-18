package org.releasablebasemaptiles.rbt;

import static java.lang.foreign.ValueLayout.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.Map;

/** Windows identities compatible with retained CPython acquisition receipts. */
final class WindowsFileIdentity implements AutoCloseable {
  private static final Linker LINKER = Linker.nativeLinker();
  private static final SymbolLookup KERNEL = SymbolLookup.libraryLookup(
    Path.of(System.getenv("SystemRoot"), "System32", "kernel32.dll"), Arena.global());
  private static final MethodHandle OPEN = method("CreateFileW", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
  private static final MethodHandle INFO = method("GetFileInformationByHandleEx", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
  private static final MethodHandle CLOSE = method("CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
  private static final MethodHandle ERROR = method("GetLastError", FunctionDescriptor.of(JAVA_INT));
  private final MemorySegment handle;
  private boolean closed;

  record Stamp(BigInteger device, BigInteger inode, long size, long modifiedNanos) {
    boolean matches(JsonNode expected) {
      JsonNode bytes = expected.has("size") ? expected.path("size") : expected.path("bytes");
      JsonNode modified = expected.has("mtime_ns") ? expected.path("mtime_ns") : expected.path("mtimeNs");
      return expected.path("device").isIntegralNumber() && expected.path("inode").isIntegralNumber()
        && bytes.isIntegralNumber() && modified.isIntegralNumber()
        && device.equals(expected.path("device").bigIntegerValue()) && inode.equals(expected.path("inode").bigIntegerValue())
        && BigInteger.valueOf(size).equals(bytes.bigIntegerValue()) && BigInteger.valueOf(modifiedNanos).equals(modified.bigIntegerValue());
    }
    Map<String, Object> sourceStamp() { return Map.of("device", device, "inode", inode, "size", size, "mtime_ns", modifiedNanos); }
  }

  WindowsFileIdentity(Path path) throws Exception {
    try (var arena = Arena.ofConfined()) {
      var wide = arena.allocateFrom(JAVA_CHAR, (path.toAbsolutePath().toString() + '\0').toCharArray());
      // Read access with write/delete exclusion binds the inherited digest for
      // the complete extraction, including the native reader's separate handle.
      handle = (MemorySegment) OPEN.invokeExact(wide, 0x80000000, 1, MemorySegment.NULL, 3, 0x200080, MemorySegment.NULL);
      if (handle.address() == 0 || handle.address() == -1) throw failure("Open source");
    } catch (Throwable error) { throw checked(error); }
  }

  Stamp stamp() throws Exception {
    if (closed) throw new IOException("Source identity handle is closed");
    try (var arena = Arena.ofConfined()) {
      MemorySegment id = arena.allocate(24, 8), basic = arena.allocate(40, 8), standard = arena.allocate(24, 8);
      if ((int) INFO.invokeExact(handle, 18, id, 24) == 0 || (int) INFO.invokeExact(handle, 0, basic, 40) == 0
        || (int) INFO.invokeExact(handle, 1, standard, 24) == 0) throw failure("Read source identity");
      if ((basic.get(JAVA_INT, 32) & (0x400 | 0x10)) != 0) throw new IOException("Regular non-reparse source required");
      byte[] fileId = id.asSlice(8, 16).toArray(JAVA_BYTE);
      for (int left = 0, right = fileId.length - 1; left < right; left++, right--) {
        byte value = fileId[left]; fileId[left] = fileId[right]; fileId[right] = value;
      }
      long nanos = Math.multiplyExact(Math.subtractExact(basic.get(JAVA_LONG, 16), 116444736000000000L), 100);
      return new Stamp(new BigInteger(Long.toUnsignedString(id.get(JAVA_LONG, 0))), new BigInteger(1, fileId), standard.get(JAVA_LONG, 8), nanos);
    } catch (Throwable error) { throw checked(error); }
  }

  @Override public void close() throws Exception {
    if (closed) return;
    closed = true;
    try { if ((int) CLOSE.invokeExact(handle) == 0) throw failure("Close source identity"); }
    catch (Throwable error) { throw checked(error); }
  }

  private static MethodHandle method(String name, FunctionDescriptor signature) {
    return LINKER.downcallHandle(KERNEL.find(name).orElseThrow(), signature);
  }
  private static IOException failure(String operation) throws Throwable {
    return new IOException(operation + " failed, Windows error " + (int) ERROR.invokeExact());
  }
  private static Exception checked(Throwable error) {
    if (error instanceof Exception exception) return exception;
    if (error instanceof Error fatal) throw fatal;
    return new IllegalStateException("Windows file identity invocation failed", error);
  }
}
