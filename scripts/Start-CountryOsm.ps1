param(
    [string]$Config='config/sweden-validation.json',
    [string]$Output='test-data/extracts/sweden-processing-v1.osm.pbf',
    [string]$WorkDirectory='test-output/extraction/sweden-processing-v1',
    [int]$MemoryMiB=12288,[int]$MaximumSeconds=21600,
    [double]$MaximumOutputGiB=16,[double]$MaximumWorkGiB=32,[double]$MaximumContextGiB=4,
    [double]$ReserveFreeGiB=64,[double]$AdditionalReservedGiB=80,[double]$MinimumHostFreeGiB=8
)
$ErrorActionPreference='Stop'
$rbtRoot=[IO.Path]::GetFullPath("$PSScriptRoot/..")
$rbtSpec=[IO.File]::ReadAllText((Join-Path $rbtRoot $Config))|ConvertFrom-Json
if($rbtSpec.id -notmatch '^[a-z][a-z0-9-]{2,63}$'){throw 'Invalid country recipe ID'}
$rbtLogs="$rbtRoot/test-data/download-logs";[IO.Directory]::CreateDirectory($rbtLogs)|Out-Null
$rbtRecord="$rbtLogs/country-osm-$($rbtSpec.id)-run.json"
if(Test-Path -LiteralPath $rbtRecord){
    $rbtOld=[IO.File]::ReadAllText($rbtRecord)|ConvertFrom-Json
    $rbtLive=Get-CimInstance Win32_Process -Filter "ProcessId = $($rbtOld.pid)"
    if($rbtLive -and $rbtLive.CommandLine.Contains('prepare-country-osm.py')){Write-Output "Country preparer is already running: PID $($rbtOld.pid)";exit 0}
}
$rbtStamp=[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ');$rbtLog="$rbtLogs/country-osm-$($rbtSpec.id)-$rbtStamp.log";$rbtErrors="$rbtLogs/country-osm-$($rbtSpec.id)-$rbtStamp.errors.log";$rbtCulture=[Globalization.CultureInfo]::InvariantCulture
$rbtArgs=@("`"$PSScriptRoot/prepare-country-osm.py`"",'--config',"`"$Config`"",'--output',"`"$Output`"",'--work-directory',"`"$WorkDirectory`"",'--memory-mib',$MemoryMiB,'--maximum-seconds',$MaximumSeconds,'--maximum-output-gib',$MaximumOutputGiB.ToString($rbtCulture),'--maximum-work-gib',$MaximumWorkGiB.ToString($rbtCulture),'--maximum-context-gib',$MaximumContextGiB.ToString($rbtCulture),'--reserve-free-gib',$ReserveFreeGiB.ToString($rbtCulture),'--additional-reserved-gib',$AdditionalReservedGiB.ToString($rbtCulture),'--minimum-host-free-gib',$MinimumHostFreeGiB.ToString($rbtCulture))
$rbtChild=Start-Process -FilePath "$rbtRoot/.tools/geo/python.exe" -ArgumentList $rbtArgs -WorkingDirectory $rbtRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $rbtLog -RedirectStandardError $rbtErrors
try {
    [ordered]@{pid=$rbtChild.Id;startedUtc=[DateTime]::UtcNow.ToString('o');config=$Config;output=$Output;workDirectory=$WorkDirectory;log=$rbtLog;errors=$rbtErrors}|ConvertTo-Json|Set-Content -LiteralPath $rbtRecord -Encoding UTF8
} catch {
    if(-not $rbtChild.HasExited){& taskkill.exe /PID $rbtChild.Id /T /F|Out-Null}
    throw
}
Write-Output "Started country preparation: PID $($rbtChild.Id)"
