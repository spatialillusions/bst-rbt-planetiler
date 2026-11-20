package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Real child termination at a JDBC commit boundary, with no production hook or sleep. */
public class MergeKilledWriterQualificationTest {
  private static final ObjectMapper JSON=new ObjectMapper();
  @TempDir Path root;

  private static byte[] tile(String layer) {
    byte[] name=layer.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    var bytes=new java.io.ByteArrayOutputStream();
    bytes.write(26);bytes.write(name.length+7);bytes.write(10);bytes.write(name.length);bytes.writeBytes(name);
    bytes.writeBytes(new byte[]{40,(byte)128,32,120,2});return bytes.toByteArray();
  }
  private Path source(String name,String layer,int count) throws Exception {
    Path path=root.resolve(name+".mbtiles");
    try(var db=DriverManager.getConnection("jdbc:sqlite:"+path);var sql=db.createStatement()) {
      sql.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID");
      db.setAutoCommit(false);
      try(var insert=db.prepareStatement("INSERT INTO tiles VALUES(10,?,0,?)")) {
        for(int x=0;x<count;x++){insert.setInt(1,x);insert.setBytes(2,tile(layer));insert.executeUpdate();}
      }
      db.commit();
    }
    return path;
  }
  private ObjectNode request(Path a,Path b,String phase) throws Exception {
    var request=JSON.createObjectNode().put("schema","bst.rbt.owned-layer-merge/v1").put("ownedRoot",root.toString())
      .put("output",root.resolve(phase+".mbtiles").toString()).put("report",root.resolve(phase+".json").toString())
      .put("maximumOutputBytes",16*1024*1024).put("verificationMode","deep");
    var sources=request.putArray("sources");
    sources.addObject().put("archive",a.toString()).put("expectedTiles",1001).putArray("layers").add("alpha");
    sources.addObject().put("archive",b.toString()).put("expectedTiles",1).putArray("layers").add("beta");
    request.putObject("metadata").put("format","pbf");
    request.set("mergeOptions",MergeOwnedArchives.productionOptions(JSON.createObjectNode().put("transactionRows",500).put("compressionWorkers",1)));return request;
  }
  @Test void forceKilledBeforeAndAfterCommitRetriesFromImmutableInputsExactlyOnce() throws Exception {
    Path a=source("a","alpha",1001),b=source("b","beta",1);
    String originalA=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(a);
    String originalB=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(b);
    for(String phase:List.of("before","after")) {
      var request=request(a,b,phase);Path requestFile=root.resolve(phase+"-request.json");JSON.writeValue(requestFile.toFile(),request);
      Path recovery=root.resolve("merge-recovery").resolve(SourceAcquisitionSupport.fingerprint(MergeOwnedArchives.materializedPlan(request)));
      Path staged=recovery.resolve("output.mbtiles"),marker=root.resolve(phase+"-latch.json");
      Path childLog=root.resolve(phase+"-child.log");
      String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
      var process=new ProcessBuilder(java,"-Xmx256m","-XX:ActiveProcessorCount=2","--enable-native-access=ALL-UNNAMED",
        "-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
        MergeKilledWriterQualificationTest.class.getName(),requestFile.toString(),staged.toString(),phase,marker.toString())
        .redirectErrorStream(true).redirectOutput(childLog.toFile()).start();
      try {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
        while(!Files.exists(marker)&&process.isAlive()&&System.nanoTime()<deadline)Thread.sleep(10);
        assertTrue(Files.exists(marker),()->"Missing child commit latch (alive="+process.isAlive()+"): "+readLog(childLog));
        assertTrue(process.isAlive(),"Child must be stopped inside its real JDBC commit boundary");
        long committed;
        try(var db=DriverManager.getConnection("jdbc:sqlite:"+staged.toAbsolutePath().toUri()+"?mode=ro");var sql=db.createStatement();var rows=sql.executeQuery("SELECT count(*) FROM tiles")) {
          assertTrue(rows.next());committed=rows.getLong(1);
        }
        assertEquals(phase.equals("before")?0:500,committed);
        assertEquals(500,JSON.readTree(marker.toFile()).path("transactionRowsVisibleToWriter").asInt());
        process.destroyForcibly();assertTrue(process.waitFor(30,TimeUnit.SECONDS));
        assertFalse(Files.exists(Path.of(request.path("output").asText())));
        assertFalse(Files.exists(recovery.resolve("pending.json")));
        var proof=JSON.createObjectNode().put("phase",phase).put("childPid",process.pid()).put("childExit",process.exitValue())
          .put("observedCommittedRows",committed).put("partialDatabaseBytes",Files.size(staged))
          .put("rollbackJournalPresent",Files.exists(Path.of(staged+"-journal")));
        // Preserve compact failed-attempt evidence before retry retires the owned partial DB.
        JSON.writeValue(root.resolve(phase+"-killed-proof.json").toFile(),proof);
        String evidence=System.getProperty("rbt.merge_killed_writer_evidence");
        if(evidence!=null){Path directory=Path.of(evidence).resolve(root.getFileName());Files.createDirectories(directory);
          JSON.writeValue(directory.resolve(phase+"-killed-proof.json").toFile(),proof);
          Files.copy(childLog,directory.resolve(phase+"-child.log"));}
        var result=MergeOwnedArchives.merge(request);assertEquals("pass",result.get("status"));assertEquals(1001L,result.get("tiles"));
        assertTrue(Files.readString(recovery.resolve("retired.jsonl")).contains("closed incomplete merge attempt"));
        String accepted=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(Path.of(request.path("output").asText()));
        assertEquals("pass",MergeOwnedArchives.merge(request).get("status"));
        assertEquals(accepted,org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(Path.of(request.path("output").asText())));
        var renamed=request.deepCopy().put("output",root.resolve(phase+"-foreign-name.mbtiles").toString());
        assertThrows(java.io.IOException.class,()->MergeOwnedArchives.merge(renamed));
        assertFalse(Files.exists(Path.of(renamed.path("output").asText())));
        assertEquals(originalA,org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(a));
        assertEquals(originalB,org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(b));
      } finally {if(process.isAlive()){process.destroyForcibly();process.waitFor(30,TimeUnit.SECONDS);}}
    }
    // A changed identity is rejected before any accepted publication can be reused.
    Files.write(a,new byte[]{1},java.nio.file.StandardOpenOption.APPEND);
    assertThrows(java.io.IOException.class,()->MergeOwnedArchives.merge(request(a,b,"after")));
  }
  private static String readLog(Path path) {try{return Files.readString(path);}catch(Exception error){return error.toString();}}

  /** Child-only JDBC shim gates exactly the first real staging commit on parent-held stdin. */
  public static void main(String[] args) throws Exception {
    Driver delegate=new org.sqlite.JDBC();
    var drivers=new ArrayList<Driver>();DriverManager.getDrivers().asIterator().forEachRemaining(drivers::add);
    for(var driver:drivers)if(driver.acceptsURL("jdbc:sqlite::memory:"))DriverManager.deregisterDriver(driver);
    Path target=Path.of(args[1]);String phase=args[2];Path marker=Path.of(args[3]);
    DriverManager.registerDriver(new Driver() {
      public Connection connect(String url,Properties properties) throws java.sql.SQLException {
        Connection connection=delegate.connect(url,properties);
        if(connection==null||url.contains("?")||!url.startsWith("jdbc:sqlite:"))return connection;
        try {if(!Path.of(url.substring("jdbc:sqlite:".length())).toRealPath().equals(target.toRealPath()))return connection;}
        catch(java.io.IOException error){throw new java.sql.SQLException("Qualification staging-path lookup failed",error);}
        boolean[] first={true};
        return (Connection)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Connection.class},(proxy,method,arguments)->{
          try {
            if(method.getName().equals("commit")&&first[0]) {
              first[0]=false;
              if(phase.equals("after"))connection.commit();
              long rows;try(var sql=connection.createStatement();var values=sql.executeQuery("SELECT count(*) FROM tiles")){values.next();rows=values.getLong(1);}
              Path pendingMarker=marker.resolveSibling(marker.getFileName()+".pending");
              JSON.writeValue(pendingMarker.toFile(),Map.of("phase",phase,"transactionRowsVisibleToWriter",rows));
              Files.move(pendingMarker,marker,java.nio.file.StandardCopyOption.ATOMIC_MOVE);
              if(System.in.read()<0)throw new java.io.IOException("Parent closed qualification latch");
              if(phase.equals("after"))return null;
            }
            return method.invoke(connection,arguments);
          } catch(InvocationTargetException error){throw error.getCause();}
        });
      }
      public boolean acceptsURL(String url)throws java.sql.SQLException{return delegate.acceptsURL(url);}
      public DriverPropertyInfo[] getPropertyInfo(String url,Properties properties)throws java.sql.SQLException{return delegate.getPropertyInfo(url,properties);}
      public int getMajorVersion(){return delegate.getMajorVersion();}public int getMinorVersion(){return delegate.getMinorVersion();}
      public boolean jdbcCompliant(){return delegate.jdbcCompliant();}public Logger getParentLogger(){return Logger.getGlobal();}
    });
    MergeOwnedArchives.merge(JSON.readTree(Path.of(args[0]).toFile()));
  }
}
