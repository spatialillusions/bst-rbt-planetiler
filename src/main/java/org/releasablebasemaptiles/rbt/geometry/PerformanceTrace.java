package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;

/** Optional append-only finish-stage evidence; records completed stages even when a later stage fails. */
public final class PerformanceTrace {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final int MAXIMUM_JOIN_HEARTBEATS = 2880;
  private PerformanceTrace() {}
  @FunctionalInterface public interface Operation<T> { T run() throws Exception; }
  @FunctionalInterface interface JoinOperation<T> { T run(JoinProgress progress) throws Exception; }
  public static <T> T measure(String stage, Operation<T> operation) throws Exception {
    long started=System.nanoTime();event(stage,"start",0);
    try { T result=operation.run();event(stage,"complete",(System.nanoTime()-started)/1e9);return result; }
    catch(Exception | Error error) {event(stage,"failed",(System.nanoTime()-started)/1e9);throw error;}
  }
  public static void event(String stage,String status,double seconds) {
    String target=System.getProperty("rbt.performance_trace","");if(target.isEmpty())return;
    try {
      var row=Map.of("utc",Instant.now().toString(),"stage",stage,"status",status,"seconds",seconds);
      append(ownedTrace(target), row);
    } catch(java.io.IOException error) {throw new java.io.UncheckedIOException(error);}
  }

  private static Path ownedTrace(String target) throws java.io.IOException {
    Path root = Path.of("test-output").toRealPath();
    Path path = Path.of(target).toAbsolutePath().normalize();
    Path parent = path.getParent().toRealPath();
    Path resolved = parent.resolve(path.getFileName());
    if (!parent.startsWith(root) || Files.isSymbolicLink(resolved)) {
      throw new IllegalArgumentException("Performance trace outside generated root");
    }
    return resolved;
  }

  private static synchronized void append(Path target, Map<String, ?> row) throws java.io.IOException {
    Files.writeString(target, JSON.writeValueAsString(row) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
  }

  static <T> T measureJoin(String scope, JoinOperation<T> operation) throws Exception {
    String target = System.getProperty("rbt.performance_trace", "");
    if (target.isEmpty() || !Boolean.getBoolean("rbt.join_progress")) return operation.run(JoinProgress.DISABLED);
    try (var progress = new JoinProgress(scope, ownedTrace(target), MAXIMUM_JOIN_HEARTBEATS, true)) {
      try {
        T result = operation.run(progress);
        progress.finish("complete");
        return result;
      } catch (Exception | Error failure) {
        try { progress.finish("failed"); }
        catch (RuntimeException traceFailure) { if (traceFailure != failure) failure.addSuppressed(traceFailure); }
        throw failure;
      }
    }
  }

  /** One snapshot per minute and fixed phase boundaries. Never traverses rows or geometries. */
  static final class JoinProgress implements AutoCloseable {
    private static final JoinProgress DISABLED = new JoinProgress("", null, 0, false);
    private final String scope;
    private final Path target;
    private final int maximumHeartbeats;
    private final ScheduledExecutorService scheduler;
    private final LongAdder nativeCalls = new LongAdder();
    private final long started;
    private long phaseStarted;
    private int zoom, heartbeats;
    private volatile long processed, total = -1;
    private volatile String activity;
    private String phase = "setup";
    private boolean finished;
    private RuntimeException asyncFailure;

    JoinProgress(String scope, Path target, int maximumHeartbeats, boolean schedule) {
      this.scope = scope;
      this.target = target;
      this.maximumHeartbeats = maximumHeartbeats;
      started = phaseStarted = System.nanoTime();
      if (enabled()) write("start", started);
      if (enabled() && schedule) {
        scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("rbt-join-progress-" + scope).factory());
        scheduler.scheduleWithFixedDelay(this::heartbeat, 60, 60, TimeUnit.SECONDS);
      } else scheduler = null;
    }

    boolean enabled() { return target != null; }

    void phase(String next) { phase(next, zoom, -1); }

    synchronized void phase(String next, int nextZoom, long expected) {
      if (!enabled()) return;
      if (asyncFailure != null) throw asyncFailure;
      long now = System.nanoTime();
      write("complete", now);
      phase = next;
      zoom = nextZoom;
      phaseStarted = now;
      processed = 0;
      total = expected;
      activity = null;
      write("start", now);
    }

    void processed(long count) { if (enabled()) processed = count; }
    void activity(String value) { if (enabled()) activity = value; }
    void nativeCall() { if (enabled()) nativeCalls.increment(); }

    synchronized void heartbeat() {
      if (!enabled() || finished || asyncFailure != null || heartbeats >= maximumHeartbeats) return;
      try {
        write("progress", System.nanoTime());
        heartbeats++;
      } catch (RuntimeException failure) {
        asyncFailure = failure;
      }
    }

    synchronized void finish(String status) {
      if (finished) return;
      finished = true;
      if (asyncFailure != null) throw asyncFailure;
      write(status, System.nanoTime());
    }

    private void write(String status, long now) {
      var row = new LinkedHashMap<String,Object>();
      row.put("utc", Instant.now().toString());
      row.put("stage", scope + "-join/" + phase);
      row.put("status", status);
      row.put("seconds", (now - phaseStarted) / 1e9);
      row.put("joinSeconds", (now - started) / 1e9);
      if (zoom > 0) row.put("zoom", zoom);
      row.put("processed", processed);
      if (total >= 0) row.put("total", total);
      row.put("nativeCallsCompleted", nativeCalls.sum());
      String snapshot = activity;
      if (snapshot != null) row.put("activity", snapshot);
      try { append(target, row); }
      catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
    }

    @Override public void close() {
      if (scheduler != null) scheduler.shutdownNow();
    }
  }
}
