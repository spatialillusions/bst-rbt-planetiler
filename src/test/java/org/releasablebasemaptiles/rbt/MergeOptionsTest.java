package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MergeOptionsTest {
  private static final ObjectMapper JSON=new ObjectMapper();
  @TempDir Path root;
  @Test void selectsBoundedDefaultsAndAllowsPartialRollback() throws Exception {
    var defaults=MergeOwnedArchives.productionOptions(JSON.missingNode());
    assertEquals(8000,defaults.path("transactionRows").intValue());assertEquals(64L<<20,defaults.path("transactionBytes").longValue());assertEquals(64L<<20,defaults.path("compressionQueueBytes").longValue());
    for(int processors:new int[]{1,2,3,4,7,8,64})assertEquals(Integer.highestOneBit(Math.min(8,processors)),MergeOwnedArchives.defaultCompressionWorkers(processors));
    var rollback=MergeOwnedArchives.productionOptions(JSON.readTree("{\"transactionRows\":500,\"compressionWorkers\":1}"));
    assertEquals(500,rollback.path("transactionRows").intValue());assertEquals(1,rollback.path("compressionWorkers").intValue());assertEquals(defaults.path("transactionBytes"),rollback.path("transactionBytes"));
    assertEquals(1,MergeOwnedArchives.productionOptions(JSON.readTree("{\"transactionRows\":1,\"transactionBytes\":1,\"compressionQueueBytes\":1}")).path("transactionRows").intValue());
  }
  @Test void strictTypesBoundsUnknownFieldsAndAmbiguityRejectBeforeCreatingRecovery() throws Exception {
    for(String invalid:List.of("null","[]","true","{\"unknown\":1}","{\"transactionRows\":0}","{\"transactionRows\":2147483648}","{\"transactionRows\":1.0}","{\"transactionRows\":\"8000\"}","{\"transactionBytes\":134217729}","{\"transactionBytes\":null}","{\"compressionWorkers\":3}","{\"compressionWorkers\":true}","{\"compressionQueueBytes\":0}","{\"compressionQueueBytes\":1.1}")) {
      var plan=JSON.createObjectNode().put("ownedRoot",root.toString());plan.set("mergeOptions",JSON.readTree(invalid));
      assertThrows(IOException.class,()->MergeOwnedArchives.merge(plan),invalid);assertFalse(Files.exists(root.resolve("merge-recovery")));
    }
    var ambiguous=JSON.createObjectNode();ambiguous.putObject("mergeOptions");ambiguous.putObject("mergeQualification");
    assertThrows(IOException.class,()->MergeOwnedArchives.materializedPlan(ambiguous));
  }
  @Test void materializesPolicyWithoutMutatingCallerAndPinsExplicitDefaults() throws Exception {
    var original=JSON.createObjectNode();var resolved=MergeOwnedArchives.materializedPlan(original);
    assertFalse(original.has("mergeOptions"));assertEquals(4,resolved.path("mergeOptions").size());
    assertEquals(resolved,MergeOwnedArchives.materializedPlan(resolved));
    assertEquals(SourceAcquisitionSupport.fingerprint(resolved),SourceAcquisitionSupport.fingerprint(MergeOwnedArchives.materializedPlan(resolved)));
    var qualification=JSON.createObjectNode();qualification.putObject("mergeQualification").put("enabled",true).put("transactionRows",500).put("transactionBytes",64L<<20);
    assertFalse(MergeOwnedArchives.materializedPlan(qualification).has("mergeOptions"));
  }
}
