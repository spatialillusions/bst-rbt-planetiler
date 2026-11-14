param([string]$Checkout = "$PSScriptRoot/../test-output/research/abt")
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$git = Get-Command git.exe -ErrorAction SilentlyContinue
$gitExe = if ($git) { $git.Source } else { 'C:/Program Files/Git/cmd/git.exe' }
$expected = '9f1f2a3e90176be19f5b8acc398a1123bb140654'
$actual = & $gitExe -C $Checkout rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or $actual -ne $expected) { throw "RBT checkout must be exactly $expected" }
& $gitExe -C $Checkout diff --quiet HEAD -- rbt-schema
if ($LASTEXITCODE -ne 0) { throw 'The selected upstream schema has local changes' }
$schema = [IO.Path]::GetFullPath("$Checkout/rbt-schema")
$destination = "$repo/vendor/rbt-schema"
New-Item -ItemType Directory -Force $destination | Out-Null
$files = @(& $gitExe -C $Checkout -c core.quotepath=false ls-tree -r --name-only $expected -- rbt-schema)
if ($LASTEXITCODE -ne 0 -or -not $files.Count) { throw 'The pinned upstream schema is empty or unreadable' }
$manifest = foreach ($tracked in $files) {
    $relative = $tracked.Substring('rbt-schema/'.Length)
    $file = Get-Item -LiteralPath (Join-Path $schema $relative)
    if ($file.PSIsContainer -or ($file.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw "Expected a regular upstream file: $tracked" }
    $target = Join-Path $destination $relative
    New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
    Copy-Item -LiteralPath $file.FullName -Destination $target -Force
    [ordered]@{ path = $relative; sha256 = (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant(); bytes = $file.Length }
}
[ordered]@{ repository = 'https://github.com/ReleasableBasemapTiles/abt'; release = '2.2.0'; schemaVersion = '2.1.0'; commit = $expected; files = @($manifest) } | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$repo/vendor/rbt-schema-provenance.json" -Encoding UTF8
Write-Output "Imported $(@($manifest).Count) files at $expected"
