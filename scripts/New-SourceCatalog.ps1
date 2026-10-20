param(
    [string]$SchemaRoot = "$PSScriptRoot/../vendor/rbt-schema",
    [string]$SchemaProvenance,
    [string]$OvertureRelease
)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$schema = [IO.Path]::GetFullPath($SchemaRoot)
$provenancePath = if ($SchemaProvenance) { [IO.Path]::GetFullPath($SchemaProvenance) } else { "$schema-provenance.json" }
$provenance = Get-Content -LiteralPath $provenancePath -Raw | ConvertFrom-Json
if (-not (Test-Path -LiteralPath "$schema/import/aux_data")) { throw 'Pinned RBT auxiliary definitions are missing' }
foreach ($sourceFile in $provenance.files) {
    if ((Get-FileHash -LiteralPath (Join-Path $schema $sourceFile.path) -Algorithm SHA256).Hash.ToLowerInvariant() -ne $sourceFile.sha256) { throw "Schema provenance mismatch: $($sourceFile.path)" }
}
$entries = @()
foreach ($file in Get-ChildItem "$schema/import/aux_data/*.json" | Sort-Object Name) {
    $config = Get-Content -LiteralPath $file.FullName -Raw | ConvertFrom-Json
    $filename = if ($config.url) { [IO.Path]::GetFileName(([uri]$config.url).AbsolutePath) } else { [IO.Path]::GetFileName($config.local_path) }
    $entries += [ordered]@{
        id = $config.folder_name
        url = $config.url
        path = "auxiliary/$($config.folder_name)/$filename"
        format = $config.type
        zipped = [bool]$config.zipped
        upstreamConfig = "rbt-schema/import/aux_data/$($file.Name)"
        importLayers = @($config.aux_load)
        localSource = if ($config.local_path) { $config.local_path } else { $null }
    }
}

# Use the same public bucket and latest-release selection as RBT's fetch.sh.
$bucket = 'https://overturemaps-us-west-2.s3.us-west-2.amazonaws.com/'
if (-not $OvertureRelease) {
    [xml]$xml = (Invoke-WebRequest -UseBasicParsing "${bucket}?list-type=2&prefix=release%2F&delimiter=%2F" -TimeoutSec 60).Content
    $OvertureRelease = @($xml.ListBucketResult.CommonPrefixes.Prefix | ForEach-Object { $_.TrimEnd('/').Split('/')[-1] } | Sort-Object)[-1]
}
if ($OvertureRelease -notmatch '^\d{4}-\d{2}-\d{2}\.\d+$') { throw 'Invalid Overture release' }
$prefix = "release/$OvertureRelease/theme=buildings/type=building/"
$continuation = $null
do {
    $url = "${bucket}?list-type=2&prefix=$([uri]::EscapeDataString($prefix))"
    if ($continuation) { $url += "&continuation-token=$([uri]::EscapeDataString($continuation))" }
    [xml]$xml = (Invoke-WebRequest -UseBasicParsing $url -TimeoutSec 60).Content
    foreach ($item in $xml.ListBucketResult.Contents) {
        if ($item.Key -notlike '*.parquet') { continue }
        $filename = [IO.Path]::GetFileName($item.Key)
        $entries += [ordered]@{
            id = "overture/$filename"
            url = $bucket + (($item.Key.Split('/') | ForEach-Object { [uri]::EscapeDataString($_) }) -join '/')
            path = "overture/$OvertureRelease/buildings/$filename"
            format = 'geoparquet'
            zipped = $false
            expectedBytes = [long]$item.Size
            etag = $item.ETag.Trim('"')
            lastModified = $item.LastModified
        }
    }
    $continuation = $xml.ListBucketResult.NextContinuationToken
} while ($xml.ListBucketResult.IsTruncated -eq 'true')
$buildingEntries = @($entries | Where-Object { $_.format -eq 'geoparquet' })
if ($buildingEntries.Count -eq 0) { throw "No Overture buildings found for $OvertureRelease" }
$catalog = [ordered]@{
    createdUtc = [DateTime]::UtcNow.ToString('o')
    upstreamRepository = 'https://github.com/ReleasableBasemapTiles/abt'
    upstreamCommit = $provenance.commit
    overtureRelease = $OvertureRelease
    entries = $entries
}
New-Item -ItemType Directory -Force "$repo/config" | Out-Null
$catalog | ConvertTo-Json -Depth 30 | Set-Content -LiteralPath "$repo/config/auxiliary-sources.json" -Encoding UTF8
foreach ($entry in $entries | Where-Object { $_.localSource }) {
    $dest = Join-Path "$repo/test-data" $entry.path
    New-Item -ItemType Directory -Force (Split-Path $dest) | Out-Null
    Copy-Item -LiteralPath (Join-Path $schema $entry.localSource) -Destination $dest
}
[pscustomobject]@{
    AuxiliarySources = @($entries | Where-Object { $_.format -ne 'geoparquet' }).Count
    OvertureRelease = $OvertureRelease
    OvertureFiles = $buildingEntries.Count
    OvertureBytes = ($buildingEntries | ForEach-Object { $_.expectedBytes } | Measure-Object -Sum).Sum
} | ConvertTo-Json
