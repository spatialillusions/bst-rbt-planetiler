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
    if(arguments.length==0 || Set.of("help","--help").contains(arguments[0]))return false;
    Path distribution=distribution();
    if(arguments[0].equals("init")) {
      if(distribution==null || arguments.length!=3 || !arguments[1].equals("--directory"))throw new IllegalArgumentException("Usage: java -jar planetiler-rbt.jar init --directory CONTEXT");
      initialize(distribution,Path.of(arguments[2]));return true;
    }
    if(distribution==null || Boolean.getBoolean("rbt.distribution.bound"))return false;
    if(!Files.isRegularFile(distribution.resolve("native/runtime-layout.json")))return false;
    var forwarded=new ArrayList<String>();Path context=Path.of("").toAbsolutePath();
    for(String argument:arguments) {
      if(argument.startsWith("--working-directory="))context=Path.of(argument.substring("--working-directory=".length())).toAbsolutePath();
      else forwarded.add(argument);
    }
    int requestIndex=forwarded.indexOf("--request");
    if(requestIndex>=0 && requestIndex+1<forwarded.size())forwarded.set(requestIndex+1,Path.of(forwarded.get(requestIndex+1)).toAbsolutePath().normalize().toString());
    if(arguments[0].equals("run")) {
      if(forwarded.size()!=3 || !forwarded.get(1).equals("--request"))throw new IllegalArgumentException("Usage: run --request PLAN.json");
      context=Path.of(JSON.readTree(Path.of(forwarded.get(2)).toFile()).path("context").asText()).toAbsolutePath();
    }
    Files.createDirectories(context);
    if(!Files.exists(context.resolve("config/layer-contract.json")) && (arguments[0].equals("run") || arguments[0].equals("build") || arguments[0].startsWith("--osm-")))initialize(distribution,context);
    Path runtime=context.resolve(".rbt-runtime");Files.createDirectories(runtime);
    Path temporary=Files.createDirectories(runtime.resolve("temp").resolve(UUID.randomUUID().toString()));
    Path nativeRoot=distribution.resolve("native");
    ObjectNode nativeLayout=(ObjectNode)JSON.readTree(nativeRoot.resolve("runtime-layout.json").toFile());
    for(String field:List.of("library","header","gdalLibrary","gdalData","projData")) {
      if(nativeLayout.hasNonNull(field))nativeLayout.put(field,nativeRoot.resolve(nativeLayout.path(field).asText()).normalize().toRealPath().toString());
    }
    var directories=nativeLayout.putArray("nativeDirectories");directories.add(nativeRoot.resolve("gis").toRealPath().toString());
    Path configuration=runtime.resolve("native-geodesic.json");write(configuration,nativeLayout);
    ObjectNode geos=(ObjectNode)JSON.readTree(nativeRoot.resolve("abt-geos.json").toFile());
    for(String field:List.of("library","coreLibrary"))geos.put(field,nativeRoot.resolve(geos.path(field).asText()).toRealPath().toString());
    Path preparation=runtime.resolve("abt-geos.json");write(preparation,geos);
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
    command.add("-Drbt.spatial_extension="+nativeRoot.resolve("spatial.duckdb_extension"));
    command.add("-Drbt.geodesic_config="+configuration);command.add("-Drbt.preparation_geos_config="+preparation);
    command.add("-Drbt.wagyu_config="+wagyuFile);command.add("-Drbt.profile.path="+distribution.resolve("planetiler-rbt.jar"));
    command.add("-Drbt.profile.sha256="+NativePolygonRepair.sha(distribution.resolve("planetiler-rbt.jar")));
    command.add("-cp");command.add(String.join(File.pathSeparator,Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator)))
      .map(path->Path.of(path).toAbsolutePath().normalize().toString()).toList()));
    command.add(RbtCli.class.getName());command.addAll(forwarded);
    var builder=new ProcessBuilder(command).directory(context.toFile()).inheritIO();
    builder.environment().put("PATH",nativeRoot.resolve("gis")+File.pathSeparator+nativeRoot.resolve("abt-geos")+File.pathSeparator+builder.environment().getOrDefault("PATH",""));
    builder.environment().put("GDAL_DATA",nativeLayout.path("gdalData").asText());builder.environment().put("PROJ_DATA",nativeLayout.path("projData").asText());builder.environment().put("PROJ_NETWORK","OFF");
    for(String name:List.of("TEMP","TMP","TMPDIR"))builder.environment().put(name,temporary.toString());
    Process process=builder.start();
    try {if(process.waitFor()!=0)throw new IOException("Producer command failed; see preceding error and run receipts");}
    finally {if(process.isAlive()){process.destroyForcibly();process.waitFor();}}
    return true;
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
