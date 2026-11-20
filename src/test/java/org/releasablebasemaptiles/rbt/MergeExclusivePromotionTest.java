package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MergeExclusivePromotionTest {
  @TempDir Path root;

  @Test void foreignFileWinningClaimSurvivesAndOwnedStagingCanBeRetried() throws Exception {
    for(String extension:List.of("mbtiles","pmtiles")){
      Path staged=Files.writeString(root.resolve("staged."+extension),"owned");
      Path destination=root.resolve("output."+extension);
      var identity=new ObjectMapper().valueToTree(SourceAcquisitionSupport.identity(staged));
      var ready=new CountDownLatch(1);var claimed=new CountDownLatch(1);
      try(var pool=Executors.newSingleThreadExecutor()){
        var foreign=pool.submit(()->{
          if(!ready.await(5,TimeUnit.SECONDS))throw new IOException("Claim fixture timed out");
          Files.writeString(destination,"foreign",StandardOpenOption.CREATE_NEW);
          claimed.countDown();return null;
        });
        var failure=assertThrows(IOException.class,()->MergeOwnedArchives.promote(staged,destination,identity,()->{
          ready.countDown();if(!claimed.await(5,TimeUnit.SECONDS))throw new IOException("Foreign writer timed out");
        }));
        foreign.get(5,TimeUnit.SECONDS);
        assertTrue(failure.getMessage().contains("identity differs"));
        assertEquals("foreign",Files.readString(destination));assertEquals("owned",Files.readString(staged));
        Files.delete(destination);
        MergeOwnedArchives.promote(staged,destination,identity,()->{});
        assertEquals("owned",Files.readString(destination));assertFalse(Files.exists(staged));
      }
    }
  }

  @Test void retryRetiresOnlyKnownStagingAliasAfterInterruptedClaim() throws Exception {
    for(String extension:List.of("mbtiles","pmtiles")){
      Path staging=Files.writeString(root.resolve("attempt."+extension),"durable");
      Path output=root.resolve("accepted."+extension);
      var identity=new ObjectMapper().valueToTree(SourceAcquisitionSupport.identity(staging));
      Files.createLink(output,staging); // crashed after exclusive claim, before staging was unlinked
      MergeOwnedArchives.promote(staging,output,identity,()->fail("Retry must reuse the existing claim"));
      assertFalse(Files.exists(staging));assertEquals("durable",Files.readString(output));
      MergeOwnedArchives.promote(staging,output,identity,()->fail("Completed promotion must be idempotent"));

      Files.writeString(staging,"foreign stage");
      assertThrows(IOException.class,()->MergeOwnedArchives.promote(staging,output,identity,()->{}));
      assertEquals("foreign stage",Files.readString(staging));assertEquals("durable",Files.readString(output));
    }
  }
}
