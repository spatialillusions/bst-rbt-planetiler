package org.releasablebasemaptiles.rbt;

import java.lang.reflect.InvocationTargetException;
import java.util.*;

/** Public producer command surface. Runtime commands execute entirely through Java. */
public final class RbtCli {
  private RbtCli() {}
  private static final Map<String,String> COMMANDS = Map.ofEntries(
    Map.entry("build", RbtMain.class.getName()),
    Map.entry("acquire", "org.releasablebasemaptiles.rbt.acquisition.AcquireSources"),
    Map.entry("import-osm", ImportOsmSource.class.getName()),
    Map.entry("extract-osm", ExtractOsmSource.class.getName()),
    Map.entry("prepare-nga", PrepareNgaSnapshot.class.getName()),
    Map.entry("prepare-admin", PrepareAdmin.class.getName()),
    Map.entry("prepare-hydrographic", PrepareHydrographic.class.getName()),
    Map.entry("prepare-landcover", PrepareOvertureLandcover.class.getName()),
    Map.entry("import-overture-landcover", ImportOvertureLandcover.class.getName()),
    Map.entry("prepare-building-inputs", PrepareOvertureInputs.class.getName()),
    Map.entry("import-overture-buildings", ImportOvertureBuildings.class.getName()),
    Map.entry("prepare-matched", PrepareMatchedInputs.class.getName()),
    Map.entry("bind-regional-landcover", BindRegionalLandcover.class.getName()),
    Map.entry("prepare-readers", PrepareSourceReaders.class.getName()),
    Map.entry("prepare-dam-targets", PrepareDamTargets.class.getName()),
    Map.entry("prepare-places", PreparePlaceIndex.class.getName()),
    Map.entry("prepare-dams", PrepareDamContext.class.getName()),
    Map.entry("prepare-auxiliary", PrepareAbtAuxiliary.class.getName()),
    Map.entry("encode-gebco", GebcoBathymetryMain.class.getName()),
    Map.entry("prepare-sources", "org.releasablebasemaptiles.rbt.PrepareRawSources"),
    Map.entry("prepare-adapters", "org.releasablebasemaptiles.rbt.PrepareVectorAdapters"),
    Map.entry("merge", MergeOwnedArchives.class.getName()),
    Map.entry("doctor", CheckRuntime.class.getName()),
    Map.entry("verify", ValidateArchive.class.getName()),
    Map.entry("plan", PlanProducerRun.class.getName()),
    Map.entry("render", PublicRender.class.getName()),
    Map.entry("control", "org.releasablebasemaptiles.rbt.RegionalRbtControl"),
    Map.entry("run", ProducerRun.class.getName()));

  static void requireLeafCommand(String command) throws ReflectiveOperationException {
    String entrypoint = COMMANDS.get(command);
    if (entrypoint == null || Set.of("run", "render").contains(command)) {
      throw new IllegalArgumentException("Unknown leaf producer command: " + command);
    }
    Class.forName(entrypoint, false, RbtCli.class.getClassLoader()).getMethod("main", String[].class);
  }

  public static void main(String[] arguments) throws Exception {
    if(DistributionRuntime.bootstrap(arguments))return;
    if (arguments.length == 0 || Set.of("--help", "help").contains(arguments[0])) {
      System.out.println("Planetiler RBT producer\nUsage: java -jar planetiler-rbt.jar COMMAND [OPTIONS]\nCommands: " +
        "init, " + String.join(", ", new TreeSet<>(COMMANDS.keySet())) +
        "\nrender --request REQUEST.json plans or builds a country or planet archive." +
        "\nrender country --help shows the country render options." +
        "\nrun --request PLAN.json executes a fresh or resumable Java-only producer plan." +
        "\nAcquisition requires explicit download permission and supports source maxAgeSeconds overrides.");
      return;
    }
    var command = List.of(arguments);
    if (CountryRenderCommand.matches(command)) {
      var options = command.subList(2, command.size());
      if (!CountryRenderCommand.help(options)) CountryRenderCommand.parse(options).execute();
      return;
    }
    boolean legacyBuild = arguments[0].startsWith("--");
    if (arguments[0].equals("prepare-dams")) {
      PrepareDamContext.run(Arrays.copyOfRange(arguments, 1, arguments.length), OsmMappings.UPSTREAM_TAGS);
      return;
    }
    String entrypoint = COMMANDS.get(legacyBuild ? "build" : arguments[0]);
    if (entrypoint == null) throw new IllegalArgumentException("Unknown producer command: " + arguments[0]);
    try { Class.forName(entrypoint).getMethod("main", String[].class).invoke(null, (Object) (legacyBuild ? arguments : Arrays.copyOfRange(arguments, 1, arguments.length))); }
    catch (InvocationTargetException failure) {
      if (failure.getCause() instanceof Error fatal) throw fatal;
      if (failure.getCause() instanceof Exception error) throw error;
      throw failure;
    }
  }
}
