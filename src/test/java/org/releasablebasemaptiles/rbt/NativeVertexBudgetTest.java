package org.releasablebasemaptiles.rbt;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.config.Arguments;
import java.util.Map;
class NativeVertexBudgetTest {
 @Test void defaultRemainsTwoMillion(){assertEquals(2_000_000,RbtMain.nativeVertexBudget(Arguments.of(Map.of())));}
 @Test void explicitNativeLimitIsIndependentOfUnionBudget(){assertEquals(2_000_000,RbtMain.nativeVertexBudget(Arguments.of(Map.of("max_cluster_vertices","4000000","geometry_native_max_vertices","2000000"))));}
 @Test void legacyRecipeWithoutOverrideRetainsItsDeclaredNativeLimit(){assertEquals(4_000_000,RbtMain.nativeVertexBudget(Arguments.of(Map.of("max_cluster_vertices","4000000"))));}
}
