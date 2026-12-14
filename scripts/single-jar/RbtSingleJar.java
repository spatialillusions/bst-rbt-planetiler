import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/** Unpacks the ordinary producer bundle and invokes its original entrypoint. */
public final class RbtSingleJar {
  private static final String INDEX = "META-INF/rbt-bundle.index";
  private static final String PREFIX = "payload/";
  private static final String ENTRYPOINT = "planetiler-rbt.jar";
  private static final String CACHE_PROPERTY = "rbt.bundle.cache";
  private static final String CACHE_DIRECTORY = "rbt-producer-cache-v1";
  private static final int MAX_INDEX_BYTES = 4 * 1024 * 1024;
  private static final int MAX_FILES = 20_000;
  private static final long MAX_BYTES = 8L * 1024 * 1024 * 1024;
  private static final long RESERVE = 256L * 1024 * 1024;
  private static final Pattern COMPONENT = Pattern.compile("[A-Za-z0-9._+@~-]{1,120}");
  private static final Pattern DEVICE = Pattern.compile("(?i)(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\\..*)?");
  private static final Pattern SHA = Pattern.compile("[a-f0-9]{64}");

  private record Pin(long bytes, String sha256) {}
  private record Spec(String platform, String identity, Map<String, Pin> files, Set<String> directories, long bytes) {}

  private RbtSingleJar() {}

  public static void main(String[] args) {
    try {
      require(Runtime.version().feature() == 25, "This producer requires Java 25");
      Path wrapper = Path.of(RbtSingleJar.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
      Path producer;
      try (var jar = new ZipFile(wrapper.toFile())) {
        Spec spec = readSpec(jar);
        requirePlatform(spec.platform());
        verifyPayloadInventory(jar, spec);
        producer = materialize(jar, spec).resolve(ENTRYPOINT);
      }
      System.exit(launch(producer, args));
    } catch (Exception error) {
      System.err.println("RBT bundle: " + error.getMessage());
      System.exit(1);
    }
  }

  private static Spec readSpec(ZipFile jar) throws Exception {
    var entry = jar.getEntry(INDEX);
    require(entry != null && !entry.isDirectory(), "Missing bundle file index");
    byte[] bytes;
    try (var input = jar.getInputStream(entry)) {
      bytes = input.readNBytes(MAX_INDEX_BYTES + 1);
    }
    require(bytes.length <= MAX_INDEX_BYTES, "Bundle file index exceeds its byte limit");
    String[] lines = new String(bytes, StandardCharsets.US_ASCII).split("\n");
    require(lines.length >= 4 && lines.length <= MAX_FILES + 2 && lines[0].equals("rbt-bundle/v1"),
        "Invalid bundle file index");
    var files = new LinkedHashMap<String, Pin>();
    var directories = new HashSet<String>();
    var pathsByCase = new HashMap<String, String>();
    long count = 0;
    for (int i = 2; i < lines.length; i++) {
      String[] fields = lines[i].split("\t", -1);
      require(fields.length == 3 && fields[0].matches("[0-9]{1,10}") && SHA.matcher(fields[1]).matches(),
          "Invalid bundle file pin");
      long length = Long.parseLong(fields[0]);
      String path = fields[2];
      require(portable(path) && files.putIfAbsent(path, new Pin(length, fields[1])) == null,
          "Invalid or duplicate bundle path " + path);
      count += length;
      require(count <= MAX_BYTES, "Bundle exceeds its extracted byte limit");
      for (String part = path; !part.isEmpty(); part = parent(part)) {
        String old = pathsByCase.putIfAbsent(part.toLowerCase(Locale.ROOT), part);
        require(old == null || old.equals(part), "Case-conflicting bundle path " + part);
        if (!part.equals(path)) directories.add(part);
      }
    }
    require(files.containsKey(ENTRYPOINT) && files.containsKey("distribution.json") &&
        files.keySet().stream().noneMatch(directories::contains), "Invalid bundle file layout");
    String identity = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    return new Spec(lines[1], identity, files, directories, count);
  }

  private static String parent(String path) {
    int lastSlash = path.lastIndexOf('/');
    return lastSlash < 0 ? "" : path.substring(0, lastSlash);
  }

  private static boolean portable(String path) {
    return path.length() <= 480 && Arrays.stream(path.split("/", -1)).allMatch(segment ->
        COMPONENT.matcher(segment).matches() && !segment.endsWith(".") && !DEVICE.matcher(segment).matches());
  }

  private static void requirePlatform(String platform) throws IOException {
    requirePlatform(platform, System.getProperty("os.name"), System.getProperty("os.arch"), System.getProperty("os.version"));
  }

  static void requirePlatform(String platform, String os, String architecture, String version) throws IOException {
    String arch = architecture.toLowerCase(Locale.ROOT);
    boolean x64 = arch.equals("amd64") || arch.equals("x86_64");
    boolean arm64 = arch.equals("aarch64") || arch.equals("arm64");
    boolean matches = switch (platform) {
      case "windows-x86_64" -> os.toLowerCase(Locale.ROOT).startsWith("windows") && x64;
      case "linux-x86_64" -> os.equalsIgnoreCase("Linux") && x64;
      case "linux-aarch64" -> os.equalsIgnoreCase("Linux") && arm64;
      case "macos-universal" -> Set.of("mac os x", "macos").contains(os.toLowerCase(Locale.ROOT)) && (x64 || arm64);
      default -> false;
    };
    require(matches, "Bundle targets " + platform + "; current Java reports " + os + " (" + arch + ")");
    if (platform.equals("macos-universal")) {
      require(version.matches("[0-9]{1,3}(?:\\.[0-9]+)*") && Integer.parseInt(version.split("\\.", 2)[0]) >= 26,
          "The macOS regional candidate requires macOS 26 or newer");
    }
  }

  private static boolean isWindows() {
    return System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
  }

  private static void verifyPayloadInventory(ZipFile jar, Spec spec) throws IOException {
    var seen = new HashSet<String>();
    require(jar.size() <= MAX_FILES + 32, "Bundle ZIP entry limit exceeded");
    int indices = 0;
    for (var entries = jar.entries(); entries.hasMoreElements();) {
      var entry = entries.nextElement();
      if (entry.getName().equals(INDEX)) indices++;
      if (!entry.getName().startsWith(PREFIX)) continue;
      String key = entry.getName().substring(PREFIX.length());
      Pin pin = spec.files().get(key);
      require(!entry.isDirectory() && pin != null && entry.getSize() == pin.bytes() && seen.add(key),
          "Invalid bundled payload entry " + entry.getName());
    }
    require(indices == 1 && seen.equals(spec.files().keySet()), "Bundle ZIP inventory differs from its index");
  }

  private static Path materialize(ZipFile jar, Spec spec) throws Exception {
    Path cache = checkedCache();
    Path target = cache.resolve(spec.identity());
    Path lock = cache.resolve(spec.identity() + ".lock");
    try (var channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
         var held = channel.lock()) {
      if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
        verifyCache(target, spec);
        return target;
      }
      require(Files.getFileStore(cache).getUsableSpace() >= spec.bytes() + RESERVE,
          "Not enough disk space for the producer cache and its 256 MiB reserve");
      Path stage = Files.createTempDirectory(cache, spec.identity() + ".partial-");
      try {
        for (var item : spec.files().entrySet()) {
          Path file = stage.resolve(item.getKey());
          Files.createDirectories(file.getParent());
          try (var input = jar.getInputStream(jar.getEntry(PREFIX + item.getKey()));
               var output = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, LinkOption.NOFOLLOW_LINKS)) {
            verifyBytes(input, output, item.getValue(), item.getKey());
          }
        }
        Files.move(stage, target, StandardCopyOption.ATOMIC_MOVE);
      } finally {
        if (Files.exists(stage, LinkOption.NOFOLLOW_LINKS)) {
          try (var paths = Files.walk(stage)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
          }
        }
      }
      return target;
    }
  }

  private static Path checkedCache() throws IOException {
    String configured = System.getProperty(CACHE_PROPERTY);
    Path root = configured == null ? defaultCache() : Path.of(configured);
    require(root.isAbsolute() && root.equals(root.normalize()) && !root.equals(root.getRoot()),
        "Use an absolute physical path for the producer cache");
    Path current = root.getRoot();
    for (Path name : root) {
      current = current.resolve(name);
      if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
        try {
          if (Files.getFileAttributeView(current.getParent(), PosixFileAttributeView.class) != null) {
            Files.createDirectory(current, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
          } else {
            Files.createDirectory(current);
          }
        } catch (java.nio.file.FileAlreadyExistsException ignored) {
          // A concurrent first launch may have created this directory.
        }
      }
      require(physicalDirectory(current), "Cache directory traverses an alias or non-directory " + current);
    }
    if (Files.getFileAttributeView(root, PosixFileAttributeView.class) != null) {
      require(PosixFilePermissions.toString(Files.getPosixFilePermissions(root)).substring(3).equals("------"),
          "Use a private producer cache directory with mode 0700");
    }
    return root;
  }

  private static Path defaultCache() {
    String parent = System.getenv(isWindows() ? "LOCALAPPDATA" : "XDG_CACHE_HOME");
    if (parent == null || parent.isBlank()) {
      parent = Path.of(System.getProperty("user.home"), isWindows() ? "AppData/Local" : ".cache").toString();
    }
    return Path.of(parent, CACHE_DIRECTORY);
  }

  private static boolean physicalDirectory(Path path) throws IOException {
    return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && path.equals(path.toRealPath());
  }

  private static void verifyCache(Path target, Spec spec) throws IOException {
    require(physicalDirectory(target), "Corrupt or linked producer cache " + target);
    var found = new HashSet<String>();
    Files.walkFileTree(target, new SimpleFileVisitor<>() {
      @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attrs) throws IOException {
        if (!directory.equals(target)) {
          String name = relative(target, directory);
          require(spec.directories().contains(name) && physicalDirectory(directory), "Unexpected producer cache directory " + directory);
        }
        return FileVisitResult.CONTINUE;
      }

      @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
        String name = relative(target, file);
        Pin pin = spec.files().get(name);
        require(attrs.isRegularFile() && file.equals(file.toRealPath()) && pin != null && attrs.size() == pin.bytes(),
            "Corrupt or unexpected producer cache file " + file);
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
          verifyBytes(input, java.io.OutputStream.nullOutputStream(), pin, file.toString());
        }
        found.add(name);
        return FileVisitResult.CONTINUE;
      }
    });
    require(found.equals(spec.files().keySet()), "Incomplete producer cache " + target);
  }

  private static String relative(Path root, Path file) {
    return root.relativize(file).toString().replace(java.io.File.separatorChar, '/');
  }

  private static void verifyBytes(InputStream source, java.io.OutputStream output, Pin pin, String name) throws IOException {
    MessageDigest digest = sha256();
    byte[] buffer = new byte[128 * 1024];
    long total = 0;
    for (int count; (count = source.read(buffer)) != -1;) {
      total += count;
      require(total <= pin.bytes(), "Producer file grew beyond its pin " + name);
      digest.update(buffer, 0, count);
      output.write(buffer, 0, count);
    }
    require(total == pin.bytes() && HexFormat.of().formatHex(digest.digest()).equals(pin.sha256()),
        "Producer file differs from its size or SHA-256 pin " + name);
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (java.security.NoSuchAlgorithmException error) {
      throw new AssertionError(error);
    }
  }

  private static int launch(Path producer, String[] arguments) throws Exception {
    Path java = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java");
    var command = new ArrayList<String>();
    command.add(java.toString());
    ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
        .filter(arg -> !arg.equals("-D" + CACHE_PROPERTY) && !arg.startsWith("-D" + CACHE_PROPERTY + "="))
        .forEach(command::add);
    command.addAll(List.of("-jar", producer.toString()));
    command.addAll(Arrays.asList(arguments));
    var builder = new ProcessBuilder(command).inheritIO();
    // The active JVM arguments already include options contributed by these variables.
    builder.environment().keySet().removeIf(key ->
        Set.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS").contains(key.toUpperCase(Locale.ROOT)));
    Process child = builder.start();
    var close = new Thread(child::destroy, "rbt-single-jar-shutdown");
    Runtime.getRuntime().addShutdownHook(close);
    try {
      return child.waitFor();
    } finally {
      if (child.isAlive()) child.destroy();
      Runtime.getRuntime().removeShutdownHook(close);
    }
  }

  private static void require(boolean valid, String message) throws IOException {
    if (!valid) throw new IOException(message);
  }
}
