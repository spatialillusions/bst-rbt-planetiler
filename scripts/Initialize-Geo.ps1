$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$env:MAMBA_ROOT_PREFIX = "$rbtRepoRoot/.tools/mamba-root"
& "$rbtRepoRoot/.tools/micromamba/Library/bin/micromamba.exe" create --yes --no-rc -p "$rbtRepoRoot/.tools/geo" --file "$rbtRepoRoot/config/geo-environment-win-64.lock"
if ($LASTEXITCODE) { throw 'Pinned GIS toolchain installation failed' }
exit 0
