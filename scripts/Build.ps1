param([switch]$SkipTests)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$env:MAVEN_OPTS = "$env:MAVEN_OPTS --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED"
Push-Location $rbtRepoRoot
try {
    $runtime = '.tools/planetiler/planetiler-d88cf89.jar'
    $lock = Get-Content config/toolchain-lock.json -Raw | ConvertFrom-Json
    $expected = ($lock.tools | Where-Object id -eq planetiler).sha256
    if ((Get-FileHash $runtime -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) { throw 'Pinned Planetiler checksum mismatch' }
    $repository = [IO.Path]::GetFullPath('.tools/maven-repository')
    $artifact = "$repository/org/releasablebasemaptiles/pinned/planetiler-runtime/$($lock.planetilerCommit)/planetiler-runtime-$($lock.planetilerCommit).jar"
    if (-not (Test-Path -LiteralPath $artifact)) {
        & mvn.cmd -B "-Dmaven.repo.local=$repository" org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file "-Dfile=$runtime" '-DgroupId=org.releasablebasemaptiles.pinned' '-DartifactId=planetiler-runtime' "-Dversion=$($lock.planetilerCommit)" '-Dpackaging=jar' '-DgeneratePom=true'
        if ($LASTEXITCODE) { throw 'Could not install pinned runtime' }
    }
    & "$PSScriptRoot/Prepare-PlanetilerPatch.ps1"
    if ($SkipTests) { & mvn.cmd -B "-Dmaven.repo.local=$repository" '-DskipTests' package }
    else { & mvn.cmd -B "-Dmaven.repo.local=$repository" verify }
    if ($LASTEXITCODE) { throw 'Build or tests failed' }
} finally { Pop-Location }
exit 0
