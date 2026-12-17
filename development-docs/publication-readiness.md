# Publication readiness

The Windows x64 `032a091` single-file JAR is the full-planet qualified distribution. A single `java -jar planetiler-rbt.jar` entrypoint runs source acquisition, source preparation and rendering. With the directory distribution, keep `lib`, `native`, `resources` and `distribution.json` with `planetiler-rbt.jar`. Install Java 25 and the Visual C++ x64 runtime. Install Osmium separately for PBF verification, extraction and dam-target preparation. [Runtime and packaging](java-standalone-runtime.md) · [Local-source walkthrough](build-with-your-own-sources.md)

## Qualified Windows single-file JAR

The Windows planet release uses `planetiler-bundle.jar` from producer revision `032a0914567c4d7f880991f2957ce930b3fc1839`. The wrapper contains the Windows x64 runtime. The matching directory distribution supports preparation tools that need the explicit inner JAR and SDK paths.

| Artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| Runnable single-file JAR | 175,431,840 | `7f6d80ea95c75a97c0073278005a8954dc324fc90e94f16d8d9d23c8b1af21d6` |
| Inner `planetiler-rbt.jar` | 1,579,143 | `bcfe8ee0d1c43c1bf62500e8dd21ac9954f23af2dfb71512f57f345ccfb42825` |
| `distribution.json` | 75,718 | `a45bd4437e2e7292838170ab4fe560b2fa795b9dbc9a31f5a9cee1592dd786f3` |
| `lib/planetiler-sdk.jar` | 92,580,884 | `356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e` |

The 17 December 2026 qualification decoded all 86,494,706 addressed planet tiles with zero errors and verified the final Mapbundle through local file and HTTP range reads. The release source for these binary hashes is `032a091`. The current source tree also carries `3a8240b`, whose structured NGA outage behavior passed focused release-package checks. [Local source builds](developer-build-and-qualification.md) · [Windows runtime inventory](windows-runtime-redistribution.md)

## Verify and use a transferred handoff

Keep the handoff's directory structure under a local `dist` directory. The
paths in `SHA256SUMS` and the packaged artifact paths in
`release-manifest.json` are relative to that directory. The manifest can also
refer to maintainer evidence stored outside the transfer. Obtain the expected
SHA-256 of `SHA256SUMS` through the trusted release channel. Check it before
relying on any of the listed hashes. In the following examples, replace
`HANDOFF_DIRECTORY` and `SOURCE_BUNDLE_DIRECTORY` with the actual directory
names under `dist`. Run from the parent of `dist`.

**Windows PowerShell**

```powershell
Set-Location dist -ErrorAction Stop
$sums = 'HANDOFF_DIRECTORY/SHA256SUMS'
$expected = Read-Host 'Trusted SHA-256 of SHA256SUMS'
if ((Get-FileHash -LiteralPath $sums -Algorithm SHA256 -ErrorAction Stop).Hash -ne $expected) {
    throw 'SHA256SUMS digest differs'
}
foreach ($line in Get-Content -LiteralPath $sums -ErrorAction Stop) {
    $row = [regex]::Match($line, '^([0-9a-f]{64})  (.+)$')
    if (!$row.Success) { throw 'Invalid checksum entry' }
    $file = $row.Groups[2].Value
    if ((Get-FileHash -LiteralPath $file -Algorithm SHA256 -ErrorAction Stop).Hash -ne $row.Groups[1].Value) {
        throw "Digest differs for $file"
    }
}
$sourceBundle = 'SOURCE_BUNDLE_DIRECTORY/planetiler-rbt-source.bundle'
git clone --branch main -- $sourceBundle ../planetiler-rbt-source
if ($LASTEXITCODE -ne 0) { throw 'Source bundle clone failed' }
```

**Linux and macOS shell**

```sh
(
  set -eu
  cd dist
  sums=HANDOFF_DIRECTORY/SHA256SUMS
  printf 'Trusted SHA-256 of SHA256SUMS: '
  IFS= read -r expected
  if command -v sha256sum >/dev/null 2>&1; then
    checksum() { sha256sum "$@"; }
  else
    checksum() { shasum -a 256 "$@"; }
  fi
  actual=$(checksum "$sums")
  [ "${actual%% *}" = "$expected" ] || { printf '%s\n' 'SHA256SUMS digest differs' >&2; exit 1; }
  checksum -c "$sums"
  source_bundle=SOURCE_BUNDLE_DIRECTORY/planetiler-rbt-source.bundle
  git clone --branch main -- "$source_bundle" ../planetiler-rbt-source
)
```

The Git bundle contains the reviewed snapshot as one root commit on `main`.
The source ZIP exports the same files for a Git-free build. Use either for
review and local builds. Choose the runnable JAR from `packages` in the
verified `release-manifest.json`. Read that row's qualification before using
its `path`.

| Key | Qualification and setup |
| --- | --- |
| `windows-x86_64` | Use the qualified bundled Windows x64 distribution above for full-planet and country builds. External-GIS package variants require their declared installed GIS runtime. |
| `linux-x86_64` | Regional workflows qualified in WSL with the external-Spatial package. Configure the pinned GIS dependencies and use a bounded cgroup for rendering. |
| `linux-aarch64` | Direct regional PMTiles qualified in an AArch64 Linux guest under emulation. Physical arm64 and managed-workflow qualification are pending. |

With Java 25, run the following from `dist`. Substitute the selected
`packages` entry's `path` for `PATH_FROM_MANIFEST`.

```text
java -jar "PATH_FROM_MANIFEST" --help
```

The handoff contains the producer and its runtime payloads. Transfer any
already-downloaded geodata separately with the verification receipts needed by
its recipe. [Single-file transport](../scripts/single-jar/README.md) · [Dependencies and local builds](dependencies.md) · [Reuse and share downloaded sources](reuse-and-share-sources.md)

## Planet and country workflows

`acquire osm` resolves a publisher snapshot and can download it into a verified reusable store. `import-osm` verifies a local PBF and binds the exact file identity to a receipt. It can rebind a transferred receipt in one SHA-256 pass using the original receipt's trusted digest. Use `extract-osm` with a verified larger snapshot when a country download lacks relation members needed for your chosen layers. For Overture, the JAR downloads selected official products or verifies local regional GeoParquet. A regional export needs declared processing coverage and its own checksums. A planet needs official-source global coverage. [OSM inputs](osm-inputs.md) · [Overture and static sources](build-with-your-own-sources.md)

`render` accepts a planet or country request and produces validated PMTiles or MBTiles from prepared inputs. Use `planOnly` to inspect input bindings, bounds, format and capacity before execution. Repeat the same request to resume or reuse accepted work. The maintained four-family runner remains available for incremental mapbundle orchestration. Initial source preparation is explicit. Raw GEBCO grid preparation and the existing four-family recipe generator use Python. [Render guide](render-workflow.md) · [GEBCO workflow](gebco-bathymetry.md) · [Four-family recipe](developer-build-and-qualification.md#complete-regional-or-planet-rbt-recipe)

Static, Overture and NGA acquisition support bounded downloads and verified reuse. The source-sharing guide describes which files and receipts to copy and which to regenerate after relocating. The Linux JAR copied a retained 3,032-row Stockholm NGA cache across filesystems and resumed an interrupted cohort. With the original cache inaccessible, the local receipt rebuilt the identical places index. NGA renders are strict by default. When you select `allow-partial`, the archive records affected layers and can use existing OSM and Natural Earth labels when NGA populated-place data is unavailable. Prepared NGA admin or hydrographic inputs are still required to include those layers. [Offline sources and sharing](reuse-and-share-sources.md) · [NGA policy](render-workflow.md#nga-outages)

## Platform and package coverage

The full native bundle targets Windows x64. The Linux x64 standalone was relocated and tested through `java -jar` on WSL2. Its regional variant supports the tested OSM country layers, OSM import and extraction, regional Overture buildings and archive verification. The optional native variant qualified Linux GIS preparation and the GEOS, Wagyu, water-union and OGR worker calls. An Alpine render emitted 158 physical-label features over 147 tiles with zero validation errors. The isolated Windows and Linux workers produced identical WKB for four geometry fixtures. The Linux x64 native package also completed the 63-layer Stockholm regional recipe using verified local raw sources. Managed Linux renders require a bounded cgroup. Whole-planet Linux qualification is pending. [Linux package and WSL qualification](linux-wsl-smoke-test.md) · [Stockholm regional qualification](#country-comparison) · [Platform tests](../src/test/java/org/releasablebasemaptiles/rbt/DistributionRuntimeTest.java)

The Linux arm64 regional package passed the Monaco comparison under AArch64 emulation with the same 10 tiles and 918 features. Its MBTiles file matched the Windows baseline byte for byte. The arm64 package also imported the regional GeoParquet fixture through DuckDB. [Linux arm64 verification](linux-wsl-smoke-test.md#relocatable-linux-packages)

The local Linux smoke checks a relocated package with an OSM park fixture under a hard systemd cgroup limit and passed in WSL. [Linux fixture](linux-wsl-smoke-test.md#local-package-fixture)

The optional single-file JAR embeds the complete standalone bundle and verifies its local cache before launching the original producer. The Windows and Linux x64 wrappers passed native `doctor` and rebuilt Monaco with the same MBTiles checksum as the old baseline. The Linux x64 tests ran in a 2 GiB no-swap cgroup under WSL. The Linux arm64 regional wrapper also reproduced the verified Monaco archive under AArch64 emulation. Each render plan identified its original producer JAR, which is also the identity used by prepared dam indexes. [Single-file package and cache](../scripts/single-jar/README.md)

Two package variants let users install selected native dependencies locally. The Windows x64 external-GIS package ran the direct and managed Monaco builds without a GIS installation and reproduced the reference MBTiles. It passed `doctor` after binding a verified external GIS installation. The Linux x64 external-Spatial package ran `doctor` and reproduced the same Monaco archive in WSL using the official extension in the caller's DuckDB cache. It rejected a missing extension and a same-size altered copy. Both variants use the normal `java -jar` entrypoint after setup. Ubuntu GIS recovery can fetch six exact packages from a signed release snapshot and verify them from an offline copy. [Windows external GIS](java-standalone-runtime.md#windows-package-with-caller-installed-gis) · [Linux external Spatial](linux-wsl-smoke-test.md#native-package-with-spatial-obtained-from-duckdb) · [Ubuntu GIS recovery](linux-wsl-smoke-test.md#recover-the-pinned-ubuntu-gis-packages)

## Reproducible local builds

The Windows and Linux source setup reconstructs the exact pinned Planetiler SDK JAR from public source and its checked-in ZIP recipe. Clean Windows and WSL Linux x64 source builds started with empty SDK and Maven caches and recovered the original 92,580,884 bytes and exact SHA-256 from `config/toolchain-lock.json`. A separate native Linux package build used the verified SDK and reproduced the Windows thin producer byte for byte, including its generated Maven metadata. On Windows, use `Initialize-Toolchain.ps1 -PlanetilerSdkPath PATH` with a verified local copy or set `RBT_PLANETILER_SDK_URL` for an optional mirror of the exact SDK JAR. [Dependency guide](dependencies.md) · [Toolchain lock](../config/toolchain-lock.json)

Prepare the pinned Wagyu and DuckDB Spatial libraries before local Windows verification. The 2026-12-11 source ZIP that introduced receipt-free PMTiles deep verification rebuilt the same producer JAR in a fresh directory with no Git metadata. Maven passed 488 tests and skipped 22. All seven Windows external-GIS package tests and all 81 local Node tooling tests passed in their respective qualification runs. Acquisition checks included paths longer than 260 characters and offline adoption across Windows volumes and from a read-only Windows mount into WSL ext4. Both cross-filesystem copies preserved the original SHA-256 and used zero network bytes. The destination space check rejected an excessive reserve in WSL. [Windows runtime and packaging](java-standalone-runtime.md#building-the-distribution) · [Windows runtime lock](../config/windows-runtime-lock.json)

## Country comparison

The 2026-12-10 test used Geofabrik's Monaco snapshot with a 2026-12-09 replication timestamp. Windows ran both output formats through the packaged JAR and repeated both requests to verify completed-run reuse. The five selected layers were `barrier_line`, `barrier_point`, `poi_point`, `rail_line` and `water_line`. The previous Windows build and the new Windows and WSL MBTiles were byte-identical. An independent PMTiles reader found the same 10 tile coordinates, gzip payloads, decoded vector tiles and layer schemas. Deep MBTiles validation found 918 feature instances and zero errors. The two PMTiles headers matched. Their metadata differed only in `rbt:public_render_plan_sha256`, which identifies each local plan. On both platforms, the packaged preview matched the plan written at execution byte for byte. [Geofabrik Monaco extract](https://download.geofabrik.de/europe/monaco.html) · [WSL qualification](linux-wsl-smoke-test.md)

A separate live acquisition test downloaded a newer 708,578-byte Monaco PBF and checked it against Geofabrik's MD5. An offline repeat used zero transfer bytes. Windows and WSL produced byte-identical MBTiles from the verified PBF. The previous PBF snapshot produced the same 10 compressed and decoded tiles and layer field schemas. The two snapshots differed in the OSM replication sequence and timestamp metadata. The public PMTiles deep check read 10 tiles and 918 features with zero errors on Windows and WSL. The public verifier also rejected a copy with a corrupted tile gzip header. [OSM download and verification](osm-inputs.md#download-a-pinned-snapshot) · [Country workflow](render-workflow.md#country-request)

The documented regional Overture export selected one source shard from release `2026-11-18.0` and wrote 20,588 building records. The Windows JAR imported that GeoParquet and built a combined archive from the fresh Monaco PBF. Deep validation found 10 tiles, 13,178 building features, 918 OSM features and zero errors. All 28 populated OSM tile-layer payloads matched the OSM-only archive byte for byte. [Monaco regional Overture walkthrough](build-with-your-own-sources.md#export-buildings-around-monaco)

A regional land-cover export from the same Overture release selected three shards and wrote 154 complete features whose bounding boxes overlap the processing area. The JAR retained 30 qualifying source features in its FlatGeobuf. It prepared the ABT inputs from that extract and the verified Natural Earth bathymetry. A Monaco build added `landcover_small_polygon` and `bathymetry_polygon` to the five OSM layers. Deep validation found 17 tiles, 514 land-cover features, 27 bathymetry features, 918 OSM features and zero errors. [Monaco land-cover workflow](build-with-your-own-sources.md#export-and-import-land-cover)

The standalone also discovered the published planet metadata and reused the verified Monaco download offline without transferring bytes. The documented import and country request reproduced the Monaco archive from a fresh context. The same Windows package imported the retained Stockholm regional Overture GeoParquet and rendered it alongside OSM barriers. Deep validation found 33 tiles, 41,928 features and zero errors. With NGA sources withheld, a strict Monaco request stopped and the opt-in request produced a validated partial archive. Its receipt records the OSM and Natural Earth place-label fallback and the omitted hydrographic label layer. The small Monaco download lacked relation members used by some polygon layers. The comparison qualifies the five exercised layers. This regional qualification leaves all-layer acquisition from live providers open.

The Windows JAR also acquired OurAirports and Natural Earth bathymetry from their publishers in 28,356,055 payload bytes. Fresh offline cohorts reused both downloads with zero transfer bytes. After the airport feed advanced, a separate offline cohort still verified the prior airport file and receipt. [Static acquisition and frozen cohorts](java-source-acquisition.md#static-sources)

A separate Windows regional qualification selected all 63 layers in strict NGA mode against a reference-complete Stockholm neighborhood extract and verified local auxiliary sources. Deep validation decoded 51 tiles and 44,206 feature instances across 22 populated layers with zero errors. Both formats completed, and an identical request reused the completed archive. The final Windows package matched all 51 decoded tile payloads in one pre-change run. It matched 50 of 51 in another pre-change run, with the difference confined to a single ocean polygon whose geometry varied between earlier builds.

The Linux x64 native package repeated the 63-layer Stockholm render under an 8 GiB no-swap cgroup in WSL. It first reused byte-verified prepared auxiliary data and matched the latest Windows MBTiles byte for byte. It then regenerated the regional inputs from local raw sources, including the static adapters, NGA administration, hydrography and places, and Overture and ABT preparation. The fresh-input run passed deep validation with 51 tiles, 44,206 features and 22 populated layers. It was byte-identical to the earlier Windows archive with the alternate ocean polygon. [Linux raw-source qualification](linux-wsl-smoke-test.md#full-regional-render-from-local-raw-sources)

The fresh-input run used the normal DISDI adapter workflow. A separate deep comparison rejected the historical Windows geometry fingerprint on Linux GDAL 3.12.2. The 831 point features matched exactly. Of 825 polygon features, 20 differed after normalization, while feature IDs, attributes and schema matched. The Stockholm tile comparison found no DISDI differences. Running the main JAR with the verified OSGeo GDAL 3.13.3 layout passed the historical deep check on the same raw input. This fixture measures regional DISDI parity. [Reproduce historical DISDI geometry](linux-wsl-smoke-test.md#reproduce-historical-disdi-geometry)

The Windows public render also verified the retained approved GEBCO package over the Monaco bounds at zooms 5 and 6. Both an explicit selector and the context's default selector bound all 21 GEBCO files. The GEBCO-only output matched both tile payloads and the layer schema produced by the earlier direct JAR command. The worker verified the OSM receipt and skipped the PBF as a tile source. The build reused the accepted archive and refused reuse after a qualification evidence file changed. [Bathymetry selection and verification](render-workflow.md#bathymetry-selection)

## Windows planet qualification

The Windows JAR accepted the existing 96,205,223,744-byte OSM planet dated 2026-11-30 after a full Osmium parse and matched the provider MD5 and the pinned SHA-256. Preparation regenerated the 5,086,459-row global land-cover FlatGeobuf from the 128 pinned local November Overture shards with zero transfer bytes. Global ABT preparation used that input and the 11 verified Natural Earth bathymetry bands. The three accepted GeoPackages contain 6,520 `builtup_polygon` rows, 66,330 `landcover_small_polygon` rows and 42,274 `bathymetry_polygon` rows. The matching dam index contains 498,302 targets and 877,986 envelopes. [Full source preparation](prepare-full-render.md)

The updated Windows package passed `planOnly` for all 63 layers in strict NGA mode with a rebuilt dam index bound to that exact JAR. Preflight bound 1,080 input files over the full Web Mercator world extent and selected Natural Earth bathymetry. Separate checks rejected a regional ABT receipt and dam indexes built from a different OSM snapshot or producer JAR. The accepted preview created no render work directory or tile archive. [Bathymetry selection and verification](render-workflow.md#bathymetry-selection)

The December 13–14 Windows run subsequently built the full planet from retained inputs with strict NGA, the upstream OSM tag mapping, and the qualified GEBCO tiers. The 63-layer producer wrote 96,079,083,040 bytes of direct PMTiles in 17 hours 1 minute. Deep validation independently hashed the archive and decoded all 86,494,707 addressed tiles with zero errors. Every December 9 tile address was present. The comparison checked the recovered rail and power-station cases and reviewed rendered land cover under the shipped styles. A two-worker verifier replay returned an identical audit in 1 hour 47 minutes 41 seconds, about 55 minutes shorter than the recorded serial run. This qualifies Windows planet validation from retained inputs. [Archive comparison](december-9-policy-comparison.md) · [Verification modes](render-workflow.md#output-and-recovery)

## Public source handoff

Export the reviewed commit with `git archive` for the maintained Java build. The export excludes the two private qualification files listed in `.gitattributes`. Local builds, caches and downloads live in ignored directories outside the source archive. A public Git repository should start from a reviewed source snapshot or a separately reviewed history. The existing private history still contains both qualification files. [Source export and historical reproductions](README.md)

## Licenses and release checks

Project code uses Apache 2.0, matching Planetiler. The bundle carries the project license, notices and file inventory. OSM, Overture and other geodata retain their own attribution and terms. The Linux package checks its bundled DuckDB notices against pinned inputs. The Windows and Linux native runtime reviews track the remaining supplier terms and corresponding-source work before public binary distribution. [Project license](../LICENSE) · [Notices](../NOTICE.md) · [Windows redistribution inventory](windows-runtime-redistribution.md) · [Linux redistribution inventory](linux-native-geometry-workers.md#binary-redistribution) · [Source credits](../config/source-credits.json)

Before advertising a production release, install the checksum-identified bundle on a fresh machine and verify the redistribution requirements for that exact archive. Qualify an all-layer build from fresh acquisition through offline reuse and validation, then measure the intended production scale. Qualify native runtime, resource limits and matching tile output before advertising additional platform capabilities.
