param(
    [ValidateSet('cemeteries','landcover')][string]$Family='cemeteries',
    [string]$InputFile='test-data/extracts/global-cemeteries.osm.pbf',
    [string]$Output='test-output/candidates/global-cemeteries.mbtiles',
    [string]$WorkDirectory='test-output/independent-families/global-cemeteries',
    [string]$ExpectedParentSha256='',
    [string]$Bounds='world',[int]$Threads=4,[string]$Heap='2g',
    [ValidateSet('sparsearray','sortedtable')][string]$NodeMapType='sparsearray',
    [ValidateSet('reference-2026-09','upstream')][string]$TagCompatibility='reference-2026-09',
    [ValidateSet('planetiler','imposm-duplicates','imposm')][string]$MultipolygonSegments='planetiler',
    [ValidateSet('jts','heap','postgis')][string]$LandcoverSimplifier='jts',
    [ValidateSet('jts','geos')][string]$LandcoverUnion='jts',
    [ValidateSet('planetiler','tippecanoe')][string]$PolygonGrid='planetiler',
    [ValidateSet('planetiler','tippecanoe')][string]$PointGrid='planetiler',
    [ValidateSet('planetiler','imposm')][string]$PointPlacement='planetiler',
    [ValidateSet('off','cemeteries','landcover')][string]$TinyPolygonReduction='off',
    [double]$MaximumOutputGiB=2,[double]$MaximumScratchGiB=8,
    [double]$ReserveFreeGiB=64,[double]$AdditionalReservedGiB=80
)
$ErrorActionPreference='Stop'
if($Family -eq 'landcover'){
    if(-not $PSBoundParameters.ContainsKey('InputFile')){$InputFile='test-data/extracts/global-landcover.osm.pbf'}
    if(-not $PSBoundParameters.ContainsKey('Output')){$Output='test-output/candidates/global-landcover.mbtiles'}
    if(-not $PSBoundParameters.ContainsKey('WorkDirectory')){$WorkDirectory='test-output/independent-families/global-landcover'}
}
. "$PSScriptRoot/Use-Toolchain.ps1"
$rbtLogs="$rbtRepoRoot/test-data/download-logs";[IO.Directory]::CreateDirectory($rbtLogs)|Out-Null
$rbtRecord="$rbtLogs/independent-family-$Family-run.json"
if(Test-Path $rbtRecord){
    $rbtPrevious=Get-Content $rbtRecord -Raw|ConvertFrom-Json
    $rbtActive=Get-CimInstance Win32_Process -Filter "ProcessId = $($rbtPrevious.pid)"
    if($rbtActive -and $rbtActive.CommandLine.Contains('build-independent-family.py')){Write-Output "Independent family is already running: PID $($rbtPrevious.pid)";exit 0}
}
$rbtStamp=[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ');$rbtLog="$rbtLogs/independent-family-$Family-$rbtStamp.log";$rbtErrors="$rbtLogs/independent-family-$Family-$rbtStamp.errors.log";$rbtCulture=[Globalization.CultureInfo]::InvariantCulture
$rbtArgs=@("`"$PSScriptRoot/build-independent-family.py`"",'--family',$Family,'--input',"`"$InputFile`"",'--output',"`"$Output`"",'--work-directory',"`"$WorkDirectory`"",'--bounds',"`"$Bounds`"",'--threads',$Threads,'--heap',$Heap,'--maximum-output-gib',$MaximumOutputGiB.ToString($rbtCulture),'--maximum-scratch-gib',$MaximumScratchGiB.ToString($rbtCulture),'--reserve-free-gib',$ReserveFreeGiB.ToString($rbtCulture),'--additional-reserved-gib',$AdditionalReservedGiB.ToString($rbtCulture))
$rbtArgs+=@('--nodemap-type',$NodeMapType)
$rbtArgs+=@('--tag-compatibility',$TagCompatibility,'--multipolygon-segments',$MultipolygonSegments,'--landcover-simplifier',$LandcoverSimplifier,'--landcover-union',$LandcoverUnion,'--polygon-grid',$PolygonGrid,'--point-grid',$PointGrid,'--point-placement',$PointPlacement,'--tiny-polygon-reduction',$TinyPolygonReduction)
if($ExpectedParentSha256){$rbtArgs+=@('--expected-parent-sha256',$ExpectedParentSha256)}
$rbtProcess=Start-Process -FilePath "$rbtRepoRoot/.tools/geo/python.exe" -ArgumentList $rbtArgs -WorkingDirectory $rbtRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $rbtLog -RedirectStandardError $rbtErrors
[ordered]@{pid=$rbtProcess.Id;startedUtc=[DateTime]::UtcNow.ToString('o');family=$Family;input=$InputFile;output=$Output;workDirectory=$WorkDirectory;log=$rbtLog;errors=$rbtErrors}|ConvertTo-Json|Set-Content $rbtRecord -Encoding UTF8
Write-Output "Started independent $Family build: PID $($rbtProcess.Id)"
