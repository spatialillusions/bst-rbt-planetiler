param()
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
Push-Location $rbtRepoRoot
try {
    & java -cp "$rbtRepoRoot/target/classes;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar" org.releasablebasemaptiles.rbt.ExportAreaRules --check
    if ($LASTEXITCODE) { throw 'Build/regenerate the OSM extraction rules first' }
} finally { Pop-Location }
$logs = "$rbtRepoRoot/test-data/download-logs"
[IO.Directory]::CreateDirectory($logs) | Out-Null
$record = "$logs/global-places-run.json"
if (Test-Path -LiteralPath $record) {
    $previous = Get-Content -LiteralPath $record -Raw | ConvertFrom-Json
    $existing = Get-CimInstance Win32_Process -Filter "ProcessId = $($previous.pid)"
    if ($existing -and $existing.CommandLine.Contains('prepare-global-places.py')) { Write-Output "Global place filtering already running: PID $($previous.pid)"; exit 0 }
}
$stamp = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')
$log = "$logs/global-places-$stamp.log"
$errors = "$logs/global-places-$stamp.errors.log"
$arguments = @("`"$PSScriptRoot/prepare-global-places.py`"")
$process = Start-Process -FilePath "$rbtRepoRoot/.tools/geo/python.exe" -ArgumentList $arguments -WorkingDirectory $rbtRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $log -RedirectStandardError $errors
[ordered]@{ pid=$process.Id; startedUtc=[DateTime]::UtcNow.ToString('o'); log=$log; errors=$errors } | ConvertTo-Json | Set-Content -LiteralPath $record -Encoding UTF8
Write-Output "Started global place/island preparation: PID $($process.Id)"
