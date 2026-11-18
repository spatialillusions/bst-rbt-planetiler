package org.releasablebasemaptiles.rbt;

import java.lang.reflect.InvocationTargetException;
import java.util.*;

/** Public producer command surface. Runtime commands execute entirely through Java. */
public final class RbtCli {
  private RbtCli() {}
  private static final Map<String,String> COMMANDS = Map.ofEntries(
    Map.entry("build", RbtMain.class.getName()),
    Map.entry("acquire", "org.releasablebasemaptiles.rbt.acquisition.AcquireSources"),
    Map.entry("prepare-nga", PrepareNgaSnapshot.class.getName()),
    Map.entry("prepare-admin", PrepareAdmin.class.getName()),
    Map.entry("prepare-hydrographic", PrepareHydrographic.class.getName()),
    Map.entry("prepare-landcover", PrepareOvertureLandcover.class.getName()),
    Map.entry("prepare-building-inputs", PrepareOvertureInputs.class.getName()),
    Map.entry("prepare-matched", PrepareMatchedInputs.class.getName()),
    Map.entry("bind-regional-landcover", BindRegionalLandcover.class.getName()),
    Map.entry("prepare-readers", PrepareSourceReaders.class.getName()),
    Map.entry("prepare-dam-targets", PrepareDamTargets.class.getName()),
    Map.entry("prepare-places", PreparePlaceIndex.class.getName()),
    Map.entry("prepare-dams", PrepareDamContext.class.getName()),
    Map.entry("prepare-auxiliary", PrepareAbtAuxiliary.class.getName()),
    Map.entry("prepare-sources", "org.releasablebasemaptiles.rbt.PrepareRawSources"),
    Map.entry("prepare-adapters", "org.releasablebasemaptiles.rbt.PrepareVectorAdapters"),
    Map.entry("merge", MergeOwnedArchives.class.getName()),
    Map.entry("doctor", CheckRuntime.class.getName()),
    Map.entry("verify", ValidateArchive.class.getName()),
    Map.entry("plan", PlanProducerRun.class.getName()),
    Map.entry("control", "org.releasablebasemaptiles.rbt.RegionalRbtControl"),
    Map.entry("run", ProducerRun.class.getName()));

  static void requireLeafCommand(String command) throws ReflectiveOperationException {
    String entrypoint = COMMANDS.get(command);
    if (entrypoint == null || command.equals("run")) throw new IllegalArgumentException("Unknown leaf producer command: " + command);
    Class.forName(entrypoint, false, RbtCli.class.getClassLoader()).getMethod("main", String[].class);
  }

  public static void main(String[] arguments) throws Exception {
    if(DistributionRuntime.bootstrap(arguments))return;
    if (arguments.length == 0 || Set.of("--help", "help").contains(arguments[0])) {
      System.out.println("Planetiler RBT producer\nUsage: java -jar planetiler-rbt.jar COMMAND [OPTIONS]\nCommands: " +
        "init, " + String.join(", ", new TreeSet<>(COMMANDS.keySet())) +
        "\nrun --request PLAN.json executes a fresh or resumable Java-only producer plan." +
        "\nAcquisition requires explicit download permission and supports source maxAgeSeconds overrides.");
      return;
    }
    boolean legacyBuild = arguments[0].startsWith("--");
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
