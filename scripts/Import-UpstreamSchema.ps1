param([string]$Checkout = "$PSScriptRoot/../test-output/research/abt")
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$git = Get-Command git.exe -ErrorAction SilentlyContinue
$gitExe = if ($git) { $git.Source } else { 'C:/Program Files/Git/cmd/git.exe' }
$expected = '7117cab284c90e975eacc3908c583587b3024748'
$actual = & $gitExe -C $Checkout rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or $actual -ne $expected) { throw "RBT checkout must be exactly $expected" }
$schema = [IO.Path]::GetFullPath("$Checkout/rbt-schema")
$destination = "$repo/vendor/rbt-schema"
New-Item -ItemType Directory -Force $destination | Out-Null
$files = @()
foreach ($dir in @('import', 'export', 'scripts/overture', 'tile-metadata', 'static_data')) {
    $files += Get-ChildItem -LiteralPath "$schema/$dir" -Recurse -File
}
$files += Get-ChildItem -LiteralPath "$schema/carto_sql" -File
$files += Get-Item "$schema/LICENSE", "$schema/NOTICE", "$schema/README.md"
$manifest = foreach ($file in $files | Sort-Object FullName) {
    $relative = $file.FullName.Substring($schema.Length + 1).Replace('\', '/')
    $target = Join-Path $destination $relative
    New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
    Copy-Item -LiteralPath $file.FullName -Destination $target -Force
    [ordered]@{ path = $relative; sha256 = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant() }
}
[ordered]@{ repository = 'https://github.com/ReleasableBasemapTiles/abt'; commit = $expected; files = @($manifest) } | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$repo/vendor/rbt-schema-provenance.json" -Encoding UTF8
Write-Output "Imported $(@($manifest).Count) files at $expected"
