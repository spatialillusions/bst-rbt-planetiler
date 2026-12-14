# Single-file producer transport

The assembler wraps a verified standalone directory as one runnable JAR. It checks every manifest file and embeds the original producer and its dependencies byte for byte. It prints the wrapper's SHA-256 after publishing to a fresh output path. Assembly uses Python 3.11 or later, a Java 25 JDK and a destination filesystem that supports hard links for exclusive publication.

```powershell
python scripts/single-jar/assemble.py --distribution D:/release/standalone --output D:/release/planetiler-bundle.jar
java -jar D:/release/planetiler-bundle.jar init --directory D:/rbt/context
java -Xmx1g -jar D:/release/planetiler-bundle.jar render --request D:/rbt/render.json
```

The wrapper uses the command, current working directory, Java arguments and exit status of the original producer. Its extracted `planetiler-rbt.jar` keeps the SHA-256 used by render plans and prepared dam indexes. Use the supported OS, architecture, Java 25 runtime and system prerequisites of the wrapped distribution. In Linux, launch the wrapper inside the same bounded cgroup required by the producer. Single-file transport passed native `doctor` on Windows x64 and Linux x86-64 in WSL. The verified Monaco build also passed with the single-file Linux arm64 regional package under AArch64 emulation. [Windows producer](../../development-docs/java-standalone-runtime.md) · [Linux producer](../../development-docs/linux-wsl-smoke-test.md)

The macOS 26+ universal regional candidate also supports this transport.
Assembly preserves the directory bundle's exact payload and command surface.
Native execution remains pending on Apple Silicon and Intel.
[macOS regional candidate](../../development-docs/macos-regional-qualification.md#native-standalone-candidate)

The first launch extracts a content-addressed generation into `%LOCALAPPDATA%/rbt-producer-cache-v1` on Windows or `$XDG_CACHE_HOME/rbt-producer-cache-v1` on Linux and macOS. Their default is `~/.cache/rbt-producer-cache-v1` when `XDG_CACHE_HOME` is unset. You can set an absolute private cache directory with `-Drbt.bundle.cache=/absolute/cache` before `-jar`. Use a local filesystem that supports atomic directory moves and file locking. Allow room for the uncompressed distribution and a 256 MiB reserve.

The launcher verifies the cached file inventory, lengths and SHA-256 digests on every invocation. It refuses to launch from a damaged cache. Keep that generation for inspection or remove its directory once all commands using it have finished. The next invocation can extract it again. Generations remain eligible for manual retirement after their producer commands close.
