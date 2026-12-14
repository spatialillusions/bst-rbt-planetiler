package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair;

/** Resolves relocatable distribution assets before launching a fresh context-bound JVM. */
final class DistributionRuntime {
  private static final ObjectMapper JSON=new ObjectMapper();
  private DistributionRuntime() {}

  private static Path distribution() throws Exception {
    Path code=Path.of(RbtCli.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    return Files.isRegularFile(code)?code.toRealPath().getParent():null;
  }

  static boolean bootstrap(String[] arguments) throws Exception {
    Path distribution=distribution();
    boolean help=arguments.length==0 || Set.of("help","--help").contains(arguments[0]);
    boolean bound=Boolean.getBoolean("rbt.distribution.bound");
    if(distribution==null && help)return false;
    Path manifestPath=distribution==null?null:distribution.resolve("distribution.json");
    JsonNode manifest=manifestPath!=null && Files.isRegularFile(manifestPath)?JSON.readTree(manifestPath.toFile()):null;
    String platform=manifest==null?"":manifest.path("platform").asText();
    boolean linux=LinuxDistributionRuntime.supportsPlatform(platform);
    boolean externalGis=WindowsExternalGis.enabled(manifest);
    if(linux)LinuxDistributionRuntime.requireManifest(manifest);
    if(help) {
      if(!linux) {
        if(externalGis)System.out.println("For native GIS commands, set " + WindowsExternalGis.ROOT_ENV +
          " to your qualified Windows GIS runtime.");
        return false;
      }
      checkDistributionPlatform(platform);
      LinuxDistributionRuntime.help(manifest);
      return true;
    }
    if(arguments[0].equals("init")) {
      if(distribution==null || arguments.length!=3 || !arguments[1].equals("--directory"))throw new IllegalArgumentException("Usage: java -jar planetiler-rbt.jar init --directory CONTEXT");
      if(manifest!=null)checkDistributionPlatform(platform);
      initialize(distribution,Path.of(arguments[2]));return true;
    }
    if(distribution==null)return false;
    if(manifest!=null)checkDistributionPlatform(platform);
    if(bound && !linux) {
      if(externalGis)WindowsExternalGis.requireConfiguration(arguments[0]);
      return false;
    }
    if(!linux && !externalGis && !Files.isRegularFile(distribution.resolve("native/runtime-layout.json")))return false;
    boolean countryRender = CountryRenderCommand.matches(List.of(arguments));
    var forwarded=new ArrayList<String>();Path context=Path.of("").toAbsolutePath();
    for(String argument:arguments) {
      if(!countryRender && argument.startsWith("--working-directory="))context=Path.of(argument.substring("--working-directory=".length())).toAbsolutePath();
      else forwarded.add(argument);
    }
    if(linux) {
      LinuxDistributionRuntime.requireCommand(forwarded, manifest);
      if(bound)return false;
    }
    String commandName = forwarded.isEmpty() ? "" : forwarded.getFirst();
    if(externalGis)WindowsExternalGis.requireConfiguration(commandName);
    if (countryRender) {
      var options = forwarded.subList(2, forwarded.size());
      if (CountryRenderCommand.help(options)) return true;
      var invocation = CountryRenderCommand.parse(options);
      if (invocation.inspection()) {
        invocation.execute();
        return true;
      }
      context = Path.of(invocation.request().path("context").asText());
      if (!context.isAbsolute()) throw new IllegalArgumentException("--context must be an absolute path");
    }
    int requestIndex=forwarded.indexOf("--request");
    if(requestIndex>=0 && requestIndex+1<forwarded.size())forwarded.set(requestIndex+1,Path.of(forwarded.get(requestIndex+1)).toAbsolutePath().normalize().toString());
    if (!countryRender && Set.of("render", "run").contains(commandName)) {
      if (forwarded.size() != 3 || !forwarded.get(1).equals("--request")) {
        throw new IllegalArgumentException("Usage: " + commandName + " --request REQUEST.json");
      }
      var request = org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.read(Path.of(forwarded.get(2)));
      context = Path.of(org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.text(request, "context")).toAbsolutePath();
      if (commandName.equals("render") && request.path("planOnly").asBoolean(false)) {
        PublicRender.main(forwarded.subList(1, forwarded.size()).toArray(String[]::new));
        return true;
      }
    }
    Files.createDirectories(context);
    if (!Files.exists(context.resolve("config/layer-contract.json")) &&
      (Set.of("render", "run", "build").contains(commandName) || commandName.startsWith("--"))) {
      initialize(distribution, context);
    }
    if(linux)return LinuxDistributionRuntime.launch(distribution,context,forwarded,manifest);
    Path runtime=context.resolve(".rbt-runtime");Files.createDirectories(runtime);
    Path temporary=Files.createDirectories(runtime.resolve("temp").resolve(UUID.randomUUID().toString()));
    Path nativeRoot=distribution.resolve("native");
    WindowsExternalGis.Layout gis = null;
    if (!externalGis) {
      gis = bundledGis(nativeRoot);
    } else if (WindowsExternalGis.configured() && WindowsExternalGis.mayUseGis(commandName)) {
      gis = WindowsExternalGis.resolve(distribution, Path.of(System.getenv(WindowsExternalGis.ROOT_ENV)), manifest.path("runtime"));
    }
    ObjectNode wagyu=(ObjectNode)JSON.readTree(nativeRoot.resolve("wagyu.json").toFile());
    wagyu.put("library",nativeRoot.resolve(wagyu.path("library").asText()).toRealPath().toString());
    Path wagyuFile=runtime.resolve("wagyu.json");write(wagyuFile,wagyu);
    var command=new ArrayList<String>();
    command.add(Path.of(System.getProperty("java.home"),"bin","java.exe").toString());
    command.addAll(java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
    command.add("--enable-native-access=ALL-UNNAMED");command.add("-Drbt.distribution.bound=true");
    command.add("-Djava.library.path="+nativeRoot);
    command.add("-Dorg.sqlite.lib.path="+nativeRoot);command.add("-Dorg.sqlite.lib.name=sqlitejdbc.dll");
    command.add("-Djava.io.tmpdir="+temporary);
    if (gis != null) {
      Path bindings = externalGis ? temporary : runtime;
      Path configuration = bindings.resolve("native-geodesic.json");
      write(configuration, gis.gis());
      Path preparation = bindings.resolve("abt-geos.json");
      write(preparation, gis.preparation());
      command.add("-D" + SpatialExtensionBinding.LOCATION + "=" + gis.spatial());
      if (gis.externalSpatialSha256() != null)
        command.add("-D" + SpatialExtensionBinding.EXTERNAL_DIGEST + "=" + gis.externalSpatialSha256());
      command.add("-Drbt.geodesic_config=" + configuration);
      command.add("-Drbt.preparation_geos_config=" + preparation);
    }
    command.add("-Drbt.wagyu_config="+wagyuFile);command.add("-Drbt.profile.path="+distribution.resolve("planetiler-rbt.jar"));
    command.add("-Drbt.profile.sha256="+NativePolygonRepair.sha(distribution.resolve("planetiler-rbt.jar")));
    command.add("-cp");command.add(String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator)))
      .map(path->Path.of(path).toAbsolutePath().normalize().toString()).toList()));
    command.add(RbtCli.class.getName());command.addAll(forwarded);
    // Keep diagnostic worker files out of the generated namespace a managed build claims.
    Path commandContext = commandName.equals("doctor")
      ? Files.createDirectories(runtime.resolve("doctor")) : context;
    var builder=new ProcessBuilder(command).directory(commandContext.toFile()).inheritIO();
    if (gis != null) {
      Path gisDirectory = Path.of(gis.gis().path("library").asText()).getParent();
      Path prepDirectory = Path.of(gis.preparation().path("library").asText()).getParent();
      builder.environment().put("PATH", gisDirectory + File.pathSeparator + prepDirectory +
        File.pathSeparator + builder.environment().getOrDefault("PATH", ""));
      builder.environment().put("GDAL_DATA", gis.gis().path("gdalData").asText());
      builder.environment().put("PROJ_DATA", gis.gis().path("projData").asText());
      builder.environment().put("PROJ_NETWORK", "OFF");
    }
    for(String name:List.of("TEMP","TMP","TMPDIR"))builder.environment().put(name,temporary.toString());
    Process process=builder.start();
    try {if(process.waitFor()!=0)throw new IOException("Producer command failed; see preceding error and run receipts");}
    finally {if(process.isAlive()){process.destroyForcibly();process.waitFor();}}
    return true;
  }

  private static WindowsExternalGis.Layout bundledGis(Path nativeRoot) throws IOException {
    ObjectNode layout = (ObjectNode) JSON.readTree(nativeRoot.resolve("runtime-layout.json").toFile());
    for (String field : List.of("library", "header", "gdalLibrary", "gdalData", "projData")) {
      if (layout.hasNonNull(field))
        layout.put(field, nativeRoot.resolve(layout.path(field).asText()).normalize().toRealPath().toString());
    }
    layout.putArray("nativeDirectories").add(nativeRoot.resolve("gis").toRealPath().toString());
    ObjectNode preparation = (ObjectNode) JSON.readTree(nativeRoot.resolve("abt-geos.json").toFile());
    for (String field : List.of("library", "coreLibrary"))
      preparation.put(field, nativeRoot.resolve(preparation.path(field).asText()).toRealPath().toString());
    return new WindowsExternalGis.Layout(layout, preparation, nativeRoot.resolve("spatial.duckdb_extension"), null);
  }

  private static void checkDistributionPlatform(String platform) throws IOException {
    requireCompatiblePlatform(platform, System.getProperty("os.name"), System.getProperty("os.arch"));
  }

  static void requireCompatiblePlatform(String platform, String osName, String osArch) throws IOException {
    boolean windows = osName.toLowerCase(Locale.ROOT).startsWith("windows");
    boolean linux = osName.equalsIgnoreCase("Linux");
    String architecture = osArch.toLowerCase(Locale.ROOT);
    boolean x64 = Set.of("amd64", "x86_64").contains(architecture);
    boolean compatible = switch (platform) {
      case "windows-x86_64" -> windows && x64;
      case LinuxDistributionRuntime.X86_64 -> linux && x64;
      case LinuxDistributionRuntime.AARCH64 -> linux && Set.of("aarch64", "arm64").contains(architecture);
      default -> false;
    };
    if (!compatible) {
      throw new IOException("Standalone distribution targets " + platform +
        "; current Java reports " + osName + " (" + osArch + ")");
    }
  }

  private static void initialize(Path distribution,Path context) throws IOException {
    context=context.toAbsolutePath().normalize();Files.createDirectories(context);
    if(!context.toRealPath().equals(context))throw new IOException("Fresh context must have a canonical owned path");
    Path resources=distribution.resolve("resources").toRealPath();
    try(var paths=Files.walk(resources)) {
      for(Path source:paths.toList()) {
        if(Files.isSymbolicLink(source))throw new IOException("Distribution resource traverses a link");
        Path target=context.resolve(resources.relativize(source));
        if(Files.isDirectory(source)){Files.createDirectories(target);continue;}
        if(!Files.exists(target))Files.copy(source,target);
        else if(Files.mismatch(source,target)!=-1)throw new IOException("Context resource differs from this distribution: "+target);
      }
    }
    Files.createDirectories(context.resolve("test-output"));Files.createDirectories(context.resolve("test-data"));
    System.out.println("READY source context "+context);
  }

  private static void write(Path file,Object value) throws IOException {
    String text=JSON.writeValueAsString(value)+"\n";
    if(Files.exists(file)&&Files.readString(file).equals(text))return;
    Path partial=file.resolveSibling(file.getFileName()+".partial-"+UUID.randomUUID());
    Files.writeString(partial,text,StandardOpenOption.CREATE_NEW);
    Files.move(partial,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
  }
}
