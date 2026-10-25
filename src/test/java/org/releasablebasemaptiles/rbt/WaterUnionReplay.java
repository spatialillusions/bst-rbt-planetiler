package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ForkJoinTask;
import java.util.zip.GZIPInputStream;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.releasablebasemaptiles.rbt.geometry.ParallelWaterUnion;

/** CLI for replay-water-unions.py; compares full ordered WKB, not normalized topology. */
public final class WaterUnionReplay {
  private record Pending(long root, int vertices, long started, ForkJoinTask<Geometry> result) {}
  public static void main(String[] args) throws Exception {
    if(args.length<3||args.length>4)throw new IllegalArgumentException("Use capture report workers [legacy|uniform]");
    String graphKeys=JtsGraphKeys.configure(com.onthegomap.planetiler.config.Arguments.of("jts_graph_keys",args.length==4?args[3]:"legacy"));
    int workers = Integer.parseInt(args[2]);
    if(workers<0||workers>64)throw new IllegalArgumentException("Replay workers must be 0..64");
    var precision = new PrecisionModel(1_000_000);
    var reader = new WKBReader(); var writer = new WKBWriter();
    var results = new ArrayList<Map<String,Object>>();
    var digest = MessageDigest.getInstance("SHA-256");
    long started = System.nanoTime();
    long cpuBefore = ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
    long queuedVertices = 0, peakBuffered = 0;
    var pending = new ArrayDeque<Pending>();
    boolean success = false;
    try (var unions = new ParallelWaterUnion(Math.max(1, workers));
         var stream = new DataInputStream(new GZIPInputStream(Files.newInputStream(Path.of(args[0]))))) {
      try {
        if (stream.readInt() != 0x57415431) throw new IllegalArgumentException("Wrong water capture format");
        int groups = stream.readInt();
        for (int i=0; i<groups; i++) {
          long root = stream.readLong(); int count = stream.readInt(); int vertices = 0;
          var parts = new ArrayList<Geometry>();
          for (int j=0; j<count; j++) {
            int length = stream.readInt();
            if (length < 0 || length > 128*1024*1024) throw new IllegalArgumentException("Invalid geometry length");
            byte[] bytes = stream.readNBytes(length);
            if (bytes.length != length) throw new IllegalArgumentException("Truncated geometry");
            Geometry geometry = GeometryPrecisionReducer.reduce(reader.read(bytes), precision);
            vertices = Math.addExact(vertices, geometry.getNumPoints()); parts.add(geometry);
          }
          if (vertices > 2_000_000) throw new IllegalArgumentException("Captured group exceeds production vertex cap");
          peakBuffered = Math.max(peakBuffered, queuedVertices + vertices);
          if (workers == 0) {
            long componentStarted = System.nanoTime();
            record(root, vertices, componentStarted, UnaryUnionNG.union(parts, precision), writer, digest, results);
          } else {
            while (!pending.isEmpty() && (pending.size() >= workers || queuedVertices + vertices > 2_000_000)) {
              var first = pending.removeFirst();
              record(first.root, first.vertices, first.started, first.result.get(), writer, digest, results);
              queuedVertices -= first.vertices;
            }
            pending.addLast(new Pending(root, vertices, System.nanoTime(), unions.submit(parts, precision)));
            queuedVertices += vertices;
          }
          if (i % 100 == 0) System.out.println("loaded=" + i + "/" + groups);
        }
        if (stream.read() != -1) throw new IllegalArgumentException("Unexpected capture suffix");
        while (!pending.isEmpty()) {
          var first = pending.removeFirst();
          record(first.root, first.vertices, first.started, first.result.get(), writer, digest, results);
        }
        var report = new LinkedHashMap<String,Object>();
        report.put("workers", workers); report.put("components", results);
        report.put("jtsGraphKeys",graphKeys);
        report.put("orderedWkbSha256", HexFormat.of().formatHex(digest.digest()));
        report.put("elapsedSeconds", (System.nanoTime()-started)/1e9);
        report.put("cpuSeconds", (ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos()-cpuBefore)/1e9);
        report.put("union", unions.diagnostics()); report.put("peakBufferedInputVertices", peakBuffered);
        report.put("maximumHeapBytes", Runtime.getRuntime().maxMemory());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[1]).toFile(), report);
        success = true;
      } finally { if (!success) unions.cancel(); }
    }
  }
  private static void record(long root, int vertices, long started, Geometry geometry, WKBWriter writer,
      MessageDigest all, List<Map<String,Object>> results) throws Exception {
    byte[] bytes = writer.write(geometry); all.update(bytes);
    results.add(Map.of("root", root, "inputVertices", vertices, "wkbBytes", bytes.length,
      "wkbSha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
      "valid", geometry.isValid(), "latencySeconds", (System.nanoTime()-started)/1e9));
  }
}
