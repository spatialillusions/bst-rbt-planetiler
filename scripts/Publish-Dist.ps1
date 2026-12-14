# Publish this repository's completed build for downstream consumers.
param([string]$BuildDirectory, [string]$MavenRepository, [string]$DestinationDirectory)
$ErrorActionPreference = 'Stop'
$producerRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
if (-not $BuildDirectory) { $BuildDirectory = Join-Path $producerRoot 'target' }
if (-not $MavenRepository) { $MavenRepository = Join-Path $producerRoot '.tools/maven-repository' }
$source = Join-Path $BuildDirectory 'planetiler-rbt-0.1.0-SNAPSHOT.jar'
$destination = if ($DestinationDirectory) { [IO.Path]::GetFullPath($DestinationDirectory) } else { Join-Path $producerRoot 'dist' }
$producerDistRoot = (Join-Path $producerRoot 'dist').TrimEnd('\')
if (-not ($destination.Equals($producerDistRoot, [StringComparison]::OrdinalIgnoreCase) -or $destination.StartsWith($producerDistRoot+'\', [StringComparison]::OrdinalIgnoreCase))) {
    throw 'Publish compiled artifacts beneath this producer repository dist directory.'
}
if (-not (Test-Path -LiteralPath $source -PathType Leaf)) { throw 'Build the producer before publishing dist.' }
$producerPom = [xml](Get-Content -LiteralPath (Join-Path $producerRoot 'pom.xml') -Raw)
$producerDuckdbVersion = $producerPom.project.properties.'duckdb.version'
$producerDuckdbSource = Join-Path $MavenRepository "org/duckdb/duckdb_jdbc/$producerDuckdbVersion/duckdb_jdbc-$producerDuckdbVersion.jar"
if (-not (Test-Path -LiteralPath $producerDuckdbSource -PathType Leaf)) { throw 'Build the pinned DuckDB JDBC dependency before publishing dist.' }
New-Item -ItemType Directory -Path $destination -Force | Out-Null
$producerLibraryDirectory = Join-Path $destination 'lib'
New-Item -ItemType Directory -Path $producerLibraryDirectory -Force | Out-Null
$producerDuckdbDestination = Join-Path $producerLibraryDirectory "duckdb_jdbc-$producerDuckdbVersion-classes.jar"
Copy-Item -LiteralPath $producerDuckdbSource -Destination $producerDuckdbDestination -Force
$producerNativeDirectory = Join-Path $destination 'native'
New-Item -ItemType Directory -Path $producerNativeDirectory -Force | Out-Null
$producerDuckdbNative = Join-Path $producerNativeDirectory 'duckdb_java.dll'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$producerDuckdbArchive = [IO.Compression.ZipFile]::OpenRead($producerDuckdbSource)
try {
    $producerDuckdbEntry = $producerDuckdbArchive.GetEntry('libduckdb_java.so_windows_amd64')
    if (-not $producerDuckdbEntry) { throw 'Pinned JDBC artifact lacks its Windows native library.' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($producerDuckdbEntry, $producerDuckdbNative, $true)
} finally { $producerDuckdbArchive.Dispose() }
$producerDuckdbClasses = [IO.Compression.ZipFile]::Open($producerDuckdbDestination, [IO.Compression.ZipArchiveMode]::Update)
try {
    # The vendor loader always unpacks bundled natives before trying loadLibrary.
    # Ship unchanged Java classes with the separately pinned native library.
    $producerBundledNatives = @($producerDuckdbClasses.Entries | Where-Object FullName -Like 'libduckdb_java.so_*')
    foreach ($producerBundledNative in $producerBundledNatives) { $producerBundledNative.Delete() }
} finally { $producerDuckdbClasses.Dispose() }
$artifactPath = Join-Path $destination 'planetiler-rbt.jar'
Copy-Item -LiteralPath $source -Destination $artifactPath -Force
$revision = $null
$dirty = $null
if (Test-Path -LiteralPath (Join-Path $producerRoot '.git')) {
    $revision = & git -C $producerRoot rev-parse HEAD
    if ($LASTEXITCODE) { throw 'Cannot identify the producer source revision.' }
    $dirty = [bool](& git -C $producerRoot status --porcelain --untracked-files=normal)
}
$producerBuildMetadata = [ordered]@{
    source_preparation = 'bst.java-source-preparation/v1'
    artifact = 'planetiler-rbt.jar'
    sha256 = (Get-FileHash -LiteralPath $artifactPath -Algorithm SHA256).Hash.ToLowerInvariant()
    bytes = (Get-Item -LiteralPath $artifactPath).Length
    source_revision = $revision
    source_has_uncommitted_changes = $dirty
    dependencies = @([ordered]@{
        artifact = "lib/duckdb_jdbc-$producerDuckdbVersion-classes.jar"
        coordinates = "org.duckdb:duckdb_jdbc:$producerDuckdbVersion"
        packaging = 'unchanged-classes-with-external-native-library'
        upstream_sha256 = (Get-FileHash -LiteralPath $producerDuckdbSource -Algorithm SHA256).Hash.ToLowerInvariant()
        sha256 = (Get-FileHash -LiteralPath $producerDuckdbDestination -Algorithm SHA256).Hash.ToLowerInvariant()
        bytes = (Get-Item -LiteralPath $producerDuckdbDestination).Length
    }, [ordered]@{
        artifact = 'native/duckdb_java.dll'
        origin = "org.duckdb:duckdb_jdbc:$producerDuckdbVersion/libduckdb_java.so_windows_amd64"
        sha256 = (Get-FileHash -LiteralPath $producerDuckdbNative -Algorithm SHA256).Hash.ToLowerInvariant()
        bytes = (Get-Item -LiteralPath $producerDuckdbNative).Length
    })
}
$producerBuildMetadata | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $destination 'planetiler-rbt.jar.build.json') -Encoding utf8
