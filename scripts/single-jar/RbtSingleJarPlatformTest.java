import java.io.IOException;
import java.util.List;

/** Portable platform and minimum-version checks for the shared transport. */
public final class RbtSingleJarPlatformTest {
  private RbtSingleJarPlatformTest() {}

  public static void main(String[] args) throws IOException {
    for (String architecture : List.of("arm64", "aarch64", "amd64", "x86_64")) {
      RbtSingleJar.requirePlatform("macos-universal", "Mac OS X", architecture, "26.0.1");
      RbtSingleJar.requirePlatform("macos-universal", "macOS", architecture, "27.0");
      rejects("requires macOS 26", "macos-universal", "Mac OS X", architecture, "15.7.4");
    }
    rejects("requires macOS 26", "macos-universal", "macOS", "aarch64", "26.invalid");
    rejects("requires macOS 26", "macos-universal", "macOS", "x86_64", "");
    rejects("Bundle targets", "macos-universal", "macOS", "i386", "26.0");
    rejects("Bundle targets", "macos-universal", "Windows 11", "amd64", "26.0");
    rejects("Bundle targets", "macos-universal", "Linux", "aarch64", "26.0");

    RbtSingleJar.requirePlatform("windows-x86_64", "Windows 11", "amd64", "10.0");
    RbtSingleJar.requirePlatform("windows-x86_64", "Windows Server", "x86_64", "10.0");
    RbtSingleJar.requirePlatform("linux-x86_64", "Linux", "x86_64", "6.14.0-rc3");
    RbtSingleJar.requirePlatform("linux-x86_64", "Linux", "amd64", "");
    RbtSingleJar.requirePlatform("linux-aarch64", "Linux", "aarch64", "6.14.0");
    RbtSingleJar.requirePlatform("linux-aarch64", "Linux", "arm64", "6.14.0");
    rejects("Bundle targets", "windows-x86_64", "Windows 11", "aarch64", "10.0");
    rejects("Bundle targets", "linux-x86_64", "Linux", "arm64", "6.14.0");
    rejects("Bundle targets", "linux-aarch64", "Linux", "x86_64", "6.14.0");
    rejects("Bundle targets", "windows-x86_64", "Mac OS X", "amd64", "26.0");
    rejects("Bundle targets", "linux-x86_64", "Mac OS X", "amd64", "26.0");
    System.out.println("macOS, Windows and Linux platform policy checks passed");
  }

  private static void rejects(String diagnostic, String platform, String os, String architecture, String version) {
    try {
      RbtSingleJar.requirePlatform(platform, os, architecture, version);
    } catch (IOException expected) {
      if (expected.getMessage().contains(diagnostic)) return;
      throw new AssertionError("Expected diagnostic " + diagnostic, expected);
    }
    throw new AssertionError("Expected rejection for " + platform + ": " + os + " " + architecture + " " + version);
  }
}
