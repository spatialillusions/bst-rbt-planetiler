param([ValidateSet('reference','candidate')][string]$Side = 'candidate', [string]$Directory = 'test-output/comparisons/current')
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$metadata = "$rbtRepoRoot/$Directory/$Side/server-run.json"
if (-not (Test-Path -LiteralPath $metadata)) { Write-Output 'No recorded server'; exit 0 }
$run = Get-Content -LiteralPath $metadata -Raw | ConvertFrom-Json
$process = Get-CimInstance Win32_Process -Filter "ProcessId = $($run.pid)"
if (-not $process) { Write-Output 'Recorded server is not running'; exit 0 }
if ($process.Name -ne 'node.exe' -or -not $process.CommandLine.Contains('tileserver-gl') -or -not $process.CommandLine.Contains($run.config)) {
    throw 'Recorded PID does not match the intended comparison server; no process was stopped'
}
$managed = Get-Process -Id $run.pid
Stop-Process -Id $run.pid
if (-not $managed.WaitForExit(10000)) { throw 'Comparison server did not stop within 10 seconds' }
Write-Output "STOPPED $Side PID $($run.pid)"
