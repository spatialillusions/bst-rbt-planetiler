package org.releasablebasemaptiles.rbt;

import static java.lang.foreign.ValueLayout.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.Map;

/** Windows identities compatible with retained CPython acquisition receipts. */
final class WindowsFileIdentity implements AutoCloseable {
  private static final int MAX_PATH = 260;
  private static final int MAX_EXTENDED_PATH = 32767;
  private static final Linker LINKER = Linker.nativeLinker();
  private static final StructLayout CALL_STATE = Linker.Option.captureStateLayout();
  private static final long ERROR_OFFSET = CALL_STATE.byteOffset(MemoryLayout.PathElement.groupElement("GetLastError"));
  private static final SymbolLookup KERNEL = SymbolLookup.libraryLookup(
    Path.of(System.getenv("SystemRoot"), "System32", "kernel32.dll"), Arena.global());
  private static final MethodHandle OPEN = method("CreateFileW", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
  private static final MethodHandle FULL_PATH = method("GetFullPathNameW", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
  private static final MethodHandle INFO = method("GetFileInformationByHandleEx", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
  private static final MethodHandle CLOSE = method("CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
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
      var state = arena.allocate(CALL_STATE);
      var wide = wide(arena, win32Path(path));
      // Read access with write/delete exclusion binds the inherited digest for
      // the complete extraction, including the native reader's separate handle.
      handle = (MemorySegment) OPEN.invokeExact(state, wide, 0x80000000, 1, MemorySegment.NULL, 3, 0x200080, MemorySegment.NULL);
      if (handle.address() == 0 || handle.address() == -1) throw failure("Open source", state);
    } catch (Throwable error) { throw checked(error); }
  }

  static String win32Path(Path path) throws Exception {
    String absolute = path.toAbsolutePath().toString();
    // MAX_PATH includes the terminating NUL. Normalize as Java NIO does
    // before adding the extended prefix, which disables Win32 normalization.
    if (absolute.length() < MAX_PATH) return absolute;
    if (absolute.length() >= MAX_EXTENDED_PATH) throw new IOException("Windows source path exceeds the extended path limit");
    try (var arena = Arena.ofConfined()) {
      var state = arena.allocate(CALL_STATE);
      var input = wide(arena, absolute);
      int capacity = (int) FULL_PATH.invokeExact(state, input, 0, MemorySegment.NULL, MemorySegment.NULL);
      if (capacity == 0) throw failure("Normalize source path", state);
      if (capacity > MAX_EXTENDED_PATH) throw new IOException("Windows source path exceeds the extended path limit");
      var buffer = arena.allocate(JAVA_CHAR, capacity);
      int length = (int) FULL_PATH.invokeExact(state, input, capacity, buffer, MemorySegment.NULL);
      if (length == 0) throw failure("Normalize source path", state);
      if (length >= capacity) throw new IOException("Windows source path changed during normalization");
      String normalized = new String(buffer.asSlice(0, length * JAVA_CHAR.byteSize()).toArray(JAVA_CHAR));
      if (normalized.startsWith("\\\\.\\")) throw new IOException("Device paths cannot be used as sources");
      String extended = normalized.startsWith("\\\\") ? "\\\\?\\UNC\\" + normalized.substring(2) : "\\\\?\\" + normalized;
      if (extended.length() >= MAX_EXTENDED_PATH) throw new IOException("Windows source path exceeds the extended path limit");
      return extended;
    } catch (Throwable error) { throw checked(error); }
  }

  Stamp stamp() throws Exception {
    if (closed) throw new IOException("Source identity handle is closed");
    try (var arena = Arena.ofConfined()) {
      var state = arena.allocate(CALL_STATE);
      MemorySegment id = arena.allocate(24, 8), basic = arena.allocate(40, 8), standard = arena.allocate(24, 8);
      if ((int) INFO.invokeExact(state, handle, 18, id, 24) == 0 || (int) INFO.invokeExact(state, handle, 0, basic, 40) == 0
        || (int) INFO.invokeExact(state, handle, 1, standard, 24) == 0) throw failure("Read source identity", state);
      if ((basic.get(JAVA_INT, 32) & (0x400 | 0x10)) != 0) throw new IOException("Regular non-reparse source required");
      byte[] fileId = id.asSlice(8, 16).toArray(JAVA_BYTE);
      for (int left = 0, right = fileId.length - 1; left < right; left++, right--) {
        byte value = fileId[left]; fileId[left] = fileId[right]; fileId[right] = value;
      }
      long nanos = Math.multiplyExact(Math.subtractExact(basic.get(JAVA_LONG, 16), 116444736000000000L), 100);
      return new Stamp(new BigInteger(Long.toUnsignedString(id.get(JAVA_LONG, 0))), new BigInteger(1, fileId), standard.get(JAVA_LONG, 8), nanos);
    } catch (Throwable error) { throw checked(error); }
  }

  int linkCount() throws Exception {
    if (closed) throw new IOException("Source identity handle is closed");
    try (var arena = Arena.ofConfined()) {
      var state = arena.allocate(CALL_STATE);
      var standard = arena.allocate(24, 8);
      if ((int) INFO.invokeExact(state, handle, 1, standard, 24) == 0) throw failure("Read source link count", state);
      return standard.get(JAVA_INT, 16); // FILE_STANDARD_INFO.NumberOfLinks
    } catch (Throwable error) { throw checked(error); }
  }

  @Override public void close() throws Exception {
    if (closed) return;
    closed = true;
    try (var arena = Arena.ofConfined()) {
      var state = arena.allocate(CALL_STATE);
      if ((int) CLOSE.invokeExact(state, handle) == 0) throw failure("Close source identity", state);
    }
    catch (Throwable error) { throw checked(error); }
  }

  private static MemorySegment wide(Arena arena, String value) {
    return arena.allocateFrom(JAVA_CHAR, (value + '\0').toCharArray());
  }

  private static MethodHandle method(String name, FunctionDescriptor signature) {
    return LINKER.downcallHandle(KERNEL.find(name).orElseThrow(), signature, Linker.Option.captureCallState("GetLastError"));
  }
  private static IOException failure(String operation, MemorySegment state) {
    return new IOException(operation + " failed, Windows error " + state.get(JAVA_INT, ERROR_OFFSET));
  }
  private static Exception checked(Throwable error) {
    if (error instanceof Exception exception) return exception;
    if (error instanceof Error fatal) throw fatal;
    return new IllegalStateException("Windows file identity invocation failed", error);
  }
}
