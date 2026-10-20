param([string]$RunId = ('run-' + [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')), [Parameter(ValueFromRemainingArguments=$true)][string[]]$ProfileArguments)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
if ($RunId -notmatch '^[A-Za-z0-9_-]+$') { throw 'RunId must contain only letters, digits, underscores and hyphens' }
if (@($ProfileArguments | Where-Object { $_ -match '["\r\n]' -or $_ -match '^--tmpdir(=|$)' }).Count) { throw 'The measurement wrapper owns tmpdir; arguments must not contain quotes or newlines' }
$runRoot = "$rbtRepoRoot/test-output/performance/$RunId"
if (Test-Path -LiteralPath $runRoot) { throw 'Choose a fresh measurement RunId; existing evidence is preserved' }
[IO.Directory]::CreateDirectory($runRoot) | Out-Null
$temporary = "$runRoot/planetiler"
$arguments = @('-NoProfile','-ExecutionPolicy','Bypass','-File',"`"$PSScriptRoot/Run-Rbt.ps1`"") + @($ProfileArguments | ForEach-Object { "`"$_`"" }) + @("`"--tmpdir=$temporary`"")
$started = [DateTime]::UtcNow
$stopwatch = [Diagnostics.Stopwatch]::StartNew()
$process = Start-Process -FilePath "$PSHOME/powershell.exe" -ArgumentList $arguments -WorkingDirectory $rbtRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput "$runRoot/stdout.log" -RedirectStandardError "$runRoot/stderr.log"
# Retain the native handle before exit: Windows PowerShell otherwise can lose ExitCode.
$processHandle = $process.Handle
$javaIds = [Collections.Generic.HashSet[int]]::new()
$samples = [Collections.Generic.List[object]]::new()
$peakJavaWorkingSet = 0L
$peakAggregateWorkingSet = 0L
$peakAggregatePrivate = 0L
$peakTemporary = 0L
$javaCpu = 0.0
while (-not $process.HasExited) {
    foreach ($child in @(Get-CimInstance Win32_Process -Filter "ParentProcessId = $($process.Id)")) {
        if ($child.Name -eq 'java.exe') { $javaIds.Add([int]$child.ProcessId) | Out-Null }
    }
    $working = 0L; $private = 0L; $cpu = 0.0
    foreach ($id in @($process.Id) + @($javaIds)) {
        $member = Get-Process -Id $id -ErrorAction SilentlyContinue
        if (-not $member) { continue }
        $working += $member.WorkingSet64; $private += $member.PrivateMemorySize64
        if ($javaIds.Contains($id)) {
            $peakJavaWorkingSet = [Math]::Max($peakJavaWorkingSet,$member.PeakWorkingSet64)
            $cpu += $member.TotalProcessorTime.TotalSeconds
        }
    }
    $javaCpu = [Math]::Max($javaCpu,$cpu)
    # This is sampled apparent file size, not allocated space or filesystem I/O.
    $temporaryBytes = 0L
    foreach ($file in @(Get-ChildItem -LiteralPath $runRoot -Recurse -File -ErrorAction SilentlyContinue)) { $temporaryBytes += $file.Length }
    $peakTemporary = [Math]::Max($peakTemporary,$temporaryBytes)
    $peakAggregateWorkingSet = [Math]::Max($peakAggregateWorkingSet,$working)
    $peakAggregatePrivate = [Math]::Max($peakAggregatePrivate,$private)
    $samples.Add([ordered]@{ elapsedSeconds = [Math]::Round($stopwatch.Elapsed.TotalSeconds,3); workingSetBytes = $working; privateBytes = $private; runDirectoryBytes = $temporaryBytes; javaCpuSeconds = $cpu })
    Start-Sleep -Seconds 2
    $process.Refresh()
}
$process.WaitForExit()
$exitCode = $process.ExitCode
if ($null -eq $exitCode) { throw 'Cannot read the measured process exit code; this run is not a verified success' }
$stopwatch.Stop()
$result = [ordered]@{
    formatVersion = 1; runId = $RunId; startedUtc = $started.ToString('o'); completedUtc = [DateTime]::UtcNow.ToString('o')
    exitCode = $exitCode; elapsedSeconds = $stopwatch.Elapsed.TotalSeconds; commandArguments = $ProfileArguments
    javaProcessIds = @($javaIds); heapLimit = $(if ($env:RBT_HEAP) { $env:RBT_HEAP } else { '8g' })
    javaPeakWorkingSetBytes = $peakJavaWorkingSet; sampledPeakProcessWorkingSetBytes = $peakAggregateWorkingSet
    sampledPeakProcessPrivateBytes = $peakAggregatePrivate; sampledJavaCpuSeconds = $javaCpu; sampledPeakRunDirectoryBytes = $peakTemporary
    limitations = @('Two-second sampling can miss short-lived aggregate memory/disk peaks and final CPU time.','Working sets include mapped/shared pages; summing processes can double-count shared memory.','Run-directory size excludes inputs, prepared indexes and output MBTiles; apparent bytes are not allocated disk or I/O.','Other machine workloads, renderer/cache state and sampler overhead are not isolated.','This is a development measurement, not an RBT performance comparison.')
    samples = $samples
}
$result | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$runRoot/metrics.json" -Encoding UTF8
Write-Output "Measured run exit ${exitCode}: $runRoot/metrics.json"
exit $exitCode
