param([switch]$SkipTests,[switch]$Offline,[string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$env:MAVEN_OPTS = "$env:MAVEN_OPTS --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED"
Push-Location $rbtRepoRoot
try {
    $lock = Get-Content -LiteralPath 'config/toolchain-lock.json' -Raw | ConvertFrom-Json
    $sdk = $lock.tools | Where-Object id -eq planetiler
    $runtime = Join-Path $rbtRepoRoot ".tools/planetiler/$($sdk.archive)"
    if (-not (Test-Path -LiteralPath $runtime -PathType Leaf)) {
        if ($Offline) { throw 'Initialize the pinned Planetiler SDK before building offline.' }
        & "$PSScriptRoot/Initialize-Toolchain.ps1"
    }
    if ((Get-FileHash -LiteralPath $runtime -Algorithm SHA256).Hash -ne $sdk.sha256) { throw 'Pinned Planetiler SDK checksum mismatch. Run Initialize-Toolchain.ps1 with the original SDK.' }
    $repository = Join-Path $rbtRepoRoot '.tools/maven-repository'
    $rbtMavenArguments = @('-B',"-Dmaven.repo.local=$repository")
    if ($Offline) { $rbtMavenArguments += '--offline' }
    $artifact = "$repository/org/releasablebasemaptiles/pinned/planetiler-runtime/$($lock.planetilerCommit)/planetiler-runtime-$($lock.planetilerCommit).jar"
    if (-not (Test-Path -LiteralPath $artifact -PathType Leaf) -or
        (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash -ne $sdk.sha256) {
        & mvn.cmd @rbtMavenArguments org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file "-Dfile=$runtime" '-DgroupId=org.releasablebasemaptiles.pinned' '-DartifactId=planetiler-runtime' "-Dversion=$($lock.planetilerCommit)" '-Dpackaging=jar' '-DgeneratePom=true'
        if ($LASTEXITCODE) { throw 'Could not install pinned runtime' }
    }
    if ($OutputDirectory) {
        $rbtBuildOutput = [IO.Path]::GetFullPath($OutputDirectory)
        if (Test-Path -LiteralPath $rbtBuildOutput) { throw 'Use a fresh build output directory beneath test-output' }
        # The overlay preparer validates the generated destination and its ancestors.
        & "$PSScriptRoot/Prepare-PlanetilerPatch-v3.ps1" -OutputDirectory "$rbtBuildOutput/generated-sources/planetiler-overlay"
        $rbtMavenArguments += "-Drbt.build.directory=$rbtBuildOutput"
    } else { & "$PSScriptRoot/Prepare-PlanetilerPatch-v3.ps1" }
    if ($SkipTests) { & mvn.cmd @rbtMavenArguments '-DskipTests' package }
    else { & mvn.cmd @rbtMavenArguments verify }
    if ($LASTEXITCODE) { throw 'Build or tests failed' }
    if (-not $OutputDirectory) { & "$PSScriptRoot/Publish-Dist.ps1" }
} finally { Pop-Location }
exit 0
