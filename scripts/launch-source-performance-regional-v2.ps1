$ErrorActionPreference = 'Stop'
$rbtIsolated = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$rbtTaskName = 'BST-RBT-SourcePerformance-20261031-v2'
$rbtWork = Join-Path $rbtIsolated 'test-output/source-performance-20261031-v1/regional-v2'
if (Get-ScheduledTask -TaskName $rbtTaskName -ErrorAction SilentlyContinue) { throw 'Fresh regional task required' }
if (Test-Path -LiteralPath (Join-Path $rbtWork 'regional-detached-launch.json')) { throw 'Regional workflow already launched' }
$rbtAction = New-ScheduledTaskAction -Execute (Join-Path $rbtIsolated '.tools/geo/python.exe') -Argument "-X utf8 `"$rbtIsolated/scripts/run-source-performance-detached-v2.py`"" -WorkingDirectory $rbtIsolated
$rbtSettings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -Hidden -MultipleInstances IgnoreNew
$rbtPrincipal = New-ScheduledTaskPrincipal -UserId ([Security.Principal.WindowsIdentity]::GetCurrent().Name) -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName $rbtTaskName -Action $rbtAction -Settings $rbtSettings -Principal $rbtPrincipal -Description 'Full-production-core regional performance controls, serialized after active planet; no planet launch' | Out-Null
Export-ScheduledTask -TaskName $rbtTaskName | Set-Content -LiteralPath (Join-Path $rbtWork 'regional-scheduled-task.xml') -Encoding utf8
Start-ScheduledTask -TaskName $rbtTaskName
Get-ScheduledTask -TaskName $rbtTaskName | Select-Object TaskName,State
