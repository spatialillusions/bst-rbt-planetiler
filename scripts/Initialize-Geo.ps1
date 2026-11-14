param([string]$GdalWheelPath)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
if (-not $env:RBT_PYTHON) { throw 'Install Python 3.13 or set RBT_PYTHON to its executable.' }
& $env:RBT_PYTHON -m pip install --only-binary=:all: -r "$rbtRepoRoot/config/installed-python-requirements.txt"
if ($LASTEXITCODE) { throw 'Installed Python dependency setup failed' }
$downloadRoot = $null
try {
    & $env:RBT_PYTHON -c "from osgeo import gdal, ogr; assert gdal.VersionInfo('RELEASE_NAME') == '3.13.3'; assert (ogr.GetGEOSVersionMajor(), ogr.GetGEOSVersionMinor(), ogr.GetGEOSVersionMicro()) == (3,15,0)" 2>$null
    if ($LASTEXITCODE -or $GdalWheelPath) {
        if (-not $GdalWheelPath) {
            $downloadRoot = Join-Path 'D:/geodata/Temp/rbt-gis-install' ([guid]::NewGuid().ToString('N'))
            New-Item -ItemType Directory -Path $downloadRoot -Force | Out-Null
            $GdalWheelPath = Join-Path $downloadRoot 'gdal-3.13.3-cp313-cp313-win_amd64.whl'
            Invoke-WebRequest -Uri 'https://github.com/cgohlke/geospatial-wheels/releases/download/v2026.11.14/gdal-3.13.3-cp313-cp313-win_amd64.whl' -OutFile $GdalWheelPath
        }
        $expected = 'dfc6d08b255aee47a8fa68b25993823340ed5f36e4ff0074928c693ac5003720'
        if ((Get-FileHash -LiteralPath $GdalWheelPath -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) {
            throw 'GDAL wheel checksum differs from the qualified CPython 3.13 Windows artifact.'
        }
        & $env:RBT_PYTHON -m pip install --no-deps $GdalWheelPath
        if ($LASTEXITCODE) { throw 'Installed GDAL wheel setup failed' }
    }
    & $env:RBT_PYTHON -c "from osgeo import gdal, ogr; assert gdal.VersionInfo('RELEASE_NAME') == '3.13.3'; assert (ogr.GetGEOSVersionMajor(), ogr.GetGEOSVersionMinor(), ogr.GetGEOSVersionMicro()) == (3,15,0)"
    if ($LASTEXITCODE) { throw 'Install the qualified GDAL 3.13.3 CPython 3.13 wheel using -GdalWheelPath. See development-docs/dependencies.md.' }
    & $env:RBT_PYTHON -B "$PSScriptRoot/configure-installed-gis.py" --download-header
    if ($LASTEXITCODE) { throw 'Installed native GIS qualification failed.' }
} finally {
    if ($downloadRoot) {
        if (Test-Path -LiteralPath $GdalWheelPath) { Remove-Item -LiteralPath $GdalWheelPath }
        Remove-Item -LiteralPath $downloadRoot
    }
}
exit 0
