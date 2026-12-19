param([string]$GradlePath, [string]$ApiOrigin)
$ErrorActionPreference = 'Stop'
if (!$GradlePath) {
    $installed = Get-Command gradle.bat -ErrorAction SilentlyContinue
    if ($installed) { $GradlePath = $installed.Source }
    else {
        $distribution = Join-Path $env:USERPROFILE '.gradle\wrapper\dists\gradle-8.11.1-all'
        if (Test-Path -LiteralPath $distribution) {
            $GradlePath = Get-ChildItem -LiteralPath $distribution -Filter gradle.bat -File -Recurse |
                Select-Object -First 1 -ExpandProperty FullName
        }
    }
}
if (!$GradlePath) { throw 'Set -GradlePath to the Gradle 8.11.1 executable.' }
$buildArgs = @('--no-daemon', '-p', (Join-Path $PSScriptRoot 'tv'), ':app:assembleDebug')
if ($ApiOrigin) { $buildArgs += "-PjellycastApiOrigin=$ApiOrigin" }
& $GradlePath @buildArgs
if ($LASTEXITCODE -ne 0) { throw 'Android build failed.' }
$destination = Join-Path $PSScriptRoot 'builds'
New-Item -ItemType Directory -Force -Path $destination | Out-Null
$apk = Join-Path $PSScriptRoot 'tv\app\build\outputs\apk\debug\app-debug.apk'
$artifact = if ($ApiOrigin -and $ApiOrigin -ne 'http://127.0.0.1:38471') {
    'JellyCast.TV-viewer-debug.apk'
} else {
    'JellyCast.TV-debug.apk'
}
Copy-Item -LiteralPath $apk -Destination (Join-Path $destination $artifact) -Force

