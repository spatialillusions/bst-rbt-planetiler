$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$directory = "$repo/test-data/download-logs"
[IO.Directory]::CreateDirectory($directory) | Out-Null
$record = "$directory/nga-rest-run.json"
if (Test-Path -LiteralPath $record) {
    $previous = Get-Content -LiteralPath $record -Raw | ConvertFrom-Json
    $existing = Get-CimInstance Win32_Process -Filter "ProcessId = $($previous.pid)"
    if ($existing -and $existing.CommandLine.Contains('get-nga-rest.py')) { Write-Output "NGA downloader already running: PID $($previous.pid)"; exit 0 }
}
$stamp = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')
$log = "$directory/nga-rest-$stamp.log"
$errors = "$directory/nga-rest-$stamp.errors.log"
$process = Start-Process -FilePath "$repo/.tools/geo/python.exe" -ArgumentList @('-u', 'scripts/get-nga-rest.py') -WorkingDirectory $repo -WindowStyle Hidden -PassThru -RedirectStandardOutput $log -RedirectStandardError $errors
[ordered]@{ pid = $process.Id; startedUtc = [DateTime]::UtcNow.ToString('o'); log = $log; errors = $errors } | ConvertTo-Json | Set-Content -LiteralPath $record -Encoding UTF8
Write-Output "Started NGA REST acquisition: PID $($process.Id)"
