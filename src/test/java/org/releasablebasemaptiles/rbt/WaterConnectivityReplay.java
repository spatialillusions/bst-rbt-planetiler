package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import org.releasablebasemaptiles.rbt.geometry.IntComponents;
import org.releasablebasemaptiles.rbt.geometry.ParallelWaterConnectivity;

/** Read-only country graph replay against roots retained by the original core build. */
public final class WaterConnectivityReplay {
  public static void main(String[] args) throws Exception {
    var database = Path.of(args[0]); int workers = Integer.parseInt(args[2]);
    long started = System.nanoTime();
    long cpuBefore = ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
    try (var connection = DriverManager.getConnection("jdbc:sqlite:"+database.toAbsolutePath().toUri()+"?mode=ro")) {
      int records;
      try (var sql=connection.createStatement(); var rows=sql.executeQuery("SELECT count(*) FROM water_component_ids")) { records=rows.getInt(1); }
      var components = new IntComponents(records); for(int i=1;i<=records;i++)components.add(i);
      var diagnostics = ParallelWaterConnectivity.compute(database,records,components,workers);
      var digest = MessageDigest.getInstance("SHA-256"); long mismatches=0;
      try (var sql=connection.createStatement(); var rows=sql.executeQuery("SELECT d.cid,coalesce(c.cluster,d.cid) FROM water_component_ids d LEFT JOIN water_clusters c USING(fid) ORDER BY d.cid")) {
        while (rows.next()) {
          int root=components.root(rows.getInt(1));
          if(root!=rows.getInt(2))mismatches++;
          digest.update(java.nio.ByteBuffer.allocate(4).putInt(root).array());
        }
      }
      var report = new LinkedHashMap<String,Object>();
      report.put("records",records); report.put("workers",workers); report.put("mismatchesWithOriginalRoots",mismatches);
      report.put("orderedRootsSha256",HexFormat.of().formatHex(digest.digest())); report.put("connectivity",diagnostics);
      report.put("elapsedSeconds",(System.nanoTime()-started)/1e9);
      report.put("cpuSeconds",(ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos()-cpuBefore)/1e9);
      new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[1]).toFile(),report);
      if(mismatches!=0)throw new IllegalStateException("Parallel graph differs from retained original roots: "+mismatches);
    }
  }
}
