package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKTReader;

/** Bounded synthetic edge oracle and read-only regional pass-1 replay entry point. */
public class LandcoverLazySourceReplayTest {
  @TempDir Path temporary;
  private record Piece(Geometry geometry,String key,int x,int y) {}
  private static Piece piece(String wkt,String key) throws Exception {
    Geometry shape=new WKTReader().read(wkt);var box=shape.getEnvelopeInternal();
    return new Piece(shape,key,(int)Math.floor((box.getMinX()+box.getMaxX())/200000),
      (int)Math.floor((box.getMinY()+box.getMaxY())/200000));
  }
  private static Piece rectangle(double x,double y,double right,double top,String key) throws Exception {
    return piece("POLYGON (("+x+" "+y+","+right+" "+y+","+right+" "+top+","+x+" "+top+","+x+" "+y+"))",key);
  }
  private static List<Piece> fixture(boolean dense,int count) throws Exception {
      var parts=new ArrayList<Piece>();
      // Negative coordinates, exact grid boundaries, broad envelopes and distant centroid cells.
      parts.add(rectangle(-200000.001,-10,200000.001,10,"wood"));
      parts.add(rectangle(199999,-5,600001,5,"wood"));
      parts.add(rectangle(199999,-5,600001,5,"other"));
      parts.add(rectangle(199999,-5,600001,5,"wood")); // Same-cell exclusion.
      parts.add(piece("POLYGON ((0 1000000,400000 1000000,400000 1400000,0 1400000,0 1000000),"+
        "(100000 1100000,100000 1300000,300000 1300000,300000 1100000,100000 1100000))","wood"));
      parts.add(rectangle(110000,1110000,120000,1120000,"wood")); // Envelope candidate inside hole, exact miss.
      parts.add(rectangle(100000,1110000,110000,1120000,"wood")); // Touches hole boundary.
      for(int i=0;i<count;i++) {
        if(dense)parts.add(rectangle(98900+(i%2)*200,-1000,100900+(i%2)*200,1000,"wood"));
        else parts.add(rectangle(-5000000+i*50000,2000000,-4999990+i*50000,2000010,"wood"));
      }
      return parts;
  }
  private static void writeFixture(Path database,List<Piece> parts) throws Exception {
    try(var store=new SpatialStore(database)) {
      for(int i=0;i<parts.size();i++){var part=parts.get(i);store.add("landcover_pass1",i+1,
        Map.of("_key",part.key,"_cellx",part.x,"_celly",part.y),part.geometry);}
    }
  }
  @Test void lazyMatchesEveryBruteForceEdgeAndComponentForSparseAndDenseSkews() throws Exception {
    for(boolean dense:List.of(false,true)) {
      var parts=fixture(dense,64);
      Path database=temporary.resolve(dense?"dense.sqlite":"sparse.sqlite");
      try(var store=new SpatialStore(database)) {
        for(int i=0;i<parts.size();i++) {var part=parts.get(i);store.add("landcover_pass1",i+1,
          Map.of("_key",part.key,"_cellx",part.x,"_celly",part.y),part.geometry);}
        var connection=store.connection();
        // features bounds are doubles, independent of outward-rounded RTree storage.
        try(var sql=connection.createStatement();var rows=sql.executeQuery("SELECT source_id,geom,xmin,xmax,ymin,ymax FROM features ORDER BY source_id")) {
          while(rows.next()) {var box=new org.locationtech.jts.io.WKBReader().read(rows.getBytes(2)).getEnvelopeInternal();
            assertEquals(box.getMinX(),rows.getDouble(3));assertEquals(box.getMaxX(),rows.getDouble(4));
            assertEquals(box.getMinY(),rows.getDouble(5));assertEquals(box.getMaxY(),rows.getDouble(6));}
        }
        Path snapshot=temporary.resolve(dense?"dense-snapshot.sqlite":"sparse-snapshot.sqlite");
        DeferredLandcover.captureAdjacencySnapshot(store,snapshot);
        assertThrows(java.nio.file.FileAlreadyExistsException.class,()->DeferredLandcover.captureAdjacencySnapshot(store,snapshot));
        var expected=new ArrayList<String>();
        for(int i=0;i<parts.size();i++)for(int j=i+1;j<parts.size();j++) {
          var left=parts.get(i);var right=parts.get(j);
          if(left.key.equals(right.key)&&(left.x!=right.x||left.y!=right.y)&&left.geometry.intersects(right.geometry))
            expected.add((i+1)+":"+(j+1));
        }
        Map<?,?> eager=null;
        for(int threads:List.of(1,4))for(var mode:DeferredLandcover.AdjacencySourceMode.values()) {
          var edges=new ArrayList<String>();var components=new IntComponents(parts.size());
          for(int id=1;id<=parts.size();id++)components.add(id);
          var report=DeferredLandcover.replayAdjacency(mode==DeferredLandcover.AdjacencySourceMode.LAZY?snapshot:database,threads,mode,(id,neighbors)->{
            for(int other:neighbors){edges.add(id+":"+other);components.union(id,other);}
          });
          edges.sort(java.util.Comparator.naturalOrder());var sorted=new ArrayList<>(expected);sorted.sort(java.util.Comparator.naturalOrder());
          assertEquals(sorted,edges);
          var oracle=new IntComponents(parts.size());for(int id=1;id<=parts.size();id++)oracle.add(id);
          for(String edge:expected){var ids=edge.split(":");oracle.union(Integer.parseInt(ids[0]),Integer.parseInt(ids[1]));}
          for(int i=1;i<=parts.size();i++)for(int j=1;j<=parts.size();j++)assertEquals(oracle.root(i)==oracle.root(j),components.root(i)==components.root(j));
          var counters=(Map<?,?>)report.get("qualification");
          assertEquals(mode == DeferredLandcover.AdjacencySourceMode.LAZY ? "fid" : "source_id", counters.get("sourceOrder"));
          assertTrue(((Number)counters.get("exactMisses")).longValue()>0);
          if(mode==DeferredLandcover.AdjacencySourceMode.EAGER)eager=counters;
          else {assertEquals(eager.get("sqlCandidates"),counters.get("sqlCandidates"));
            assertTrue(((Number)counters.get("preparedSources")).longValue()<parts.size());
            assertTrue(((Number)counters.get("sourceWkbBytesFetched")).longValue()<((Number)eager.get("sourceWkbBytesFetched")).longValue());}
          assertTrue(((Number)((Map<?,?>)report.get("workers")).get("peakActiveWorkers")).intValue()<=threads);
        }
      }
    }
  }
  @Test void snapshotFallsBackToSourceOrderForOutOfOrderOrRepeatedIds() throws Exception {
    for (var ids : List.of(List.of(19,3,7), List.of(3,7,7))) {
      Path main = temporary.resolve("main-" + ids.getLast() + "-" + ids.getFirst() + ".sqlite");
      Path snapshot = temporary.resolve("snapshot-" + ids.getLast() + "-" + ids.getFirst() + ".sqlite");
      try (var store = new SpatialStore(main)) {
        for (int i = 0; i < ids.size(); i++) {
          var piece = rectangle(i * 500_000, 0, i * 500_000 + 900_000, 20, "wood");
          store.add("landcover_pass1", ids.get(i), Map.of("_key", piece.key, "_cellx", piece.x, "_celly", piece.y), piece.geometry);
        }
        DeferredLandcover.captureAdjacencySnapshot(store, snapshot);
      }
      var original = new ArrayList<String>();
      var recovered = new ArrayList<String>();
      DeferredLandcover.replayAdjacency(main, 1, DeferredLandcover.AdjacencySourceMode.EAGER,
        (id, neighbors) -> original.add(id + ":" + java.util.Arrays.toString(neighbors)));
      var report = DeferredLandcover.replayAdjacency(snapshot, 2, DeferredLandcover.AdjacencySourceMode.LAZY,
        (id, neighbors) -> recovered.add(id + ":" + java.util.Arrays.toString(neighbors)));
      assertEquals(original, recovered);
      assertEquals(ids.stream().sorted().toList(), recovered.stream().map(row -> Integer.parseInt(row.split(":")[0])).toList());
      assertEquals("source_id", ((Map<?,?>) report.get("qualification")).get("sourceOrder"));
    }
  }
  /** args: frozen pass-1 DB, report JSON, eager|lazy, workers. Read-only replay.
   * Or --fixture <fresh owned DB> sparse|dense [1..10000 rows] for bounded skew qualification.
   */
  public static void main(String[] args) throws Exception {
    if(args.length>=3 && args[0].equals("--fixture")) {
      int count=args.length>3?Integer.parseInt(args[3]):4096;
      if(count<1||count>10000)throw new IllegalArgumentException("Fixture size must be 1..10000");
      if(!List.of("sparse","dense").contains(args[2]))throw new IllegalArgumentException("Fixture must be sparse or dense");
      writeFixture(Path.of(args[1]),fixture(args[2].equals("dense"),count));return;
    }
    Path database=Path.of(args[0]);var mode=DeferredLandcover.AdjacencySourceMode.valueOf(args[2].toUpperCase(java.util.Locale.ROOT));
    long cpuBefore=ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
    var edges=MessageDigest.getInstance("SHA-256");long[] edgeCount={0},rows={0};
    // Row IDs and sorted per-row edges make the digest independent of SQLite candidate scan order.
    var report=new LinkedHashMap<String,Object>(DeferredLandcover.replayAdjacency(database,Integer.parseInt(args[3]),mode,(id,neighbors)->{
      java.util.Arrays.sort(neighbors);edges.update(java.nio.ByteBuffer.allocate(8).putInt(id).putInt(neighbors.length).array());
      for(int other:neighbors)edges.update(java.nio.ByteBuffer.allocate(4).putInt(other).array());edgeCount[0]+=neighbors.length;rows[0]++;
    }));
    long cpuNanos=ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos()-cpuBefore;
    report.put("cpuSeconds",cpuNanos/1e9);report.put("cpuNanosPerRow",rows[0]==0?0:cpuNanos/(double)rows[0]);
    report.put("orderedEdgesSha256",HexFormat.of().formatHex(edges.digest()));report.put("edges",edgeCount[0]);report.put("rows",rows[0]);
    report.put("databaseBytes",Files.size(database));Path wal=Path.of(database+"-wal");report.put("walBytes",Files.exists(wal)?Files.size(wal):0);
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[1]).toFile(),report);
  }
}
