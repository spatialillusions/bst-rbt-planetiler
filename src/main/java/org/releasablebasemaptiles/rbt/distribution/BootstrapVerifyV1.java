package org.releasablebasemaptiles.rbt.distribution;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.releasablebasemaptiles.rbt.runtime.NativeProcessLauncherV2;

/** Executable packaging slice: offline doctor/full-archive verification, NOT the complete build pipeline. */
public final class BootstrapVerifyV1 {
  private BootstrapVerifyV1() {}
  private static final String SCOPE="Prototype: doctor and archive verification only; no complete conversion/native-kernel distribution qualification";

  public static void main(String[] args) throws Exception {
    if(args.length==0 || args[0].equals("--help")) {
      System.out.println(SCOPE+"\nUsage: java -jar bundle.jar doctor|verify --work-root=ABS --cache-root=ABS [--input=ABS]");return;
    }
    if(Runtime.version().feature()!=25)throw new IllegalArgumentException("Supported Java25 is required");
    if(!Set.of("doctor","verify").contains(args[0]))throw new IllegalArgumentException("Unknown command");
    var options=new HashMap<String,String>();
    for(int i=1;i<args.length;i++) {
      int equals=args[i].indexOf('=');
      if(!args[i].startsWith("--") || equals<3 || !Set.of("work-root","cache-root","input").contains(args[i].substring(2,equals)) ||
          options.putIfAbsent(args[i].substring(2,equals),args[i].substring(equals+1))!=null)throw new IllegalArgumentException("Invalid/duplicate option");
    }
    if(!options.containsKey("work-root") || !options.containsKey("cache-root"))throw new IllegalArgumentException("Explicit work/cache roots required");
    Path work=ownedRoot(options.get("work-root"));Path cache=ownedRoot(options.get("cache-root"));
    Path run=Files.createDirectory(work.resolve("verify-"+UUID.randomUUID()));
    Files.writeString(run.resolve("ownership.txt"),SCOPE+"\nOwned verification work; retain QA and exact process receipts, retire extracted temporary files after terminal qualification.\n",StandardOpenOption.CREATE_NEW);
    Properties bundle=new Properties();
    try(InputStream source=resource("/bundle.properties")) { bundle.load(source); }
    Path jar=Path.of(BootstrapVerifyV1.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    if(!Files.isRegularFile(jar))throw new IOException("Run the executable bundle JAR");
    String bundleHash=sha(jar);
    Path sdk=extract(cache,"sdk.jar",bundle);Path profile=extract(cache,"profile.jar",bundle);
    Path config=Files.createDirectory(run.resolve("config"));
    Path contract=config.resolve("layer-contract.json");copyResource("/runtime/layer-contract.json",contract);
    verify(contract,bundle.getProperty("contract.sha256"),Long.parseLong(bundle.getProperty("contract.bytes")));
    System.out.println(SCOPE);
    System.out.println("BUNDLE "+bundleHash+" SDK "+sha(sdk)+" PROFILE "+sha(profile));
    if(args[0].equals("doctor")) {
      System.out.println("DOCTOR PASS Java="+Runtime.version()+" OS="+System.getProperty("os.name")+" work="+run);
      System.out.println("Platform qualification: "+bundle.getProperty("qualification"));return;
    }
    if(!options.containsKey("input"))throw new IllegalArgumentException("Explicit input archive required");
    Path input=Path.of(options.get("input"));
    if(!input.isAbsolute() || !Files.isRegularFile(input))throw new IllegalArgumentException("Absolute existing input archive required");
    input=input.toRealPath();
    Path reports=Files.createDirectory(run.resolve("test-output"));Path report=reports.resolve("archive-qa.json");
    Path temporary=Files.createDirectory(run.resolve("native-tmp"));Path receipts=Files.createDirectory(run.resolve("process-receipts"));
    System.setProperty("rbt.native_identity_root",receipts.toRealPath().toString());
    System.setProperty("rbt.native_identity_binding_sha256",bundleHash);
    String executable=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
    Path java=Path.of(System.getProperty("java.home"),"bin",executable).toRealPath();
    var command=List.of(java.toString(),"-Xmx512m","-XX:ActiveProcessorCount=2","--enable-native-access=ALL-UNNAMED",
      "-Djava.io.tmpdir="+temporary,"-Dorg.sqlite.tmpdir="+temporary,"-cp",profile+File.pathSeparator+sdk,
      "org.releasablebasemaptiles.rbt.ValidateArchive",input.toString(),report.toString(),"--threads","2");
    var builder=new ProcessBuilder(command).directory(run.toFile())
      .redirectOutput(run.resolve("verify.stdout.log").toFile()).redirectError(run.resolve("verify.stderr.log").toFile());
    builder.environment().keySet().removeIf(key->Set.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH").contains(key.toUpperCase(Locale.ROOT)) || key.toUpperCase(Locale.ROOT).startsWith("RBT_MMAP_REGISTRY_V1_"));
    Process child=NativeProcessLauncherV2.start(builder);
    Throwable primary=null;
    try {
      int exit=child.waitFor();
      if(exit!=0)throw new IOException("Archive validator failed with exit "+exit+"; inspect "+run);
    } catch(Throwable error) { primary=error;throw error; }
    finally {
      if(child.isAlive()) {
        child.destroyForcibly();
        try { child.waitFor(); } catch(InterruptedException interrupted) {
          Thread.currentThread().interrupt();if(primary!=null)primary.addSuppressed(interrupted);else throw interrupted;
        }
      }
      try { NativeProcessLauncherV2.requireTerminalReceipt(child); }
      catch(IOException evidence) { if(primary!=null)primary.addSuppressed(evidence);else throw evidence; }
    }
    if(!Files.isRegularFile(report))throw new IOException("Validator returned without a report");
    System.out.println("VERIFY PASS report="+report);
  }

  private static Path ownedRoot(String raw) throws IOException {
    Path root=Path.of(raw);
    if(!root.isAbsolute() || !root.equals(root.normalize()) || root.equals(root.getRoot()))throw new IOException("Ordinary absolute private root required");
    Files.createDirectories(root);
    for(Path p=root;p!=null;p=p.getParent()) {
      if(Files.isSymbolicLink(p) || !p.toRealPath().equals(p))throw new IOException("Work/cache alias traversal rejected");
    }
    return root;
  }

  private static Path extract(Path cache,String name,Properties bundle) throws Exception {
    String prefix=name.substring(0,name.length()-4);String digest=bundle.getProperty(prefix+".sha256");
    long bytes=Long.parseLong(bundle.getProperty(prefix+".bytes"));
    if(digest==null || !digest.matches("[a-f0-9]{64}") || bytes<=0)throw new IOException("Invalid bundled resource descriptor");
    Path target=cache.resolve(digest+".jar");Path lock=cache.resolve(digest+".lock");
    if(Files.isSymbolicLink(lock) || Files.isSymbolicLink(target))throw new IOException("Cache link rejected");
    try(FileChannel channel=FileChannel.open(lock,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        var ignored=channel.lock()) {
      if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)) { verify(target,digest,bytes);return target; }
      if(Files.getFileStore(cache).getUsableSpace()<bytes+256L*1024*1024)throw new IOException("Cache extraction reserve unavailable");
      Path staged=cache.resolve(digest+"."+UUID.randomUUID()+".partial");
      copyResource("/runtime/"+name,staged);verify(staged,digest,bytes);
      Files.move(staged,target,StandardCopyOption.ATOMIC_MOVE);return target;
    }
  }

  private static InputStream resource(String name) throws IOException {
    InputStream source=BootstrapVerifyV1.class.getResourceAsStream(name);
    if(source==null)throw new IOException("Missing bundled resource: "+name);return source;
  }
  private static void copyResource(String name,Path destination) throws IOException {
    try(InputStream source=resource(name);FileChannel out=FileChannel.open(destination,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
      byte[] buffer=new byte[64*1024];long total=0;int count;
      while((count=source.read(buffer))!=-1) {
        total+=count;if(total>128L*1024*1024)throw new IOException("Bundled resource exceeds packaging slice budget");
        ByteBuffer bytes=ByteBuffer.wrap(buffer,0,count);while(bytes.hasRemaining())out.write(bytes);
      }
      out.force(true);
    }
  }
  private static void verify(Path path,String expected,long bytes) throws Exception {
    if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)!=bytes || !sha(path).equals(expected))
      throw new IOException("Bundled/cache resource integrity failure: "+path);
  }
  private static String sha(Path path) throws Exception {
    MessageDigest digest=MessageDigest.getInstance("SHA-256");
    try(InputStream source=Files.newInputStream(path)) { byte[] bytes=new byte[64*1024];int count;while((count=source.read(bytes))!=-1)digest.update(bytes,0,count); }
    return HexFormat.of().formatHex(digest.digest());
  }
}
