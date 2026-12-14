# Qualify a published standalone bundle and assemble a local release candidate.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$BundleDirectory,
    [Parameter(Mandatory)][string]$OutputDirectory,
    [string]$PythonExe = $env:RBT_PYTHON,
    [string]$DuckDbJdbcJar
)
$ErrorActionPreference = 'Stop'
if (-not $IsWindows -or [Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64') {
    throw 'Windows x64 is required to qualify the standalone bundle.'
}
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
. "$PSScriptRoot/Resolve-SharedJava.ps1"

function Get-PhysicalItem([string]$Path) {
    $item = Get-Item -LiteralPath $Path -Force
    for ($parent = $item; $parent; $parent = if ($parent -is [IO.FileInfo]) { $parent.Directory } else { $parent.Parent }) {
        if ($parent.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Path traverses a reparse point: $Path" }
    }
    return $item
}

$bundle = Get-PhysicalItem $BundleDirectory
if (-not $bundle.PSIsContainer) { throw 'A standalone bundle directory is required.' }
$output = [IO.Path]::GetFullPath($OutputDirectory, (Get-Location).ProviderPath)
$parent = Get-PhysicalItem (Split-Path -Parent $output)
if (-not $parent.PSIsContainer -or (Test-Path -LiteralPath $output) -or
    $output.StartsWith(($bundle.FullName.TrimEnd('\') + '\'), [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Use a fresh output directory with an existing parent outside the bundle.'
}

$manifestFile = Get-PhysicalItem (Join-Path $bundle.FullName 'distribution.json')
$manifestBytes = [IO.File]::ReadAllBytes($manifestFile.FullName)
$manifestSha = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($manifestBytes))
$distribution = [Text.Encoding]::UTF8.GetString($manifestBytes).TrimStart([char]0xFEFF) | ConvertFrom-Json
if ($distribution.schema -ne 'bst.java-rbt-distribution/v1' -or $distribution.platform -ne 'windows-x86_64' -or
    $distribution.entrypoint -cne 'planetiler-rbt.jar' -or $distribution.python_runtime_required -ne $false) {
    throw 'Only the Windows x64 standalone distribution manifest is supported.'
}
$inventory = [Collections.Generic.Dictionary[string, object]]::new([StringComparer]::OrdinalIgnoreCase)
$inventory.Add('distribution.json', $null)
$archiveBytes = $manifestBytes.Length
foreach ($file in $distribution.files) {
    [string]$path = $file.path
    foreach ($segment in $path.Split('/')) {
        if (-not $segment -or $segment.EndsWith('.') -or $segment.EndsWith(' ') -or
            $segment.IndexOfAny([IO.Path]::GetInvalidFileNameChars()) -ge 0) {
            throw "Invalid distribution path: $path"
        }
    }
    if ($inventory.ContainsKey($path) -or $file.bytes -isnot [long] -or $file.bytes -lt 0 -or
        $file.sha256 -cnotmatch '^[0-9a-f]{64}$') {
        throw "Invalid or repeated distribution file: $path"
    }
    $inventory.Add($path, $file)
    $archiveBytes += $file.bytes
}
$lock = Get-Content -LiteralPath (Join-Path $repo 'config/toolchain-lock.json') -Raw | ConvertFrom-Json
$sdkPin = $lock.tools | Where-Object id -eq planetiler
$sdk = $inventory['lib/planetiler-sdk.jar']
if (-not $inventory.ContainsKey($distribution.entrypoint) -or $sdk.bytes -ne $sdkPin.bytes -or $sdk.sha256 -ne $sdkPin.sha256) {
    throw 'Distribution entrypoint or Planetiler SDK pin differs.'
}
if ([IO.DriveInfo]::new([IO.Path]::GetPathRoot($output)).AvailableFreeSpace -lt $archiveBytes + 1GB) {
    throw 'Allow space for the archive plus 1 GiB of free disk reserve.'
}

$pom = [xml](Get-Content -LiteralPath (Join-Path $repo 'pom.xml') -Raw)
$duckdbVersion = $pom.project.properties.'duckdb.version'
if (-not $DuckDbJdbcJar) {
    $DuckDbJdbcJar = Join-Path $repo ".tools/maven-repository/org/duckdb/duckdb_jdbc/$duckdbVersion/duckdb_jdbc-$duckdbVersion.jar"
}
if (-not $PythonExe) { $PythonExe = (Get-Command python.exe -CommandType Application | Select-Object -First 1).Source }
$python = (Resolve-Path -LiteralPath $PythonExe).Path
$jdbc = (Resolve-Path -LiteralPath $DuckDbJdbcJar).Path
$java = Resolve-SharedJava
if (-not $java) { throw 'Install Eclipse Temurin 25.0.4.1+1 or set JDK25_HOME to that installation.' }

$testEnvironment = @{
    JAVA_HOME = Split-Path (Split-Path $java)
    PATH = "$env:SystemRoot/System32;$env:SystemRoot"
    RBT_DUCKDB_UPSTREAM_TEST_JAR = $jdbc
    RBT_PREPARATION_DIST_TEST = $bundle.FullName
    RBT_STANDALONE_DIST_TEST = $bundle.FullName
    GDAL_DATA = $null; PROJ_DATA = $null; PROJ_NETWORK = $null; RBT_PYTHON = $null
    RBT_GEODESIC_CONFIG = $null; PYTHONPATH = $null; JAVA_TOOL_OPTIONS = $null
    RBT_WINDOWS_GIS_ROOT = $null
    JDK_JAVA_OPTIONS = $null; _JAVA_OPTIONS = $null
}
$previous = @{}
try {
    foreach ($name in $testEnvironment.Keys) {
        $previous[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        [Environment]::SetEnvironmentVariable($name, $testEnvironment[$name], 'Process')
    }
    & $python -B -m unittest discover -s (Join-Path $repo 'test/tooling') -p test_java_distribution.py -v
    if ($LASTEXITCODE) { throw 'Windows standalone qualification failed.' }
} finally {
    foreach ($name in $previous.Keys) { [Environment]::SetEnvironmentVariable($name, $previous[$name], 'Process') }
}
if ((Get-FileHash -LiteralPath $manifestFile.FullName -Algorithm SHA256).Hash -ne $manifestSha) {
    throw 'Distribution manifest changed during standalone qualification.'
}

[string[]]$paths = $inventory.Keys
[Array]::Sort($paths, [StringComparer]::Ordinal)
$archiveDate = [DateTimeOffset]::Parse($pom.project.properties.'project.build.outputTimestamp', [Globalization.CultureInfo]::InvariantCulture)
$stage = Join-Path $parent.FullName ('.rbt-windows-release-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stage | Out-Null
$name = if ($distribution.runtime.gis -eq 'external') { 'planetiler-rbt-windows-x64-external-gis.zip' } else { 'planetiler-rbt-windows-x64.zip' }
$archive = Join-Path $stage $name
try {
    $stream = [IO.File]::Open($archive, [IO.FileMode]::CreateNew, [IO.FileAccess]::Write, [IO.FileShare]::None)
    try {
        $zip = [IO.Compression.ZipArchive]::new($stream, [IO.Compression.ZipArchiveMode]::Create, $true)
        try {
            foreach ($path in $paths) {
                $entry = $zip.CreateEntry($path, [IO.Compression.CompressionLevel]::Optimal)
                $entry.LastWriteTime = $archiveDate
                $entryStream = $entry.Open()
                try {
                    if ($path -ceq 'distribution.json') {
                        $entryStream.Write($manifestBytes, 0, $manifestBytes.Length)
                    } else {
                        $source = Get-PhysicalItem (Join-Path $bundle.FullName $path)
                        $inputFile = [IO.File]::OpenRead($source.FullName)
                        try {
                            $expected = $inventory[$path]
                            $sha = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($inputFile))
                            if ($inputFile.Length -ne $expected.bytes -or $sha -ne $expected.sha256) {
                                throw "Distribution content differs from its manifest: $path"
                            }
                            $inputFile.Position = 0
                            $inputFile.CopyTo($entryStream)
                        } finally { $inputFile.Dispose() }
                    }
                } finally { $entryStream.Dispose() }
            }
        } finally { $zip.Dispose() }
    } finally { $stream.Dispose() }
    $hash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()
    [IO.File]::WriteAllText("$archive.sha256", "$hash  $name`n", [Text.Encoding]::ASCII)
    [IO.Directory]::Move($stage, $output)
} finally {
    if ([IO.Directory]::Exists($stage)) {
        $scratch = Get-PhysicalItem $stage
        if ($scratch.FullName -ne $stage -or $scratch.Parent.FullName -ne $parent.FullName) {
            throw 'Unexpected release staging path.'
        }
        foreach ($candidate in @($archive, "$archive.sha256")) {
            if (Test-Path -LiteralPath $candidate) {
                $file = Get-PhysicalItem $candidate
                if ($file.FullName -ne $candidate -or $file.DirectoryName -ne $stage) { throw 'Unexpected staging file.' }
                [IO.File]::Delete($candidate)
            }
        }
        [IO.Directory]::Delete($stage)
    }
}
Write-Output "Qualified $output\$name"
