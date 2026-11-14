package org.releasablebasemaptiles.rbt.runtime;

import java.io.IOException;
import java.lang.foreign.*;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;

/** Default-off Windows JNI identity gate, BEFORE any SQLite data connection.
 * Does not extract/install a library or change shared settings. The owner binds
 * exact SDK/JDK/class resources and this private ordinary file before launch.
 * Windows fileKey may be null: outer NTFS file-ID/link/reparse and whole source
 * before/after bindings remain required. Actual Win32 module origin is queried.
 */
public final class SqliteNativeBindingV1 {
  public static final String ENABLE_PROPERTY = "rbt.sqlite_native_binding_v1";
  private SqliteNativeBindingV1() {}
  public record Binding(Path sdkJar, Path library, String librarySha256) {
    public Binding {
      Objects.requireNonNull(sdkJar); Objects.requireNonNull(library);
      if (librarySha256 == null || !librarySha256.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Exact private JNI SHA required");
    }
  }
  public record Evidence(String libraryPath, String librarySha256, long libraryBytes,
                         String actualWin32ModulePath, String actualLoaderCodeSource, String actualNativeDbCodeSource,
                         boolean initializedBeforeDataConnection, boolean javaFileKeyAvailable,
                         boolean qualifiedOuterPhysicalBindingRequired) {}
  private static String sha(Path path) throws Exception {
    var digest=MessageDigest.getInstance("SHA-256");byte[] bytes=new byte[1<<20];
    try(var in=Files.newInputStream(path)){int n;while((n=in.read(bytes))!=-1)digest.update(bytes,0,n);}
    return HexFormat.of().formatHex(digest.digest());
  }
  private static MemorySegment wide(Arena arena,String value) {
    var result=arena.allocate((value.length()+1L)*2,2);
    var chars=ValueLayout.JAVA_CHAR.withOrder(ByteOrder.LITTLE_ENDIAN);
    for(int i=0;i<value.length();i++)result.setAtIndex(chars,i,value.charAt(i));result.setAtIndex(chars,value.length(),'\0');return result;
  }
  private static Path modulePath(Path expected) throws Exception {
    try(var arena=Arena.ofConfined()) {
      var symbols=SymbolLookup.libraryLookup("kernel32.dll",arena);var linker=Linker.nativeLinker();
      var getModule=linker.downcallHandle(symbols.find("GetModuleHandleW").orElseThrow(),FunctionDescriptor.of(ValueLayout.ADDRESS,ValueLayout.ADDRESS));
      var getName=linker.downcallHandle(symbols.find("GetModuleFileNameW").orElseThrow(),FunctionDescriptor.of(ValueLayout.JAVA_INT,ValueLayout.ADDRESS,ValueLayout.ADDRESS,ValueLayout.JAVA_INT));
      MemorySegment handle;int size;var buffer=arena.allocate(32768L*2,2);
      try {
        handle=(MemorySegment)getModule.invokeExact(wide(arena,expected.toString()));
        if(handle.address()==0)throw new IOException("Actual expected private SQLite module is not loaded; no fallback origin accepted");
        size=(int)getName.invokeExact(handle,buffer,32768);
      }catch(Throwable error){if(error instanceof Exception exception)throw exception;throw new IOException("Actual module identity query failed",error);}
      if(size<=0||size>=32767)throw new IOException("Actual Win32 module origin unavailable/truncated; never treated as absence");
      var chars=ValueLayout.JAVA_CHAR.withOrder(ByteOrder.LITTLE_ENDIAN);char[] result=new char[size];
      for(int i=0;i<size;i++)result[i]=buffer.getAtIndex(chars,i);return Path.of(new String(result)).toRealPath();
    }
  }
  private static Path classOrigin(String name) throws Exception {
    Class<?> type=Class.forName(name,false,SqliteNativeBindingV1.class.getClassLoader());
    return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
  }
  public static Evidence bindBeforeData(Binding binding) throws Exception {
    if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("SQLite native identity binding is default-off");
    if(!System.getProperty("os.name","").startsWith("Windows"))throw new IOException("This actual Win32 origin gate requires separate Linux qualification");
    Path path=binding.library.toRealPath(),sdk=binding.sdkJar.toRealPath();
    var before=Files.readAttributes(binding.library,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    if(!before.isRegularFile()||before.isSymbolicLink()||before.size()<1||before.size()>16L<<20||
        !path.getFileName().toString().equals("sqlitejdbc.dll")||!sha(path).equals(binding.librarySha256))
      throw new IOException("Exact finite ordinary private JNI bytes required BEFORE load");
    if(!Path.of(System.getProperty("org.sqlite.lib.path","")).toRealPath().equals(path.getParent())||
        !System.getProperty("org.sqlite.lib.name","").equals(path.getFileName().toString()))
      throw new IOException("Explicit private SQLite loader path/name required; no automatic extraction assumption");
    Path loader=classOrigin("org.sqlite.SQLiteJDBCLoader"),nativeDb=classOrigin("org.sqlite.core.NativeDB");
    if(!loader.equals(sdk)||!nativeDb.equals(sdk))throw new IOException("Actual first-JAR SQLite loader/NativeDB origin differs");
    Object initialized=Class.forName("org.sqlite.SQLiteJDBCLoader",true,SqliteNativeBindingV1.class.getClassLoader()).getMethod("initialize").invoke(null);
    if(!Boolean.TRUE.equals(initialized))throw new IOException("Actual pinned JNI did not initialize before data connection");
    Path loaded=modulePath(path);if(!loaded.equals(path))throw new IOException("Actual Win32 SQLite module came from another library path");
    var after=Files.readAttributes(binding.library,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    if(!Objects.equals(before.fileKey(),after.fileKey())||before.size()!=after.size()||!before.creationTime().equals(after.creationTime())||
        !before.lastModifiedTime().equals(after.lastModifiedTime())||!sha(loaded).equals(binding.librarySha256))
      throw new IOException("Loaded private JNI bytes/available identity changed");
    return new Evidence(path.toString(),binding.librarySha256,before.size(),loaded.toString(),loader.toString(),nativeDb.toString(),true,before.fileKey()!=null,true);
  }
  /** After data work: no new initialization or before-data claim is made. */
  public static void verifyStillLoaded(Binding binding,Evidence before) throws Exception {
    if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("SQLite native identity binding is default-off");
    Path path=binding.library.toRealPath();
    if(!path.toString().equals(before.libraryPath)||!modulePath(path).equals(path)||!sha(path).equals(before.librarySha256)||
        !before.librarySha256.equals(binding.librarySha256))throw new IOException("Actual loaded JNI origin/content changed after data work");
  }
}
