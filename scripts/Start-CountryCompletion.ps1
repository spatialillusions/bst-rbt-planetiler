param(
    [string]$Config='config/sweden-validation.json',
    [string]$BaseWork='test-output/extraction/sweden-processing-v1',
    [string]$DiagnosticWork='test-output/extraction/sweden-member-completion-v1',
    [string]$Output='test-data/extracts/sweden-processing-v2.osm.pbf',
    [string]$WorkDirectory='test-output/extraction/sweden-publish-v2',
    [int]$MemoryMiB=8192,[int]$MaximumSeconds=21600,
    [double]$MaximumOutputGiB=16,[double]$MaximumWorkGiB=24,[double]$MaximumContextGiB=4,
    [double]$ReserveFreeGiB=64,[double]$AdditionalReservedGiB=80
)
$ErrorActionPreference='Stop'
$rbtCompletionRoot=[IO.Path]::GetFullPath("$PSScriptRoot/..")
$rbtCompletionSpec=[IO.File]::ReadAllText((Join-Path $rbtCompletionRoot $Config))|ConvertFrom-Json
if($rbtCompletionSpec.id -notmatch '^[a-z][a-z0-9-]{2,63}$'){throw 'Invalid country completion recipe ID'}
$rbtCompletionLogs="$rbtCompletionRoot/test-data/download-logs";[IO.Directory]::CreateDirectory($rbtCompletionLogs)|Out-Null
$rbtCompletionRecord="$rbtCompletionLogs/country-completion-$($rbtCompletionSpec.id)-run.json"
if(Test-Path -LiteralPath $rbtCompletionRecord){
    $rbtCompletionPrevious=[IO.File]::ReadAllText($rbtCompletionRecord)|ConvertFrom-Json
    $rbtCompletionLive=Get-CimInstance Win32_Process -Filter "ProcessId = $($rbtCompletionPrevious.pid)"
    if($rbtCompletionLive -and $rbtCompletionLive.CommandLine.Contains('complete-country-members.py')){Write-Output "Country completion is already running: PID $($rbtCompletionPrevious.pid)";exit 0}
}
$rbtCompletionStamp=[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ');$rbtCompletionLog="$rbtCompletionLogs/country-completion-$($rbtCompletionSpec.id)-$rbtCompletionStamp.log";$rbtCompletionErrors="$rbtCompletionLogs/country-completion-$($rbtCompletionSpec.id)-$rbtCompletionStamp.errors.log";$rbtCompletionCulture=[Globalization.CultureInfo]::InvariantCulture
$rbtCompletionArgs=@("`"$PSScriptRoot/complete-country-members.py`"",'--config',"`"$Config`"",'--base-work',"`"$BaseWork`"",'--diagnostic-work',"`"$DiagnosticWork`"",'--output',"`"$Output`"",'--work-directory',"`"$WorkDirectory`"",'--memory-mib',$MemoryMiB,'--maximum-seconds',$MaximumSeconds,'--maximum-output-gib',$MaximumOutputGiB.ToString($rbtCompletionCulture),'--maximum-work-gib',$MaximumWorkGiB.ToString($rbtCompletionCulture),'--maximum-context-gib',$MaximumContextGiB.ToString($rbtCompletionCulture),'--reserve-free-gib',$ReserveFreeGiB.ToString($rbtCompletionCulture),'--additional-reserved-gib',$AdditionalReservedGiB.ToString($rbtCompletionCulture))
$rbtCompletionChild=Start-Process -FilePath "$rbtCompletionRoot/.tools/geo/python.exe" -ArgumentList $rbtCompletionArgs -WorkingDirectory $rbtCompletionRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $rbtCompletionLog -RedirectStandardError $rbtCompletionErrors
try{
    [ordered]@{pid=$rbtCompletionChild.Id;startedUtc=[DateTime]::UtcNow.ToString('o');config=$Config;output=$Output;workDirectory=$WorkDirectory;log=$rbtCompletionLog;errors=$rbtCompletionErrors}|ConvertTo-Json|Set-Content -LiteralPath $rbtCompletionRecord -Encoding UTF8
}catch{
    if(-not $rbtCompletionChild.HasExited){& taskkill.exe /PID $rbtCompletionChild.Id /T /F|Out-Null}
    throw
}
Write-Output "Started country member completion: PID $($rbtCompletionChild.Id)"
