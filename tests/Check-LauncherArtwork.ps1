param(
    [Parameter(Mandatory)][string]$Apk,
    [Parameter(Mandatory)][string]$Package,
    [Parameter(Mandatory)][int]$Build,
    [string]$Aapt2 = "$env:ANDROID_HOME/build-tools/36.0.0/aapt2.exe"
)

$ErrorActionPreference = 'Stop'
$Apk = (Resolve-Path -LiteralPath $Apk).Path
$manifest = (& $Aapt2 dump xmltree --file AndroidManifest.xml $Apk) -join "`n"
if ($LASTEXITCODE) { throw "Could not read compiled AndroidManifest.xml" }
$badging = (& $Aapt2 dump badging $Apk) -join "`n"
if ($LASTEXITCODE) { throw "Could not read APK badging" }
$resources = (& $Aapt2 dump resources $Apk) -join "`n"
if ($LASTEXITCODE) { throw "Could not read APK resources" }

if ($badging -notmatch "(?m)^package: name='$([regex]::Escape($Package))' versionCode='$Build'") {
    throw "Unexpected package or build"
}
foreach ($launcher in 'launchable-activity', 'leanback-launchable-activity') {
    if ($badging -notmatch "(?m)^${launcher}: name='local\.jellycast\.tv\.MainActivity'[^\n]* icon='[^']+\.png'") {
        throw "MainActivity was not reported as $launcher with a PNG icon"
    }
}
if ($badging -notmatch "(?m)^leanback-launchable-activity: [^\n]* banner='[^']+\.png'") {
    throw "The TV launcher banner does not resolve to a PNG"
}
if ($resources -match 'drawable/channelcast_beta_icon') { throw "Adaptive beta override remains in the APK" }

Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($Apk)
try {
    $expected = [ordered]@{
        'drawable/channelcast_launcher' = @{
            mdpi='80x80'; hdpi='120x120'; xhdpi='160x160'; xxhdpi='240x240'; xxxhdpi='320x320'
        }
        'drawable/channelcast_banner' = @{
            mdpi='160x90'; hdpi='240x135'; xhdpi='320x180'; xxhdpi='480x270'; xxxhdpi='640x360'
        }
    }
    foreach ($name in $expected.Keys) {
        $block = [regex]::Match($resources, "(?m)^\s*resource (0x[0-9a-f]+) $([regex]::Escape($name))\r?\n((?:\s*\([^\r\n]*\) [^\r\n]*\r?\n)+)")
        if (!$block.Success) { throw "Resource missing from the APK - $name" }
        $id = $block.Groups[1].Value
        $attribute = if ($name.EndsWith('banner')) { 'banner' } else { 'icon' }
        if ([regex]::Matches($manifest, "android:$attribute\(0x[0-9a-f]+\)=@$id").Count -ne 2) {
            throw "The activity and application must both reference $name"
        }
        if ($attribute -eq 'icon' -and $manifest -notmatch "android:roundIcon\(0x[0-9a-f]+\)=@$id") {
            throw "Application roundIcon must reference the same static resource"
        }
        $variants = [regex]::Matches($block.Groups[2].Value, '\(([^)]+)\) \(file\) (\S+\.png) type=PNG')
        if ($variants.Count -ne $expected[$name].Count) { throw "Unexpected launcher variant count for $name" }
        foreach ($variant in $variants) {
            $density = $variant.Groups[1].Value
            $entry = $zip.GetEntry($variant.Groups[2].Value)
            if ($null -eq $entry) { throw "PNG missing from archive" }
            $stream = $entry.Open()
            try {
                $image = [Drawing.Image]::FromStream($stream, $false, $true)
                try {
                    $size = "$($image.Width)x$($image.Height)"
                    if ($size -ne $expected[$name][$density]) { throw "Unexpected $name $density dimensions - $size" }
                    "$name $density $size decoded"
                } finally { $image.Dispose() }
            } finally { $stream.Dispose() }
        }
    }
} finally { $zip.Dispose() }
