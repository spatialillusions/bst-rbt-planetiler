package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanProducerRunTest {
  @TempDir Path root;

  @Test void exportsExplicitJavaLeavesAndRejectsLegacyProcesses() throws Exception {
    Path recipeFile = root.resolve("recipe.json");
    var recipe = object().put("processing_backend", "java")
      .put("physical_generated_root", root.resolve("generated").toString());
    recipe.putObject("limits").put("memory_mib", 4096);
    var step = recipe.putArray("steps").addObject().put("id", "rbt-context-bind");
    var argv = step.putArray("argv");
    for (String value : List.of("java.exe", "-Xmx1g", "-XX:ActiveProcessorCount=2", "-cp", "profile.jar;sdk.jar",
        "org.releasablebasemaptiles.rbt.RegionalRbtControl", "context", "--context", "{planetiler_context}")) argv.add(value);
    publish(recipeFile, recipe);
    var request = object().put("recipe", recipeFile.toString()).put("work", root.resolve("run").toString());
    var bindings = request.putObject("bindings");
    bindings.put("planetiler_context", root.resolve("context").toString()).put("run_dir", root.resolve("publication").toString());
    var plan = PlanProducerRun.create(request);
    var exported = plan.path("steps").get(0);
    assertEquals("control", exported.path("command").asText());
    assertEquals(1024, exported.path("heapMiB").asInt());
    assertEquals(2, exported.path("threads").asInt());
    assertEquals(root.resolve("context").toString(), exported.path("arguments").get(2).asText());
    assertTrue(exported.path("outputs").get(0).asText().endsWith("namespace-binding.json"));
    argv.removeAll().add("python.exe").add("legacy.py");
    checkpoint(recipeFile, recipe);
    assertThrows(Exception.class, () -> PlanProducerRun.create(request));
  }
}
