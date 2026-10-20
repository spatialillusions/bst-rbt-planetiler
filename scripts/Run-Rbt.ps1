param([Parameter(ValueFromRemainingArguments=$true)][string[]]$ProfileArguments)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
Push-Location $rbtRepoRoot
try {
    if (-not (Test-Path target/classes/org/releasablebasemaptiles/rbt/RbtMain.class)) { throw 'Run scripts/Build.ps1 first' }
    $memory = if ($env:RBT_HEAP) { $env:RBT_HEAP } else { '8g' }
    & java "-Xmx$memory" --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED -cp 'target/classes;.tools/planetiler/planetiler-d88cf89.jar' org.releasablebasemaptiles.rbt.RbtMain @ProfileArguments
    if ($LASTEXITCODE) { throw 'RBT generation failed' }
} finally { Pop-Location }
exit 0
