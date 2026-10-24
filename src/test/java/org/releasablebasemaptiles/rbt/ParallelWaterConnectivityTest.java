package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.IntComponents;
import org.releasablebasemaptiles.rbt.geometry.ParallelWaterConnectivity;
import org.releasablebasemaptiles.rbt.geometry.SpatialStore;

class ParallelWaterConnectivityTest {
  @TempDir Path temporary;
  @Test void minimumIdRootsAndSizesAreIndependentOfCompletionOrder() {
    var edges = new java.util.ArrayList<int[]>();
    for(int i=2;i<=100;i++) edges.add(new int[]{i-1,i});
    var random = new java.util.Random(512);
    for(int repeat=0;repeat<20;repeat++) {
      java.util.Collections.shuffle(edges,random);
      var components = new IntComponents(101); for(int i=1;i<=101;i++)components.add(i);
      for(var edge:edges)components.union(edge[0],edge[1]);
      for(int i=1;i<=100;i++) { assertEquals(1,components.root(i)); assertEquals(100,components.size(i)); }
      assertEquals(101,components.root(101)); assertEquals(1,components.size(101));
    }
  }
  @Test void reconcilesCrossBatchChainsAndFailsClosedOnPairOverflow() throws Exception {
    try (var store = new SpatialStore(temporary.resolve("input.sqlite"))) {
      var reader = new WKTReader();
      for (int i=0;i<6;i++) store.add("water",i,Map.of(),reader.read("POLYGON(("+i+" 0,"+(i+1)+" 0,"+(i+1)+" 1,"+i+" 1,"+i+" 0))"));
      try (var sql = store.connection().createStatement()) {
        sql.execute("CREATE TABLE water_component_ids(fid INTEGER PRIMARY KEY,cid INTEGER UNIQUE)");
        sql.execute("INSERT INTO water_component_ids SELECT fid,row_number() OVER(ORDER BY fid) FROM features");
      }
      store.flush();
      for (int threads : new int[]{1,4,8}) {
        var components = new IntComponents(6); for(int i=1;i<=6;i++)components.add(i);
        var result = ParallelWaterConnectivity.compute(store.path,6,components,threads,2,10);
        assertEquals(5L,result.get("adjacencyPairs"));
        for(int i=1;i<=6;i++) { assertEquals(1,components.root(i)); assertEquals(6,components.size(i)); }
      }
      var components = new IntComponents(6); for(int i=1;i<=6;i++)components.add(i);
      assertThrows(java.util.concurrent.ExecutionException.class,
        () -> ParallelWaterConnectivity.compute(store.path,6,components,4,6,1));
    }
  }
  @Test void missingSourceIsNotCreatedByReadOnlyWorkers() {
    var missing = temporary.resolve("missing.sqlite");
    var components = new IntComponents(1); components.add(1);
    assertThrows(Exception.class, () -> ParallelWaterConnectivity.compute(missing,1,components,4));
    assertFalse(Files.exists(missing));
  }
}
