# macOS regional fixture qualification

The local macOS qualification script provides a native fixture check on Apple Silicon and Intel. It installs the pinned Temurin and Maven versions, checks the Planetiler SDK and DuckDB JDBC against the repository's pins, and runs Java tests on the checked-in OSM and GeoParquet fixtures. The tests verify that the SDK writes and reads a regional MBTiles fixture through SQLite and that DuckDB verifies all six rows of the regional building fixture. They check that `render` can preview its plan and that resource admission rejects execution before the producer starts. [Local qualification script](../scripts/Test-MacRegionalRuntime.ps1)

Obtain the SDK through the [pinned recovery instructions](dependencies.md) and copy the identical JAR to the Mac. You can also set `RBT_PLANETILER_SDK_URL` locally to an HTTPS mirror of the exact JAR. The script checks the SDK's length and SHA-256. [Toolchain lock](../config/toolchain-lock.json)

Use a native Mac running macOS 26 or newer with PowerShell 7 and 4 GiB free. Both slices of the pinned DuckDB JDBC 1.5.6.0 native library declare macOS 26.0 as their deployment target. The Planetiler SDK also contains matching SQLite JNI libraries for Apple Silicon and Intel. Start from a fresh checkout of the exact source you intend to qualify and use the pinned local SDK. Choose a new work path under a directory you own. Use `arm64` for Apple Silicon or `x86_64` for Intel. [DuckDB JDBC pin](../config/linux-standalone-runtime.json) · [Planetiler SDK pin](../config/toolchain-lock.json)

```bash
pwsh -NoProfile -File scripts/Test-MacRegionalRuntime.ps1 \
  -ExpectedArchitecture arm64 \
  -WorkRoot /absolute/work/rbt-macos-fixtures \
  -PlanetilerSdkPath /absolute/inputs/planetiler-d88cf89.jar
```

Keep the Surefire reports in `target/surefire-reports/` with the exact source revision, macOS version, host architecture and JVM version. The macOS admission fixture must run on each architecture claimed. Retire the tools and Maven repository in the specified work directory once the reports have been retained.

## Native standalone candidate

One `macos-universal` directory supports the Apple Silicon and Intel JVM
architectures and requires macOS 26 or newer. The standalone command
surface is `init`, `import-osm`, `import-overture-buildings`, `build` and
`verify`. Direct builds accept either `build` or the leading Planetiler
options. Use explicit local inputs, layer selection, output and regional
bounds with the Java geometry defaults. Keep the directory together when
moving it. The launcher selects SQLite for the JVM architecture and uses
the pinned DuckDB JDBC universal library.

Assemble with Python 3.11 or later and Java 25 `javac`. The thin producer
JAR remains unchanged inside the candidate.

```bash
python3 scripts/macos/publish-macos-regional.py \
  --profile /absolute/build/planetiler-rbt-0.1.0-SNAPSHOT.jar \
  --sdk /absolute/inputs/planetiler-d88cf89.jar \
  --duckdb /absolute/inputs/duckdb_jdbc-1.5.6.0.jar \
  --destination /absolute/releases/rbt-macos-candidate
```

For a single-file JAR, wrap that verified directory with the shared assembler.
Both transports have the same direct regional commands and hardware requirements.

```bash
python3 scripts/single-jar/assemble.py \
  --distribution /absolute/releases/rbt-macos-candidate \
  --output /absolute/releases/planetiler-bundle.jar
```

On the first supported launch, the single-file JAR verifies and extracts its
payload into a private cache. You can set an absolute physical cache path
with `-Drbt.bundle.cache=/absolute/cache` before `-jar`.
[Single-file producer transport](../scripts/single-jar/README.md)

## Run the transferred candidate on a Mac

Local assembly verified the Mach-O architectures, pinned native libraries,
relocation and platform rejection. Native execution remains pending on
Apple Silicon and Intel. Run this maintainer check on each architecture
using a native shell, Java 25, Python 3.11 or later, and 2 GiB free under an
existing work parent. Use the checked-in fixtures from the source checkout
and obtain the expected SHA-256 from the trusted assembly record before
transferring the candidate.

```bash
python3 scripts/macos/test-macos-regional-candidate.py \
  --candidate /absolute/transferred/planetiler-bundle.jar \
  --sha256 TRUSTED_WRAPPER_SHA256 \
  --java "$JAVA_HOME/bin/java" \
  --expect-arch arm64 \
  --work-root /absolute/work/macos-wrapper-arm64 \
  --osmium /absolute/native/osmium
```

For the directory transport, point `--candidate` to its physical directory
and supply the trusted SHA-256 of `distribution.json`. The smoke verifies
every member against that manifest. Use `--expect-arch x86_64` on native
Intel. Use a fresh `--work-root` for each transport and architecture.

The smoke relocates the candidate to a path containing spaces and uses
`java -jar` from a separate working directory. It expects two tiles and
28 park features with zero errors in deep MBTiles verification, a DuckDB
receipt for six GeoParquet footer and sample rows, and rejection of
the managed `run` and `render` commands. With `--osmium`, it imports and
checks all references in the regional PBF, then passes that receipt to the
park build. Omit `--osmium` to check the direct build with the same PBF and
record that the import was skipped.

Keep `qualification.json` with the host version, host and JVM
architecture, JVM vendor and version, package pins and fixture results.
The work directory retains the command logs, archive, deep verification
and input receipts. The temporary transport and unpacking cache are
removed when the check exits. Regular candidate usage requires only
`java -jar` and the selected local inputs.

## Production support

The managed runner uses Windows Job Objects or Linux cgroup v2 with swap disabled to enforce a shared memory ceiling across the supervisor and its children. The supervised producer launches a render JVM, and source preparation can launch Osmium and native workers. Darwin's `RLIMIT_AS` sets a ceiling on the current process's virtual address space. The limit applies independently as processes allocate memory. The JVM heap ceiling covers Java heap allocations. Native macOS admission remains disabled, and the fixture tests that guard. [Apple `setrlimit` reference](https://developer.apple.com/library/archive/documentation/System/Conceptual/ManPages_iPhoneOS/man2/setrlimit.2.html) · [Darwin `RLIMIT_AS` implementation](https://github.com/apple-oss-distributions/xnu/blob/main/bsd/kern/kern_resource.c) · [Linux cgroup v2 memory limits](https://docs.kernel.org/admin-guide/cgroup-v2.html#memory-interface-files)

Managed production on macOS still requires aggregate containment and process-tree cleanup under resource exhaustion, followed by relocated-package tests, deep MBTiles and PMTiles validation, and qualification of any advertised native preparation commands.

## Linux guest or remote host

Use a Linux guest with systemd and cgroup v2. Choose the x86-64 package for an Intel Mac's x86-64 guest. For an Apple Silicon Mac's arm64 guest, choose the arm64 regional package. It passed country and dependency checks under AArch64 emulation in WSL. A Mac guest still needs its own qualification. A remote x86-64 Linux host or VM is another route from either Mac architecture. [Apple Linux VM architecture](https://developer.apple.com/documentation/virtualization/running-linux-in-a-virtual-machine) · [Linux arm64 verification](linux-wsl-smoke-test.md#relocatable-linux-packages)

Install a Java 25 runtime for the Linux guest architecture. Initialize a context in the guest and use its Linux paths for source imports so the receipts bind the guest's file identities. The Linux instructions include the regional request format, native Osmium requirement for PBF parsing, and archive checks. [Linux package and regional workflows](linux-wsl-smoke-test.md)

For a render request with `memoryMiB` set to 2048 and `heapMiB` set to 1024, run the launcher inside the cgroup so the same limits apply to its children.

```bash
systemd-run --user --wait --collect --pipe \
  --property=MemoryMax=2048M --property=MemorySwapMax=0 --property=OOMPolicy=kill \
  /absolute/linux-jre/bin/java -Xmx512m -jar /absolute/package/planetiler-rbt.jar \
  render --request /absolute/linux-work/render.json
```

In WSL2 Ubuntu x86-64, a private cgroup and mount namespace rooted at the service's cgroup reported `memory.max=2147483648`, `memory.swap.max=0`, and the same limits in its child. A separate 32 MiB no-swap probe deliberately exceeded the limit in a child and systemd reported `oom-kill` with a 32 MiB peak and zero swap. Those checks exercised Linux kernel enforcement. macOS guest products, Intel binary translation and containers have yet to be qualified for this producer. [Linux cgroup v2 memory limits](https://docs.kernel.org/admin-guide/cgroup-v2.html#memory-interface-files)
