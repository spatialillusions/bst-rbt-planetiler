package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.JSON;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.object;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Translates country flags into the public render request. */
final class CountryRenderCommand {
  private static final String SCHEMA = "bst.rbt.render/v1";
  private static final List<String> REQUIRED = List.of("context", "work-directory", "osm-receipt", "bounds",
      "scratch-bytes", "maximum-archive-bytes", "minimum-free-bytes");
  private static final Map<String, String> TEXT_FIELDS = Map.of(
      "context", "context", "work-directory", "workDirectory", "osm-receipt", "osmReceipt", "format", "format",
      "verification-mode","verificationMode", "tag-compatibility","tagCompatibility");
  private static final Map<String, String> INTEGER_FIELDS = Map.of(
      "scratch-bytes", "scratchBytes", "maximum-archive-bytes", "maximumArchiveBytes",
      "minimum-free-bytes", "minimumFreeBytes", "memory-mib", "memoryMiB", "heap-mib", "heapMiB",
      "threads", "threads", "minzoom", "minzoom", "maxzoom", "maxzoom");
  private static final Map<String, String> AUXILIARY_FIELDS = Map.of("region", "region",
      "buildings-manifest", "buildingsManifest");
  private static final String HELP = """
      Usage: render country --context CONTEXT --work-directory WORK --osm-receipt RECEIPT.json
        --bounds WEST,SOUTH,EAST,NORTH --scratch-bytes BYTES --maximum-archive-bytes BYTES --minimum-free-bytes BYTES
      Optional: --format mbtiles|pmtiles --verification-mode routine|deep --layers ID[,ID...] --region NAME --buildings-manifest FILE
        --memory-mib MIB --heap-mib MIB --threads N --minzoom N --maxzoom N
        --tag-compatibility upstream|reference-2026-09 (default: upstream)
        --plan-only prints the resolved build plan. --print-request validates and prints the replayable render request.
      Context, workspace, and receipt paths must be absolute. Use render --request REQUEST.json for additional options.
      """;

  private CountryRenderCommand() {}

  static boolean matches(List<String> arguments) {
    return arguments.size() >= 2 && arguments.get(0).equals("render") && arguments.get(1).equals("country");
  }

  static boolean help(List<String> arguments) {
    if (!arguments.equals(List.of("--help"))) return false;
    System.out.print(HELP);
    return true;
  }

  record Invocation(ObjectNode request, boolean printRequest) {
    boolean inspection() {
      return printRequest || request.path("planOnly").asBoolean();
    }

    void execute() throws Exception {
      if (!inspection()) {
        System.out.println(JSON.writeValueAsString(PublicRender.run(request)));
        return;
      }

      // Inspection runs in the launcher before a build starts. Keep planner logs out of the JSON stream.
      var stdout = System.out;
      ObjectNode output;
      try {
        System.setOut(System.err);
        if (printRequest) {
          PublicRender.plan(request);
          output = request;
        } else {
          output = PublicRender.run(request);
        }
      } finally {
        System.setOut(stdout);
      }
      stdout.println(JSON.writeValueAsString(output));
    }
  }

  static Invocation parse(List<String> arguments) {
    ObjectNode request = object().put("schema", SCHEMA).put("scope", "country");
    Set<String> seen = new HashSet<>();
    for (int index = 0; index < arguments.size(); index++) {
      String argument = arguments.get(index);
      if (!argument.startsWith("--")) throw new IllegalArgumentException("Expected country render option: " + argument);
      int equals = argument.indexOf('=');
      String key = equals < 0 ? argument.substring(2) : argument.substring(2, equals);
      if (!seen.add(key)) throw new IllegalArgumentException("Duplicate country render option --" + key);
      if (key.equals("plan-only") || key.equals("print-request")) {
        if (equals >= 0) throw new IllegalArgumentException("--" + key + " takes no value");
        if (key.equals("plan-only")) request.put("planOnly", true);
        continue;
      }
      if (!TEXT_FIELDS.containsKey(key) && !INTEGER_FIELDS.containsKey(key) && !AUXILIARY_FIELDS.containsKey(key)
          && !key.equals("bounds") && !key.equals("layers")) {
        throw new IllegalArgumentException("Unknown country render option --" + key);
      }
      String value = equals >= 0 ? argument.substring(equals + 1)
          : index + 1 < arguments.size() && !arguments.get(index + 1).startsWith("--") ? arguments.get(++index) : "";
      if (value.isBlank()) throw new IllegalArgumentException("Missing value for --" + key);
      set(request, key, value);
    }
    for (String key : REQUIRED) {
      if (!seen.contains(key)) throw new IllegalArgumentException("Required country render option --" + key);
    }
    if (!request.has("tagCompatibility")) request.put("tagCompatibility", OsmMappings.UPSTREAM_TAGS);
    if (!OsmMappings.supportsTagCompatibility(request.path("tagCompatibility").textValue())) {
      throw new IllegalArgumentException("--tag-compatibility must be upstream or reference-2026-09");
    }
    return new Invocation(request, seen.contains("print-request"));
  }

  private static void set(ObjectNode request, String key, String value) {
    if (TEXT_FIELDS.containsKey(key)) {
      request.put(TEXT_FIELDS.get(key), value);
    } else if (AUXILIARY_FIELDS.containsKey(key)) {
      request.withObject("/auxiliary").put(AUXILIARY_FIELDS.get(key), value);
    } else if (key.equals("layers")) {
      var layers = request.putArray("layers");
      for (String layer : value.split(",", -1)) layers.add(layer.strip());
    } else {
      try {
        if (key.equals("bounds")) {
          var bounds = request.putArray("bounds");
          for (String coordinate : value.split(",", -1)) bounds.add(new BigDecimal(coordinate.strip()));
        } else {
          request.put(INTEGER_FIELDS.get(key), Long.parseLong(value));
        }
      } catch (NumberFormatException failure) {
        throw new IllegalArgumentException("Invalid numeric value for --" + key, failure);
      }
    }
  }
}
