package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Map;

/** Optional append-only finish-stage evidence; records completed stages even when a later stage fails. */
public final class PerformanceTrace {
  private PerformanceTrace() {}
  @FunctionalInterface public interface Operation<T> { T run() throws Exception; }
  public static <T> T measure(String stage, Operation<T> operation) throws Exception {
    long started=System.nanoTime();event(stage,"start",0);
    try { T result=operation.run();event(stage,"complete",(System.nanoTime()-started)/1e9);return result; }
    catch(Exception | Error error) {event(stage,"failed",(System.nanoTime()-started)/1e9);throw error;}
  }
  public static void event(String stage,String status,double seconds) {
    String target=System.getProperty("rbt.performance_trace","");if(target.isEmpty())return;
    try {
      Path root=Path.of("test-output").toRealPath(),path=Path.of(target).toAbsolutePath().normalize();
      Path parent=path.getParent().toRealPath();if(!parent.startsWith(root))throw new IllegalArgumentException("Performance trace outside generated root");
      var row=Map.of("utc",Instant.now().toString(),"stage",stage,"status",status,"seconds",seconds);
      synchronized(PerformanceTrace.class) {Files.writeString(parent.resolve(path.getFileName()),new ObjectMapper().writeValueAsString(row)+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);}
    } catch(java.io.IOException error) {throw new java.io.UncheckedIOException(error);}
  }
}
