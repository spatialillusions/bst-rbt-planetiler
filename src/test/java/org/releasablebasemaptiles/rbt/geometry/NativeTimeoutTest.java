package org.releasablebasemaptiles.rbt.geometry;
import org.junit.jupiter.api.*;import static org.junit.jupiter.api.Assertions.*;
class NativeTimeoutTest {
 @AfterEach void reset(){System.clearProperty("rbt.geometry_native_timeout_seconds");}
 @Test void productionDefaultAllowsOneDay(){System.clearProperty("rbt.geometry_native_timeout_seconds");assertEquals(86400,NativeLandcoverUnion.configuredRequestTimeoutSeconds());}
 @Test void measuredLargeCallCanUse600Seconds(){System.setProperty("rbt.geometry_native_timeout_seconds","600");assertEquals(600,NativeLandcoverUnion.configuredRequestTimeoutSeconds());}
 @Test void invalidOrUnboundedTimeoutRejects(){for(String s:new String[]{"0","-1","604801","not-a-number"}){System.setProperty("rbt.geometry_native_timeout_seconds",s);assertThrows(IllegalArgumentException.class,NativeLandcoverUnion::configuredRequestTimeoutSeconds);}}
}
