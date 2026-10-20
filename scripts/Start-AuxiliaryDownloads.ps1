param([int]$Concurrency = 4)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$logs = "$repo/test-data/download-logs"
New-Item -ItemType Directory -Force $logs | Out-Null
try { $lock = [IO.File]::Open("$logs/download.lock", 'OpenOrCreate', 'ReadWrite', 'None'); $lock.Dispose() }
catch { throw 'Downloads are already running; inspect test-data/download-logs and source sidecars' }
$stamp = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')
$stdout = "$logs/run-$stamp.log"
$stderr = "$logs/run-$stamp.errors.log"
$args = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSScriptRoot/Get-AuxiliarySources.ps1`"", '-Concurrency', $Concurrency)
$process = Start-Process -FilePath powershell.exe -ArgumentList $args -WindowStyle Hidden -PassThru -RedirectStandardOutput $stdout -RedirectStandardError $stderr
$run = [ordered]@{ pid = $process.Id; startedUtc = [DateTime]::UtcNow.ToString('o'); log = $stdout; errors = $stderr }
$run | ConvertTo-Json | Set-Content -LiteralPath "$logs/current-run.json" -Encoding UTF8
$run | ConvertTo-Json
