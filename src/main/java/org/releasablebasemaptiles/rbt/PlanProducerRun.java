package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.*;

/** Exports the maintained family recipe into the persistent standalone Java runner. */
public final class PlanProducerRun {
  private PlanProducerRun() {}
  private static final String PACKAGE = "org.releasablebasemaptiles.rbt.";
  private static final Map<String, String> COMMANDS = Map.of(
    "RegionalRbtControl", "control", "RbtMain", "build",
    "ValidateArchive", "verify", "MergeOwnedArchives", "merge");

  public static void main(String[] arguments) throws Exception {
    require(arguments.length == 2 && arguments[0].equals("--request"),
      "Usage: plan --request EXPORT.json");
    JsonNode request = read(Path.of(arguments[1]));
    publish(Path.of(text(request, "output")), create(request));
  }

  static ObjectNode create(JsonNode request) throws Exception {
    JsonNode recipe = read(Path.of(text(request, "recipe")));
    require(recipe.path("processing_backend").asText().equals("java"),
      "Java family recipe required for standalone execution");
    JsonNode bindings = request.path("bindings");
    String context = text(bindings, "planetiler_context");
    String root = Path.of(text(recipe, "physical_generated_root"), "rbt").toString();
    String publication = Path.of(text(bindings, "run_dir"), "rbt").toString();
    Path controller=GeneratedPaths.canonical(Path.of(text(request,"work")));
    Path generated=GeneratedPaths.canonical(Path.of(root).getParent());
    Path namespace=GeneratedPaths.canonical(Path.of(context,"test-output"));
    Path destination=GeneratedPaths.canonical(Path.of(publication));
    for(Path owned:List.of(namespace,generated,destination))
      require(!controller.startsWith(owned)&&!owned.startsWith(controller),
        "Producer controller work must be separate from generated and publication namespaces");
    if(request.has("output")){
      Path planOutput=GeneratedPaths.canonical(Path.of(text(request,"output")));
      for(Path owned:List.of(namespace,generated,destination))
        require(!planOutput.startsWith(owned),"Exported plan cannot populate a generated or publication namespace");
    }
    ObjectNode plan = object().put("schema", "bst.java-producer-run/v1")
      .put("context", context).put("work", text(request, "work"))
      .put("memoryMiB", recipe.path("limits").path("memory_mib").asLong());
    var steps = plan.putArray("steps");
    var commonInputs = new LinkedHashSet<String>();
    commonInputs.add(text(request, "recipe"));
    for (JsonNode pin : recipe.path("pins")) commonInputs.add(text(pin, "path"));
    for (String name : List.of("planet_pbf", "regional_pbf", "overture_manifest", "overture_catalog")) {
      if (bindings.hasNonNull(name)) commonInputs.add(text(bindings, name));
    }
    String mergedArchive="output."+MergeOwnedArchives.archiveFormat(recipe.path("archive_format"));
    var fileDigests=new HashMap<Path,String>();
    String previous = null;
    for (JsonNode source : recipe.path("steps")) {
      var argv = new ArrayList<String>();
      for (JsonNode argument : source.path("argv")) argv.add(expand(argument.asText(), bindings));
      int main = -1;
      String command = null;
      for (int index = 1; index < argv.size(); index++) {
        String value = argv.get(index);
        if (value.startsWith(PACKAGE) && COMMANDS.containsKey(value.substring(PACKAGE.length()))) {
          main = index;
          command = COMMANDS.get(value.substring(PACKAGE.length()));
          break;
        }
      }
      require(main > 0, "Recipe contains a non-Java producer command");
      String id = text(source, "id");
      var step = steps.addObject().put("id", id).put("command", command)
        .put("heapMiB", 2048).put("threads", 4);
      var options = step.putArray("jvmArguments");
      for (int index = 1; index < main; index++) {
        String option = argv.get(index);
        if (option.equals("-cp")) {
          require(index+1<main,"Missing recipe classpath");
          verifyClasspath(argv.get(++index),Path.of(context),fileDigests);
          continue;
        }
        if (option.startsWith("-Xmx")) {
          String size = option.substring(4).toLowerCase(Locale.ROOT);
          long multiplier = size.endsWith("g") ? 1024 : 1;
          require(size.endsWith("g") || size.endsWith("m"), "Explicit MiB/GiB heap required");
          step.put("heapMiB", Math.multiplyExact(Long.parseLong(size.substring(0, size.length() - 1)), multiplier));
        } else if (option.startsWith("-XX:ActiveProcessorCount=")) {
          step.put("threads", Integer.parseInt(option.substring(option.indexOf('=') + 1)));
        } else {
          require(option.startsWith("-D") || option.startsWith("-XX:") ||
            option.startsWith("-Xlog:") || option.startsWith("--enable-native-access=") ||
            option.startsWith("--sun-misc-unsafe-memory-access="), "Unsupported producer JVM option");
          options.add(option);
        }
      }
      var arguments = step.putArray("arguments");
      for (int index = main + 1; index < argv.size(); index++) arguments.add(argv.get(index));
      var inputs = step.putArray("inputs");
      commonInputs.forEach(inputs::add);
      if (previous != null) inputs.add(previous);
      var outputs = step.putArray("outputs");
      if (id.equals("rbt-context-bind")) {
        previous = Path.of(text(recipe, "physical_generated_root"), "namespace-binding.json").toString();
      } else if (id.equals("rbt-source-bind")) {
        previous = Path.of(root, "source-bindings.json").toString();
        outputs.add(Path.of(root, "prepared-input-inventory.json").toString());
      } else if (id.equals("rbt-prepare-merge")) {
        previous = Path.of(root, "merge-plan.json").toString();
      } else if (id.equals("rbt-merge")) {
        previous = Path.of(root, "merge-report.json").toString();
        outputs.add(Path.of(root, mergedArchive).toString());
      } else if (id.equals("rbt-finish")) {
        previous = Path.of(root, "result.json").toString();
      } else if (id.equals("rbt-publish")) {
        previous = Path.of(publication, "result.json").toString();
        outputs.add(Path.of(publication, mergedArchive).toString());
      } else if (id.endsWith("-generate")) {
        String family = id.substring(4, id.length() - "-generate".length());
        previous = Path.of(root, family, "output.mbtiles.build.json").toString();
        outputs.add(Path.of(root, family, "output.mbtiles").toString());
      } else if (id.endsWith("-audit")) {
        String family = id.substring(4, id.length() - "-audit".length());
        previous = Path.of(root, family, "result.json").toString();
      } else if (id.endsWith("-qa")) {
        require(main + 2 < argv.size(), "Validation output required");
        previous = argv.get(main + 2);
      } else throw new IllegalArgumentException("Unknown producer step " + id);
      outputs.add(previous);
    }
    require(!steps.isEmpty(), "Producer steps required");
    return plan;
  }

  private static void verifyClasspath(String classpath,Path context,Map<Path,String> digests) throws Exception {
    String profile=System.getProperty("rbt.profile.path");
    if(profile==null)return; // A development classpath does not represent a standalone distribution.
    Path actualProfile=Path.of(profile).toRealPath();
    Path actualSdk=Path.of(com.onthegomap.planetiler.Planetiler.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    String[] selected=classpath.split(";",-1);
    require(selected.length>=2&&!selected[0].isBlank()&&!selected[1].isBlank(),"Recipe needs a frozen profile and SDK classpath");
    verifyArtifact(context.resolve(selected[0]).toRealPath(),actualProfile,digests);
    verifyArtifact(context.resolve(selected[1]).toRealPath(),actualSdk,digests);
  }

  private static void verifyArtifact(Path recipe,Path loaded,Map<Path,String> digests) throws Exception {
    require(java.nio.file.Files.isRegularFile(recipe)&&java.nio.file.Files.isRegularFile(loaded),
      "Frozen producer artifact required for standalone export");
    if(java.nio.file.Files.isSameFile(recipe,loaded))return;
    for(Path artifact:List.of(recipe,loaded))if(!digests.containsKey(artifact))digests.put(artifact,sha(artifact));
    require(digests.get(recipe).equals(digests.get(loaded)),
      "Recipe artifact differs from the running standalone distribution: "+recipe);
  }

  private static String expand(String value, JsonNode bindings) throws Exception {
    var fields = bindings.fields();
    while (fields.hasNext()) {
      var field = fields.next();
      value = value.replace("{" + field.getKey() + "}", field.getValue().asText());
    }
    require(!value.contains("{") && !value.contains("}"), "Unresolved producer binding");
    return value;
  }
}
