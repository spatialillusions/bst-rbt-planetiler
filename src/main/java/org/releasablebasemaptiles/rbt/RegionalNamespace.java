package org.releasablebasemaptiles.rbt;

import static java.lang.foreign.ValueLayout.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.require;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/** Exact owned namespace identity, including Windows junctions without a script interpreter. */
final class RegionalNamespace {
  private RegionalNamespace() {}
  static boolean windows() { return System.getProperty("os.name").startsWith("Windows"); }
  static String codeIdentity() throws Exception { return SourceAcquisitionSupport.codeIdentity(RegionalNamespace.class, Windows.class); }

  static void physical(Path path) throws Exception {
    for (Path cursor = path.toAbsolutePath().normalize(); cursor != null; cursor = cursor.getParent()) {
      if (!Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) continue;
      var attrs = Files.readAttributes(cursor, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      require(!attrs.isSymbolicLink() && !attrs.isOther(), "Physical path traverses a link/reparse point " + cursor);
    }
  }

  static BigInteger linkId(Path path) throws Exception {
    if (windows()) return Windows.id(path);
    return new BigInteger(Files.getAttribute(path, "unix:ino", LinkOption.NOFOLLOW_LINKS).toString());
  }

  static void create(Path alias, Path target) throws Exception {
    if (windows()) Windows.junction(alias, target);
    else Files.createSymbolicLink(alias, target);
  }

  private static final class Windows {
    private static final Linker LINKER = Linker.nativeLinker();
    private static final SymbolLookup LIBRARY = SymbolLookup.libraryLookup(Path.of(System.getenv("SystemRoot"), "System32", "kernel32.dll"), Arena.global());
    private static MethodHandle method(String name, FunctionDescriptor type) { return LINKER.downcallHandle(LIBRARY.find(name).orElseThrow(), type); }
    private static final MethodHandle OPEN = method("CreateFileW", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
    private static final MethodHandle INFO = method("GetFileInformationByHandleEx", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
    private static final MethodHandle IO = method("DeviceIoControl", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle CLOSE = method("CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle ERROR = method("GetLastError", FunctionDescriptor.of(JAVA_INT));

    private static MemorySegment open(Arena arena, Path path, int access) throws Throwable {
      var name = arena.allocateFrom(JAVA_CHAR, (path.toAbsolutePath() + "\0").toCharArray());
      var handle = (MemorySegment) OPEN.invokeExact(name, access, 7, MemorySegment.NULL, 3, 0x02200000, MemorySegment.NULL);
      if (handle.address() == 0 || handle.address() == -1) throw failure("Open namespace");
      return handle;
    }

    static BigInteger id(Path path) throws Exception {
      try (var arena = Arena.ofConfined()) {
        var handle = open(arena, path, 0);
        try {
          var value = arena.allocate(24, 8);
          if ((int) INFO.invokeExact(handle, 18, value, 24) == 0) throw failure("Read namespace identity");
          byte[] id = value.asSlice(8, 16).toArray(JAVA_BYTE);
          for (int left = 0, right = id.length - 1; left < right; left++, right--) { byte old = id[left]; id[left] = id[right]; id[right] = old; }
          return new BigInteger(1, id);
        } finally { if ((int) CLOSE.invokeExact(handle) == 0) throw failure("Close namespace"); }
      } catch (Throwable error) { throw checked(error); }
    }

    static void junction(Path alias, Path target) throws Exception {
      Files.createDirectory(alias);
      try (var arena = Arena.ofConfined()) {
        var handle = open(arena, alias, 0x40000000);
        try {
          String print = target.toAbsolutePath().toString();
          String substitute = print.startsWith("\\\\") ? "\\??\\UNC\\" + print.substring(2) : "\\??\\" + print;
          byte[] a = substitute.getBytes(java.nio.charset.StandardCharsets.UTF_16LE), b = print.getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
          int bytes = 16 + a.length + b.length + 4;
          require(bytes <= 16384, "Junction target exceeds Windows reparse limit");
          var buffer = arena.allocate(bytes, 8);
          buffer.set(JAVA_INT, 0, 0xA0000003); buffer.set(JAVA_SHORT, 4, (short) (bytes - 8));
          buffer.set(JAVA_SHORT, 8, (short) 0); buffer.set(JAVA_SHORT, 10, (short) a.length);
          buffer.set(JAVA_SHORT, 12, (short) (a.length + 2)); buffer.set(JAVA_SHORT, 14, (short) b.length);
          MemorySegment.copy(a, 0, buffer, JAVA_BYTE, 16, a.length);
          MemorySegment.copy(b, 0, buffer, JAVA_BYTE, 18 + a.length, b.length);
          var returned = arena.allocate(JAVA_INT);
          if ((int) IO.invokeExact(handle, 0x000900A4, buffer, bytes, MemorySegment.NULL, 0, returned, MemorySegment.NULL) == 0) throw failure("Create owned junction");
        } finally { if ((int) CLOSE.invokeExact(handle) == 0) throw failure("Close namespace"); }
      } catch (Throwable error) { throw checked(error); }
    }

    private static IOException failure(String operation) throws Throwable { return new IOException(operation + " failed, Windows error " + (int) ERROR.invokeExact()); }
    private static Exception checked(Throwable error) { if (error instanceof Exception exception) return exception; if (error instanceof Error fatal) throw fatal; return new IllegalStateException(error); }
  }
}
