# Run bounded fixture tests with native macOS Java in a fresh checkout.
param(
    [Parameter(Mandatory)][string]$WorkRoot,
    [ValidateSet('arm64','x86_64')][string]$ExpectedArchitecture,
    [string]$PlanetilerSdkPath,
    [uri]$PlanetilerSdkUrl = $env:RBT_PLANETILER_SDK_URL
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (-not $IsMacOS) { throw 'These qualification tests require a native macOS runner.' }
$architecture = (& uname -m).Trim()
if (($ExpectedArchitecture -and $architecture -cne $ExpectedArchitecture) -or $architecture -cnotin @('arm64','x86_64')) {
    throw "Unexpected macOS architecture $architecture."
}
$PSNativeCommandUseErrorActionPreference = $false
$translated = & sysctl -n sysctl.proc_translated 2>$null
$PSNativeCommandUseErrorActionPreference = $true
if ($translated -eq '1') { throw 'Run this qualification with a native shell outside Rosetta.' }

$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$toolchain = Get-Content -LiteralPath "$repo/config/toolchain-lock.json" -Raw | ConvertFrom-Json
$duckdb = (Get-Content -LiteralPath "$repo/config/linux-standalone-runtime.json" -Raw | ConvertFrom-Json).duckdbJdbc
[xml]$pom = Get-Content -LiteralPath "$repo/pom.xml" -Raw
if ($pom.project.properties.'duckdb.version' -ne $duckdb.version) { throw 'DuckDB JDBC version differs from the runtime pin.' }
$sdk = $toolchain.tools | Where-Object id -eq planetiler
$maven = $toolchain.tools | Where-Object id -eq maven
$jdkVersion = ($toolchain.tools | Where-Object id -eq jdk).version
if ($jdkVersion -ne '25.0.4.1+1') { throw 'Update the macOS JDK hashes to the current toolchain lock.' }
$jdk = switch -CaseSensitive ($architecture) {
    'arm64' { @{ arch = 'aarch64'; bytes = 136355078; sha256 = '61979887f7506a24a57439ff99adb8b3a7fc89977d9cfe3b8984f58a981b7b9d' } }
    'x86_64' { @{ arch = 'x64'; bytes = 120256199; sha256 = 'e6229d9504f7922053ab31821b9e6bee8761daf7b026a3476d1a027563009880' } }
}
$jdkArchive = "OpenJDK25U-jdk_$($jdk.arch)_mac_hotspot_25.0.4.1_1.tar.gz"
$jdkUrl = "https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.4.1%2B1/$jdkArchive"

if ($PlanetilerSdkPath) {
    $PlanetilerSdkPath = (Resolve-Path -LiteralPath $PlanetilerSdkPath).Path
} elseif (-not $PlanetilerSdkUrl -or -not $PlanetilerSdkUrl.IsAbsoluteUri -or $PlanetilerSdkUrl.Scheme -ne 'https' -or $PlanetilerSdkUrl.UserInfo) {
    throw 'Set RBT_PLANETILER_SDK_URL to an approved HTTPS mirror of the exact Planetiler SDK or pass -PlanetilerSdkPath.'
}
$work = [IO.Path]::GetFullPath($WorkRoot)
if ((Test-Path -LiteralPath $work) -or (Test-Path -LiteralPath "$repo/target")) {
    throw 'Use a fresh scratch path and a checkout without a target directory.'
}
& git -C $repo check-ignore -q -- target/
New-Item -ItemType Directory -Path $work | Out-Null
if ([IO.DriveInfo]::new($work).AvailableFreeSpace -lt 4GB) { throw 'macOS fixture qualification requires 4 GiB free.' }

function Assert-PinnedFile([string]$Path, [string]$Hash, [string]$Algorithm = 'SHA256', [long]$Length = 0) {
    if (($Length -and (Get-Item -LiteralPath $Path).Length -ne $Length) -or
        (Get-FileHash -LiteralPath $Path -Algorithm $Algorithm).Hash -ne $Hash) {
        throw "Pinned asset size or checksum differs for $(Split-Path -Leaf $Path)."
    }
}

function Save-BoundedAsset([uri]$Uri, [string]$Path, [long]$Limit) {
    $curl = (Get-Command curl -CommandType Application).Source
    & $curl --disable --fail --location --silent --show-error --retry 3 --connect-timeout 30 --max-time 300 `
        --max-filesize $Limit --proto '=https' --proto-redir '=https' --output $Path -- $Uri.AbsoluteUri
}

$jdkDownload = Join-Path $work $jdkArchive
$mavenDownload = Join-Path $work $maven.archive
$sdkDownload = Join-Path $work $sdk.archive
try {
    if (-not $PlanetilerSdkPath) {
        Save-BoundedAsset $PlanetilerSdkUrl $sdkDownload $sdk.bytes
        $PlanetilerSdkPath = $sdkDownload
    }
    Assert-PinnedFile $PlanetilerSdkPath $sdk.sha256 -Length $sdk.bytes
    Save-BoundedAsset $jdkUrl $jdkDownload $jdk.bytes
    Assert-PinnedFile $jdkDownload $jdk.sha256 -Length $jdk.bytes
    Save-BoundedAsset $maven.url $mavenDownload $maven.bytes
    Assert-PinnedFile $mavenDownload $maven.sha512 -Algorithm SHA512 -Length $maven.bytes

    & tar -xzf $jdkDownload -C $work
    & unzip -q $mavenDownload -d $work
    $java = @(Get-ChildItem -LiteralPath $work -Directory | Where-Object Name -Like 'jdk-*')
    if ($java.Count -ne 1) { throw 'Expected one pinned Temurin JDK directory.' }
    $env:JAVA_HOME = "$($java[0].FullName)/Contents/Home"
    $env:MAVEN_OPTS = '-Xmx1g --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED'
    $properties = & "$env:JAVA_HOME/bin/java" -XshowSettings:properties -version 2>&1
    $jvmArchitecture = if ($architecture -eq 'arm64') { 'aarch64' } else { '(x86_64|amd64)' }
    if (-not ($properties -match "^\s*os\.arch = $jvmArchitecture\s*$")) { throw 'JVM architecture differs from the native host.' }
    $mavenCommand = "$work/apache-maven-$($maven.version)/bin/mvn"
    & $mavenCommand --version

    $repository = "$work/maven-repository"
    $duckdbRelative = "org/duckdb/duckdb_jdbc/$($duckdb.version)/duckdb_jdbc-$($duckdb.version).jar"
    $duckdbJar = "$repository/$duckdbRelative"
    New-Item -ItemType Directory -Path (Split-Path -Parent $duckdbJar) -Force | Out-Null
    Save-BoundedAsset "https://repo.maven.apache.org/maven2/$duckdbRelative" $duckdbJar 128MB
    Assert-PinnedFile $duckdbJar $duckdb.sha256

    Push-Location $repo
    try {
        & $mavenCommand -B -ntp "-Dmaven.repo.local=$repository" org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file `
            "-Dfile=$PlanetilerSdkPath" '-DgroupId=org.releasablebasemaptiles.pinned' '-DartifactId=planetiler-runtime' `
            "-Dversion=$($sdk.version)" '-Dpackaging=jar' '-DgeneratePom=true'
        & "$repo/scripts/Prepare-PlanetilerPatch-v3.ps1"
        $tests = 'ArchiveIntegrationTest#completeBoundaryRelationBuildsFromARealPbf+realPipelinePreservesContractAndExtentAcrossZooms,RegionalBuildingImportTest,PublicRenderTest,DistributionRuntimeTest'
        & $mavenCommand -B -ntp "-Dmaven.repo.local=$repository" "-Dtest=$tests" '-Dsurefire.failIfNoSpecifiedTests=true' test
        Assert-PinnedFile $duckdbJar $duckdb.sha256
        [xml]$renderTests = Get-Content -LiteralPath "$repo/target/surefire-reports/TEST-org.releasablebasemaptiles.rbt.PublicRenderTest.xml" -Raw
        $guard = $renderTests.testsuite.testcase | Where-Object name -eq macOsCanPlanButRejectsProductionBeforeLaunchingTheWorker
        if (-not $guard -or $null -ne $guard.skipped) { throw 'The macOS managed render admission test did not run.' }
    } finally { Pop-Location }
} finally {
    foreach ($archive in @($jdkDownload,$mavenDownload,$sdkDownload)) {
        if (Test-Path -LiteralPath $archive -PathType Leaf) { Remove-Item -LiteralPath $archive }
    }
}
