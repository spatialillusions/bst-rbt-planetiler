package org.releasablebasemaptiles.rbt.runtime;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Java-only launch receipts. Opt-in overlay target; never installs a global process hook. */
public final class NativeProcessLauncherV2 {
  private NativeProcessLauncherV2() {}

  /** Same stack shape as ProcessBuilder.start, for guarded transforms of exact frozen native classes. */
  public static Process start(ProcessBuilder builder) throws IOException {
    String configured = System.getProperty("rbt.native_identity_root");
    String binding = System.getProperty("rbt.native_identity_binding_sha256");
    if (configured == null || binding == null || !binding.matches("[a-f0-9]{64}")) {
      throw new IOException("Owned native identity root and frozen producer binding SHA256 are required");
    }
    Path root = canonicalDirectory(Path.of(configured));
    NativeProcessIdentityV1 parent = NativeProcessIdentityV1.capture(ProcessHandle.current().pid());
    String commandHash = commandHash(builder.command());
    Process child = builder.start();
    try {
      var process = new RecordedProcess(child, NativeProcessIdentityV1.capture(child.pid()), parent,
        root, binding, commandHash);
      process.publish("startup", null);
      // The synchronous wait/exitValue path also publishes. The callback covers abort()/destroy() paths.
      child.onExit().thenRun(() -> {
        try { process.terminal(); }
        catch (IOException error) { process.receiptFailure = error; }
      });
      return process;
    } catch (IOException | RuntimeException | Error error) {
      // Own the actual Process handle: do not leave an unreceipted worker alive or target a PID lookup.
      try {
        child.destroyForcibly();
        if (!child.waitFor(15, TimeUnit.SECONDS)) error.addSuppressed(new IOException("Owned child did not exit"));
      } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); error.addSuppressed(interrupted); }
      catch (Throwable cleanup) { if (cleanup != error) error.addSuppressed(cleanup); }
      throw error;
    }
  }

  /** Call after waiting; success requires a complete terminal receipt, independently of process exit status. */
  public static void requireTerminalReceipt(Process process) throws IOException {
    if (!(process instanceof RecordedProcess tracked)) throw new IOException("Process has no owned receipt lifecycle");
    tracked.terminal();
  }

  private static Path canonicalDirectory(Path path) throws IOException {
    Path absolute = path.toAbsolutePath().normalize();
    if (!path.isAbsolute() || !absolute.equals(path) || !Files.isDirectory(absolute, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException("Native receipt root must be an existing absolute canonical directory");
    }
    for (Path current = absolute; current != null; current = current.getParent()) {
      if (Files.isSymbolicLink(current) || !current.toRealPath().equals(current)) {
        throw new IOException("Native receipt root traverses an alias/reparse path: " + current);
      }
    }
    return absolute;
  }

  private static String commandHash(List<String> command) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      for (String argument : command) {
        byte[] bytes = argument.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        digest.update(bytes);
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
  }

  private static String quote(String value) {
    StringBuilder result = new StringBuilder("\"");
    value.codePoints().forEach(c -> {
      if (c == '"' || c == '\\') result.append('\\').append((char) c);
      else if (c < 32) result.append(String.format("\\u%04x", c));
      else result.appendCodePoint(c);
    });
    return result.append('"').toString();
  }

  private static String identity(NativeProcessIdentityV1 identity) {
    return "{\"pid\":" + identity.pid() + ",\"kind\":" + quote(identity.kind()) +
      ",\"birth\":" + quote(identity.birth()) + ",\"bootId\":" + quote(identity.bootId()) + "}";
  }

  private static final class RecordedProcess extends Process {
    private final Process delegate;
    private final NativeProcessIdentityV1 child, parent;
    private final Path root;
    private final String binding, commandHash, token = UUID.randomUUID().toString();
    private boolean terminalPublished;
    private volatile IOException receiptFailure;

    RecordedProcess(Process delegate, NativeProcessIdentityV1 child, NativeProcessIdentityV1 parent,
        Path root, String binding, String commandHash) {
      this.delegate = delegate; this.child = child; this.parent = parent; this.root = root;
      this.binding = binding; this.commandHash = commandHash;
    }

    private void publish(String event, Integer exit) throws IOException {
      canonicalDirectory(root);
      String json = "{\"format\":\"java-native-process-receipt-v1\",\"event\":" + quote(event) +
        ",\"observedUtc\":" + quote(Instant.now().toString()) + ",\"child\":" + identity(child) +
        ",\"parent\":" + identity(parent) + ",\"producerBindingSha256\":" + quote(binding) +
        ",\"commandSha256\":" + quote(commandHash) + ",\"exitCode\":" + exit + "}\n";
      Path staged = root.resolve(token + "." + event + ".partial");
      try (FileChannel out = FileChannel.open(staged, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(json);
        while (bytes.hasRemaining()) out.write(bytes);
        out.force(true);
      }
      Files.move(staged, root.resolve(token + "." + event + ".json"), StandardCopyOption.ATOMIC_MOVE);
      // File contents are forced and published atomically. Directory/power-loss durability is not claimed.
    }

    private synchronized void terminal() throws IOException {
      if (receiptFailure != null) throw receiptFailure;
      if (terminalPublished) return;
      try { publish("terminal", delegate.exitValue()); terminalPublished = true; }
      catch (IOException error) { receiptFailure = error; throw error; }
    }

    @Override public OutputStream getOutputStream() { return delegate.getOutputStream(); }
    @Override public InputStream getInputStream() { return delegate.getInputStream(); }
    @Override public InputStream getErrorStream() { return delegate.getErrorStream(); }
    @Override public int waitFor() throws InterruptedException {
      int exit = delegate.waitFor();
      try { terminal(); } catch (IOException error) { /* Cached for explicit receipt validation. Preserve wait semantics. */ }
      return exit;
    }
    @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException {
      boolean exited = delegate.waitFor(timeout, unit);
      if (exited) try { terminal(); } catch (IOException error) { /* Abort must not mask its primary cause. */ }
      return exited;
    }
    // Existing native success paths call exitValue after waiting; they must reject incomplete evidence.
    // A new stage controller that uses only waitFor must call requireTerminalReceipt explicitly.
    @Override public int exitValue() {
      int exit = delegate.exitValue();
      try { terminal(); } catch (IOException error) { throw new UncheckedIOException(error); }
      return exit;
    }
    @Override public void destroy() { delegate.destroy(); }
    @Override public Process destroyForcibly() { delegate.destroyForcibly(); return this; }
    @Override public boolean isAlive() { return delegate.isAlive(); }
    @Override public long pid() { return delegate.pid(); }
    @Override public ProcessHandle toHandle() { return delegate.toHandle(); }
    @Override public boolean supportsNormalTermination() { return delegate.supportsNormalTermination(); }
    @Override public CompletableFuture<Process> onExit() {
      return delegate.onExit().thenApply(_ -> { exitValue(); return this; });
    }
  }
}
