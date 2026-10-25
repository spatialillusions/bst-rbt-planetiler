package org.releasablebasemaptiles.rbt.runtime;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Optional metadata at actual SDK map/free calls; never holds buffer references. */
public final class MappedFileRegistryV1 {
  private MappedFileRegistryV1() {}
  private static final Batch DISABLED = new Batch(null,0,0);
  private static final int MAX_VIEWS=16_384;

  private static final class Global {
    private static final Session SESSION=fromEnvironment();
  }

  private static Session fromEnvironment() {
    String directory=System.getenv("RBT_MMAP_REGISTRY_V1_DIRECTORY");
    String token=System.getenv("RBT_MMAP_REGISTRY_V1_TOKEN");
    if(directory==null && token==null) return null;
    try {
      if(directory==null || token==null) throw new IOException("Both registry directory and token are required");
      long minimum=Long.parseLong(System.getenv().getOrDefault("RBT_MMAP_REGISTRY_V1_MINIMUM_BYTES","8589934592"));
      long timeout=Long.parseLong(System.getenv().getOrDefault("RBT_MMAP_REGISTRY_V1_RELEASE_TIMEOUT_MS","30000"));
      return new Session(Path.of(directory),token,minimum,timeout);
    } catch(IOException | IllegalArgumentException error) {
      throw new IllegalStateException("Invalid mmap registry configuration",error);
    }
  }

  public static Batch begin(long fileBytes) throws IOException {
    return Global.SESSION==null ? DISABLED : Global.SESSION.begin(fileBytes);
  }

  public static void beforeFree(ByteBuffer... buffers) throws IOException {
    if(Global.SESSION!=null) Global.SESSION.beforeFree(buffers);
  }

  private static long address(ByteBuffer buffer) {
    return MemorySegment.ofBuffer(buffer.duplicate().clear()).address();
  }

  private record View(long group,long base,long offset,long length,long fileBytes) {}

  public static final class Batch {
    private final Session session;
    private final long group,fileBytes;
    private final List<View> views=new ArrayList<>();
    private boolean committed;
    private Batch(Session session,long group,long fileBytes) {
      this.session=session;this.group=group;this.fileBytes=fileBytes;
    }
    public void add(ByteBuffer buffer,long offset,long length) throws IOException {
      if(session==null) return;
      if(committed || !buffer.isDirect() || !buffer.isReadOnly() || offset<0 || length<=0 ||
          length!=buffer.capacity() || offset>fileBytes-length) throw new IOException("Invalid mapped buffer registration");
      long base=address(buffer);
      if(base<=0 || (base&65535)!=0 || (offset&65535)!=0) throw new IOException("Unaligned mapped buffer registration");
      views.add(new View(group,base,offset,length,fileBytes));
    }
    public void commit() throws IOException {
      if(session==null) return;
      if(committed) throw new IOException("Map batch already committed");
      committed=true;session.register(views);
    }
  }

  /** Explicit sessions support isolated tests; production uses the opt-in global session. */
  public static final class Session {
    private final Path directory;
    private final String token;
    private final long minimumBytes,releaseTimeoutMs,pid,startEpochMilli;
    private final Map<Long,View> active=new LinkedHashMap<>();
    private final Set<Long> retiring=new HashSet<>();
    private long revision,group,registeredViews,retiredViews;
    private boolean failed;

    public Session(Path directory,String token,long minimumBytes,long releaseTimeoutMs) throws IOException {
      if(token==null || !token.matches("[0-9a-f]{32}") || minimumBytes<0 ||
          releaseTimeoutMs<100 || releaseTimeoutMs>300_000) throw new IOException("Invalid registry session settings");
      this.directory=directory.toRealPath();this.token=token;
      this.minimumBytes=minimumBytes;this.releaseTimeoutMs=releaseTimeoutMs;
      pid=ProcessHandle.current().pid();
      startEpochMilli=ProcessHandle.current().info().startInstant().orElseThrow().toEpochMilli();
      if(!Files.isDirectory(this.directory)) throw new IOException("Registry needs a fresh directory");
      try(var entries=Files.list(this.directory)) {
        if(entries.findAny().isPresent()) throw new IOException("Registry directory is not empty");
      }
      publish();
    }

    public synchronized Batch begin(long fileBytes) throws IOException {
      healthy();
      if(fileBytes<0) throw new IOException("Invalid registered file length");
      return fileBytes<minimumBytes ? DISABLED : new Batch(this,++group,fileBytes);
    }

    private synchronized void register(List<View> views) throws IOException {
      healthy();
      Set<Long> added=new HashSet<>();
      if(active.size()+views.size()>MAX_VIEWS) throw failure("Registry view limit exceeded");
      for(View view:views) {
        if(active.containsKey(view.base) || !added.add(view.base)) throw failure("Duplicate live mapped address");
      }
      for(View view:views) active.put(view.base,view);
      registeredViews+=views.size();
      if(!views.isEmpty()) publish();
    }

    public void beforeFree(ByteBuffer... buffers) throws IOException {
      Set<Long> bases=new HashSet<>(),groups=new HashSet<>();
      synchronized(this) {
        healthy();
        for(ByteBuffer buffer:buffers) {
          if(buffer!=null && buffer.isDirect()) {
            long base=address(buffer);
            View view=active.get(base);
            if(view!=null) { bases.add(base);groups.add(view.group); }
          }
        }
        if(bases.isEmpty()) return;
        retiring.addAll(bases);publish();
      }
      long deadline=System.nanoTime()+releaseTimeoutMs*1_000_000;
      while(claimed(groups)) {
        if(System.nanoTime()-deadline>=0) throw failure("Timed out waiting for mmap lease release");
        try { Thread.sleep(10); }
        catch(InterruptedException error) {
          Thread.currentThread().interrupt();throw failure("Interrupted during mmap lease release");
        }
      }
      // Retire before Unsafe unmapping: avoids address reuse racing with the
      // next map. Failure to unmap can only leave uncounted buffers afterward.
      synchronized(this) {
        for(long base:bases) {
          if(active.remove(base)!=null)retiredViews++;
          retiring.remove(base);
        }
        publish();
      }
    }

    private boolean claimed(Set<Long> groups) throws IOException {
      boolean found=false;
      for(long id:groups) {
        Path claim=directory.resolve(id+".lease");
        if(Files.exists(claim)) {
          String value;
          try {
            if(Files.size(claim)!=33) throw failure("Invalid mmap lease claim size");
            value=Files.readString(claim);
          }
          catch(java.nio.file.NoSuchFileException race) { continue; }
          if(!value.equals(token+"\n")) throw failure("Invalid mmap lease claim");
          found=true;
        }
      }
      return found;
    }

    private synchronized void healthy() throws IOException {
      if(failed) throw new IOException("Mmap registry session has failed");
    }

    private synchronized IOException failure(String message) {
      failed=true;
      try { publish(); } catch(IOException ignored) { /* marker is attempted below */ }
      try { Files.writeString(directory.resolve("failed.marker"),message+"\n",
          StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE); }
      catch(IOException ignored) { /* monitor also requires final empty healthy registry */ }
      return new IOException(message);
    }

    private synchronized void publish() throws IOException {
      try { publishSnapshot(); }
      catch(IOException error) {
        failed=true;
        try { Files.writeString(directory.resolve("failed.marker"),"Registry publication failed\n",
            StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE); }
        catch(IOException ignored) { /* final registry/producer checks also fail closed */ }
        throw error;
      }
    }

    private void publishSnapshot() throws IOException {
      long next=++revision;
      StringBuilder json=new StringBuilder("{\"schema\":\"rbt-mmap-registry-v1\",\"token\":\"").append(token)
        .append("\",\"pid\":").append(pid).append(",\"processStartEpochMilli\":\"").append(startEpochMilli)
        .append("\",\"revision\":\"").append(next).append("\",\"state\":\"")
        .append(failed?"failed":active.isEmpty()?"idle":"active")
        .append("\",\"registeredViewCount\":\"").append(registeredViews)
        .append("\",\"retiredViewCount\":\"").append(retiredViews).append("\",\"maps\":[");
      int index=0;
      for(View view:active.values()) {
        if(index++>0) json.append(',');
        json.append("{\"group\":\"").append(view.group).append("\",\"base\":\"").append(view.base)
          .append("\",\"offset\":\"").append(view.offset).append("\",\"length\":\"").append(view.length)
          .append("\",\"fileBytes\":\"").append(view.fileBytes).append("\",\"state\":\"")
          .append(retiring.contains(view.base)?"retiring":"active").append("\"}");
      }
      json.append("]}\n");
      Path temporary=directory.resolve("registry-"+next+".tmp");
      Files.writeString(temporary,json.toString(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
      long deadline=System.nanoTime()+2_000_000_000;
      while(true) {
        try {
          Files.move(temporary,directory.resolve("registry.json"),StandardCopyOption.ATOMIC_MOVE,
              StandardCopyOption.REPLACE_EXISTING);
          return;
        } catch(AtomicMoveNotSupportedException unsupported) {
          throw new IOException("Atomic registry replacement unsupported",unsupported);
        } catch(AccessDeniedException busyReader) {
          if(System.nanoTime()-deadline>=0) throw busyReader;
          try { Thread.sleep(10); }
          catch(InterruptedException error) { Thread.currentThread().interrupt();throw new IOException(error); }
        }
      }
    }
  }
}
