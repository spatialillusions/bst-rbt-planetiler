package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.config.Arguments;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class JtsGraphKeysTest {
  private static final String PROPERTY = "rbt.experimental_normalized_graph_keys";
  private String previous;
  @BeforeEach void saveProperty() { previous=System.getProperty(PROPERTY); }
  @AfterEach void restoreProperty() {
    if(previous==null)System.clearProperty(PROPERTY);else System.setProperty(PROPERTY,previous);
  }

  @Test void omittedAndExplicitLegacyOverrideExternalExperimentalProperty() {
    for(var arguments:java.util.List.of(Arguments.of(Map.of()),Arguments.of(Map.of("jts_graph_keys","legacy")))) {
      System.setProperty(PROPERTY,"true");
      assertEquals("legacy",JtsGraphKeys.configure(arguments));
      assertEquals("false",System.getProperty(PROPERTY));
    }
  }

  @Test void uniformIsExplicitAndUnknownModeIsRejected() {
    System.setProperty(PROPERTY,"false");
    assertEquals("uniform",JtsGraphKeys.configure(Arguments.fromArgs("--jts-graph-keys=uniform")));
    assertEquals("true",System.getProperty(PROPERTY));
    assertThrows(IllegalArgumentException.class,()->JtsGraphKeys.configure(Arguments.of(Map.of("jts_graph_keys","typo"))));
  }

  @Test void legacyContextIdentityIsPreservedAndUniformIsVersioned() {
    var old=Map.of("version","dam-target-envelopes-v1","sourceSha256","source","profileSha256","profile");
    assertEquals(old,JtsGraphKeys.contextIdentity(old,"legacy"));
    var uniform=JtsGraphKeys.contextIdentity(old,"uniform");
    assertEquals("dam-target-envelopes-v2",uniform.get("version"));
    assertEquals("uniform",uniform.get("jtsGraphKeys"));
    assertEquals(old.get("sourceSha256"),uniform.get("sourceSha256"));
    assertNotEquals(old,uniform);
    assertThrows(IllegalArgumentException.class,()->JtsGraphKeys.contextIdentity(old,"typo"));
  }
}
