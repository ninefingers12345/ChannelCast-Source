param(
    [Parameter(Mandatory)][string]$Apk,
    [string]$PreviousApk,
    [string]$BuildTools = (Join-Path $env:ANDROID_HOME 'build-tools/36.0.0')
)
$ErrorActionPreference = 'Stop'
$package = 'local.channelcast.tv.beta'
$latest = 'https://github.com/ninefingers12345/ChannelCast-Source/releases/latest/download/ChannelCast-TV-Beta.apk'

function ReadApk([string]$Path) {
    $resolved = (Resolve-Path -LiteralPath $Path).Path
    $badging = & (Join-Path $BuildTools 'aapt.exe') dump badging $resolved
    if ($LASTEXITCODE -ne 0) { throw "Could not read APK manifest: $resolved" }
    $entry = $badging | Where-Object { $_ -like 'package:*' } | Select-Object -First 1
    if ($entry -notmatch "^package: name='([^']+)' versionCode='([0-9]+)'") {
        throw "APK package metadata is missing: $resolved"
    }
    $id = $Matches[1]
    $code = [int]$Matches[2]
    $verification = & (Join-Path $BuildTools 'apksigner.bat') verify --print-certs $resolved
    if ($LASTEXITCODE -ne 0) { throw "Invalid APK signature: $resolved" }
    $signers = @($verification | ForEach-Object {
        if ($_ -match '^Signer #[0-9]+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$') {
            $Matches[1].ToLowerInvariant()
        }
    } | Sort-Object)
    if ($signers.Count -eq 0) { throw "APK signer metadata is missing: $resolved" }
    [pscustomobject]@{ Package = $id; Code = $code; Signers = ($signers -join ',') }
}

$temp = $null
try {
    if (!$PreviousApk) {
        $temp = Join-Path ([IO.Path]::GetTempPath()) ('channelcast-beta-' + [guid]::NewGuid() + '.apk')
        Invoke-WebRequest -Uri $latest -OutFile $temp
        $PreviousApk = $temp
    }
    $previous = ReadApk $PreviousApk
    $candidate = ReadApk $Apk
    if ($previous.Package -ne $package -or $candidate.Package -ne $package) {
        throw "Both APKs must use the beta package $package."
    }
    if ($candidate.Signers -ne $previous.Signers) { throw 'Beta signing certificate changed.' }
    if ($candidate.Code -le $previous.Code) {
        throw "Increase the beta versionCode above $($previous.Code)."
    }
    "Beta supports an in-place upgrade from versionCode $($previous.Code) to $($candidate.Code)."
} finally {
    if ($temp -and (Test-Path -LiteralPath $temp)) { Remove-Item -LiteralPath $temp }
}
