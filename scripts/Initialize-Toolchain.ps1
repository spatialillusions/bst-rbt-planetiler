# Provision the exact Planetiler SDK for the installed Windows build toolchain.
[CmdletBinding(DefaultParameterSetName = 'Default')]
param(
    [ValidateSet('planetiler')][string[]]$Only,
    [Parameter(ParameterSetName = 'Local', Mandatory)][string]$PlanetilerSdkPath,
    [Parameter(ParameterSetName = 'Mirror', Mandatory)][uri]$PlanetilerSdkUrl
)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"

$lock = Get-Content -LiteralPath "$rbtRepoRoot/config/toolchain-lock.json" -Raw | ConvertFrom-Json
$sdk = $lock.tools | Where-Object id -eq planetiler
$destination = "$rbtRepoRoot/.tools/planetiler/$($sdk.archive)"
$cached = "$rbtRepoRoot/.tools/downloads/$($sdk.archive)"

function Test-PinnedSdk([string]$Path) {
    $item = Get-Item -LiteralPath $Path -ErrorAction SilentlyContinue
    return ($item -is [IO.FileInfo] -and $item.Length -eq $sdk.bytes -and
        (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash -eq $sdk.sha256)
}

if (-not $PlanetilerSdkPath -and -not $PlanetilerSdkUrl) {
    if (Test-PinnedSdk $destination) {
        Write-Output "READY planetiler $($sdk.version) $($sdk.sha256)"
        return
    }
    if (Test-PinnedSdk $cached) { $PlanetilerSdkPath = $cached }
    elseif ($env:RBT_PLANETILER_SDK_URL) { $PlanetilerSdkUrl = [uri]$env:RBT_PLANETILER_SDK_URL }
}

if ($PlanetilerSdkPath) {
    $PlanetilerSdkPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($PlanetilerSdkPath)
    if (-not (Test-PinnedSdk $PlanetilerSdkPath)) { throw "Pinned Planetiler SDK must be $($sdk.bytes) bytes with SHA-256 $($sdk.sha256)." }
} elseif ($PlanetilerSdkUrl -and (-not $PlanetilerSdkUrl.IsAbsoluteUri -or $PlanetilerSdkUrl.Scheme -ne 'https' -or $PlanetilerSdkUrl.UserInfo)) {
    throw 'Provide an absolute HTTPS SDK URL without embedded credentials.'
}

$sdkDirectory = Split-Path -Parent $destination
New-Item -ItemType Directory -Path $sdkDirectory -Force | Out-Null
$staged = "$destination.partial-$([guid]::NewGuid().ToString('N'))"
try {
    if ($PlanetilerSdkPath) { Copy-Item -LiteralPath $PlanetilerSdkPath -Destination $staged }
    elseif ($PlanetilerSdkUrl) {
        & curl.exe --fail --location --silent --show-error --retry 3 --connect-timeout 30 --max-time 300 `
            --max-filesize $sdk.bytes --proto '=https' --proto-redir '=https' --output $staged -- $PlanetilerSdkUrl.AbsoluteUri
        if ($LASTEXITCODE) { throw 'Download of the pinned Planetiler SDK failed.' }
    }
    else {
        if (-not $env:RBT_PYTHON) { throw 'Set RBT_PYTHON to the installed Python 3 executable for SDK source recovery.' }
        & "$PSScriptRoot/Build-PlanetilerSdk.ps1" -Python $env:RBT_PYTHON -Maven $rbtMavenCmd.FullName -WorkRoot $env:TEMP -OutputPath $staged
    }
    if (-not (Test-PinnedSdk $staged)) { throw "Planetiler SDK checksum or size mismatch. Expected $($sdk.bytes) bytes with SHA-256 $($sdk.sha256)." }
    if (-not (Test-PinnedSdk $destination)) { [IO.File]::Move($staged, $destination, $true) }
} finally {
    if ([IO.File]::Exists($staged)) { [IO.File]::Delete($staged) }
}
Write-Output "READY planetiler $($sdk.version) $($sdk.sha256)"
