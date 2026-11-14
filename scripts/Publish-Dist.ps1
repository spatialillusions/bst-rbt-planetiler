# Publish this repository's completed build for downstream consumers.
$ErrorActionPreference = 'Stop'
$producerRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$source = Join-Path $producerRoot 'target/planetiler-rbt-0.1.0-SNAPSHOT.jar'
$destination = Join-Path $producerRoot 'dist'
if (-not (Test-Path -LiteralPath $source -PathType Leaf)) { throw 'Build the producer before publishing dist.' }
New-Item -ItemType Directory -Path $destination -Force | Out-Null
$artifactPath = Join-Path $destination 'planetiler-rbt.jar'
Copy-Item -LiteralPath $source -Destination $artifactPath -Force
$revision = $null
$dirty = $null
if (Test-Path -LiteralPath (Join-Path $producerRoot '.git')) {
    $revision = & git -C $producerRoot rev-parse HEAD
    if ($LASTEXITCODE) { throw 'Cannot identify the producer source revision.' }
    $dirty = [bool](& git -C $producerRoot status --porcelain --untracked-files=no)
}
@{ artifact = 'planetiler-rbt.jar'; sha256 = (Get-FileHash -LiteralPath $artifactPath -Algorithm SHA256).Hash.ToLowerInvariant(); bytes = (Get-Item -LiteralPath $artifactPath).Length; source_revision = $revision; source_has_uncommitted_changes = $dirty } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $destination 'planetiler-rbt.jar.build.json') -Encoding utf8
