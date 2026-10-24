param(
    [string]$Config='config/sweden-building-owners.json',
    [string]$Output='test-output/candidates/sweden-buildings-v1.mbtiles',
    [string]$WorkDirectory='test-output/building-owner-exports/sweden-v1',
    [double]$MaximumOutputGiB=16,[double]$MaximumWorkGiB=2,
    [double]$ReserveFreeGiB=64,[double]$AdditionalReservedGiB=80
)
$ErrorActionPreference='Stop'
$rbtOwnerRoot=[IO.Path]::GetFullPath("$PSScriptRoot/..")
$rbtOwnerRecipe=[IO.File]::ReadAllText((Join-Path $rbtOwnerRoot $Config))|ConvertFrom-Json
if($rbtOwnerRecipe.id -notmatch '^[a-z][a-z0-9-]{2,63}$'){throw 'Invalid owner export recipe ID'}
$rbtOwnerLogs="$rbtOwnerRoot/test-data/download-logs";[IO.Directory]::CreateDirectory($rbtOwnerLogs)|Out-Null
$rbtOwnerRecord="$rbtOwnerLogs/building-owner-export-$($rbtOwnerRecipe.id)-run.json"
if(Test-Path -LiteralPath $rbtOwnerRecord){
    $rbtOwnerPrevious=[IO.File]::ReadAllText($rbtOwnerRecord)|ConvertFrom-Json
    $rbtOwnerLive=Get-CimInstance Win32_Process -Filter "ProcessId = $($rbtOwnerPrevious.pid)"
    if($rbtOwnerLive -and $rbtOwnerLive.CommandLine.Contains('export-building-owners.py')){Write-Output "Owner exporter is already running: PID $($rbtOwnerPrevious.pid)";exit 0}
}
$rbtOwnerStamp=[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ');$rbtOwnerLog="$rbtOwnerLogs/building-owner-export-$($rbtOwnerRecipe.id)-$rbtOwnerStamp.log";$rbtOwnerErrors="$rbtOwnerLogs/building-owner-export-$($rbtOwnerRecipe.id)-$rbtOwnerStamp.errors.log";$rbtOwnerCulture=[Globalization.CultureInfo]::InvariantCulture
$rbtOwnerArgs=@("`"$PSScriptRoot/export-building-owners.py`"",'--config',"`"$Config`"",'--output',"`"$Output`"",'--work-directory',"`"$WorkDirectory`"",'--maximum-output-gib',$MaximumOutputGiB.ToString($rbtOwnerCulture),'--maximum-work-gib',$MaximumWorkGiB.ToString($rbtOwnerCulture),'--reserve-free-gib',$ReserveFreeGiB.ToString($rbtOwnerCulture),'--additional-reserved-gib',$AdditionalReservedGiB.ToString($rbtOwnerCulture))
$rbtOwnerChild=Start-Process -FilePath "$rbtOwnerRoot/.tools/geo/python.exe" -ArgumentList $rbtOwnerArgs -WorkingDirectory $rbtOwnerRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $rbtOwnerLog -RedirectStandardError $rbtOwnerErrors
try{
    [ordered]@{pid=$rbtOwnerChild.Id;startedUtc=[DateTime]::UtcNow.ToString('o');config=$Config;output=$Output;workDirectory=$WorkDirectory;log=$rbtOwnerLog;errors=$rbtOwnerErrors}|ConvertTo-Json|Set-Content -LiteralPath $rbtOwnerRecord -Encoding UTF8
}catch{
    if(-not $rbtOwnerChild.HasExited){& taskkill.exe /PID $rbtOwnerChild.Id /T /F|Out-Null}
    throw
}
Write-Output "Started verified building owner export: PID $($rbtOwnerChild.Id)"
