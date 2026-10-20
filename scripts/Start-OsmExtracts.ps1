param([switch]$Refresh)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$directory = "$repo/test-data/download-logs"
[IO.Directory]::CreateDirectory($directory) | Out-Null
$record = "$directory/osm-extract-run.json"
if (Test-Path -LiteralPath $record) {
    $previous = Get-Content -LiteralPath $record -Raw | ConvertFrom-Json
    $existing = Get-CimInstance Win32_Process -Filter "ProcessId = $($previous.pid)"
    if ($existing -and $existing.CommandLine.Contains('New-OsmExtracts.ps1')) { Write-Output "Extraction already running: PID $($previous.pid)"; exit 0 }
}
$stamp = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')
$log = "$directory/osm-extract-$stamp.log"
$errors = "$directory/osm-extract-$stamp.errors.log"
$arguments = @('-NoProfile','-ExecutionPolicy','Bypass','-File','scripts/New-OsmExtracts.ps1')
if ($Refresh) { $arguments += '-Refresh' }
$process = Start-Process -FilePath 'powershell.exe' -ArgumentList $arguments -WorkingDirectory $repo -WindowStyle Hidden -PassThru -RedirectStandardOutput $log -RedirectStandardError $errors
[ordered]@{ pid = $process.Id; startedUtc = [DateTime]::UtcNow.ToString('o'); log = $log; errors = $errors } | ConvertTo-Json | Set-Content -LiteralPath $record -Encoding UTF8
Write-Output "Started relation-complete extraction: PID $($process.Id)"
