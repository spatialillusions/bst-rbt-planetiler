param([Parameter(Mandatory=$true)][string]$Archive,[string]$Report)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
if (-not $Report) { $Report = "test-output/validation/$([IO.Path]::GetFileName($Archive)).json" }
$artifact = "$rbtRepoRoot/target/planetiler-rbt-0.1.0-SNAPSHOT.jar"
if (-not (Test-Path -LiteralPath $artifact)) { throw 'Run scripts/Build.ps1 first' }
$directory = "$rbtRepoRoot/.tools/rbt-run-artifacts"
[IO.Directory]::CreateDirectory($directory) | Out-Null
$snapshot = "$directory/validation-$([Guid]::NewGuid()).jar"
Copy-Item -LiteralPath $artifact -Destination $snapshot
Push-Location $rbtRepoRoot
try {
    & java -Xmx2g --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED -cp "$snapshot;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar" org.releasablebasemaptiles.rbt.ValidateArchive $Archive $Report
    if ($LASTEXITCODE) { throw 'Full archive validation failed' }
} finally { Pop-Location; Remove-Item -LiteralPath $snapshot }
exit 0
