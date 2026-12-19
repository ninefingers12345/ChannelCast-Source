[CmdletBinding(DefaultParameterSetName = "Administrator")]
param(
    [Parameter(Mandatory, ParameterSetName = "Administrator")][Alias("ServerOrigin")][uri]$PlexOrigin,
    [Parameter(Mandatory, ParameterSetName = "Viewer")][switch]$Viewer,
    [Parameter(ParameterSetName = "Administrator")][switch]$AndroidPreview,
    [Parameter(ParameterSetName = "Administrator")][switch]$LanViewer,
    [ValidateSet("plex", "jellyfin")][string]$Provider = "plex",
    [int]$Port = $(if ($env:JELLYCAST_API_PORT) { $env:JELLYCAST_API_PORT } else { 38471 }),
    [string]$VlcPath = $(if ($env:JELLYCAST_VLC_PATH) { $env:JELLYCAST_VLC_PATH } else { "$env:ProgramFiles\VideoLAN\VLC\vlc.exe" })
)
$ErrorActionPreference = 'Stop'
if ($Port -lt 38470 -or $Port -gt 38479) { throw 'Select a port in 38470–38479.' }
$listener = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
if ($listener -and !$Viewer) { throw "Port $Port belongs to PID $($listener.OwningProcess -join ', '). Select another with -Port." }
if (!(Test-Path -LiteralPath $VlcPath -PathType Leaf)) { throw 'Set -VlcPath to your VLC executable.' }
$exe = Join-Path $PSScriptRoot 'builds\JellyCast.Windows.exe'
if (!(Test-Path -LiteralPath $exe) -or (!$Viewer -and
    (Get-Item (Join-Path $PSScriptRoot 'player\Program.cs')).LastWriteTimeUtc -gt (Get-Item $exe).LastWriteTimeUtc)) {
    & "$PSScriptRoot\Build-JellyCast.ps1"
}

if ($Viewer) {
    if (!$listener) { throw "Start a JellyCast administrator session on port $Port first." }
    $viewerInfo = [Diagnostics.ProcessStartInfo]::new($exe)
    $viewerInfo.UseShellExecute = $false
    $viewerInfo.EnvironmentVariables.Remove('JELLYCAST_LAB_KEY')
    $viewerInfo.EnvironmentVariables.Remove('JELLYCAST_PLEX_TOKEN')
    $viewerInfo.EnvironmentVariables['JELLYCAST_LAB_API'] = "http://127.0.0.1:$Port"
    $viewerInfo.EnvironmentVariables['JELLYCAST_VLC_PATH'] = $VlcPath
    $viewerProcess = [Diagnostics.Process]::Start($viewerInfo)
    $viewerProcess.Dispose()
    return
}
$node = (Get-Command node.exe).Source
if (!$PlexOrigin.IsAbsoluteUri -or $PlexOrigin.Scheme -notin 'http', 'https' -or
    $PlexOrigin.UserInfo -or $PlexOrigin.AbsolutePath -ne '/' -or $PlexOrigin.Query -or $PlexOrigin.Fragment) {
    throw 'Enter the server origin as http(s)://hostname:port.'
}
$secret = Read-Host "$Provider access token (local input)" -AsSecureString
if (!$secret.Length) {
    $secret.Dispose()
    throw 'A media server access token is required.'
}
$bytes = [byte[]]::new(32)
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
$key = [Convert]::ToBase64String($bytes)
$api = "http://127.0.0.1:$Port"
$gatewayInfo = [Diagnostics.ProcessStartInfo]::new($node, ('"' + (Join-Path $PSScriptRoot 'backend\start.mjs') + '"'))
$gatewayInfo.UseShellExecute = $false
$gatewayInfo.CreateNoWindow = $true
$gatewayInfo.EnvironmentVariables.Remove('JELLYCAST_PROVIDER_TOKEN_FILE')
$gatewayInfo.EnvironmentVariables.Remove('JELLYCAST_ADMIN_KEY_FILE')
$gatewayInfo.EnvironmentVariables['JELLYCAST_PROVIDER'] = $Provider.ToLowerInvariant()
$gatewayInfo.EnvironmentVariables['JELLYCAST_BIND_ADDRESS'] = if ($LanViewer) { '0.0.0.0' } else { '127.0.0.1' }
$gatewayInfo.EnvironmentVariables['JELLYCAST_LAN_VIEWER'] = if ($LanViewer) { '1' } else { '0' }
$gatewayInfo.EnvironmentVariables['JELLYCAST_TV_PREVIEW'] = if ($AndroidPreview) { '1' } else { '0' }
if (!$env:JELLYCAST_DATA_DIRECTORY) {
    $gatewayInfo.EnvironmentVariables['JELLYCAST_DATA_DIRECTORY'] = Join-Path $PSScriptRoot 'data'
}
$gatewayInfo.EnvironmentVariables['JELLYCAST_API_PORT'] = [string]$Port
$gatewayInfo.EnvironmentVariables['JELLYCAST_PROVIDER_ORIGIN'] = $PlexOrigin.AbsoluteUri
$gatewayInfo.EnvironmentVariables['JELLYCAST_LAB_KEY'] = $key
$pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
try {
    $gatewayInfo.EnvironmentVariables['JELLYCAST_PLEX_TOKEN'] = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    $gateway = [Diagnostics.Process]::Start($gatewayInfo)
} finally {
    $gatewayInfo.EnvironmentVariables.Remove('JELLYCAST_PLEX_TOKEN')
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    $secret.Dispose()
}
try {
    $ready = $false
    for ($attempt = 0; $attempt -lt 20 -and !$gateway.HasExited; $attempt++) {
        try {
            $ready = (Invoke-RestMethod "$api/health" -TimeoutSec 1).status -eq 'ok'
            if ($ready) { break }
        } catch { Start-Sleep -Milliseconds 100 }
    }
    if (!$ready) { throw 'The JellyCast gateway did not become available.' }
    $playerInfo = [Diagnostics.ProcessStartInfo]::new($exe)
    $playerInfo.UseShellExecute = $false
    $playerInfo.EnvironmentVariables.Remove('JELLYCAST_PLEX_TOKEN')
    $playerInfo.EnvironmentVariables['JELLYCAST_PROVIDER'] = $Provider.ToLowerInvariant()
    $playerInfo.EnvironmentVariables['JELLYCAST_LAB_API'] = $api
    $playerInfo.EnvironmentVariables['JELLYCAST_LAB_KEY'] = $key
    $playerInfo.EnvironmentVariables['JELLYCAST_TV_PREVIEW'] = if ($AndroidPreview) { '1' } else { '0' }
    $playerInfo.EnvironmentVariables['JELLYCAST_PROJECT_ROOT'] = $PSScriptRoot
    $playerInfo.EnvironmentVariables['JELLYCAST_VLC_PATH'] = $VlcPath
    $player = [Diagnostics.Process]::Start($playerInfo)
    try { $player.WaitForExit() } finally { $player.Dispose() }
} finally {
    if (!$gateway.HasExited) {
        try {
            Invoke-RestMethod "$api/lab/sessions" -Method Delete -Headers @{ Authorization = "Bearer $key" } -TimeoutSec 7 | Out-Null
        } catch {
            Write-Warning 'JellyCast could not confirm gateway session cleanup.'
        }
        if (!$gateway.HasExited) { $gateway.Kill(); $gateway.WaitForExit() }
    }
    $gateway.Dispose()
}

