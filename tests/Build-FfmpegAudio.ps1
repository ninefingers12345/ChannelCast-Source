param(
    [Parameter(Mandatory)][string]$Ndk,
    [Parameter(Mandatory)][string]$MpvAar,
    [Parameter(Mandatory)][string]$Output
)

$ErrorActionPreference = 'Stop'
$mpvHash = 'd78f3a8b6175722b60cede64348a42932b2380db406fc65aa13df26cce508fd2'
$ffmpegHash = '679aa13a19415d5ddab91e580084e3ab20c963c8240001e5cbb955a97bdd81b1'
if ((Get-FileHash -LiteralPath $MpvAar).Hash -ne $mpvHash) { throw 'The mpv Android AAR checksum differs from ChannelCast 2026.12.17.' }
$toolchain = Join-Path $Ndk 'toolchains/llvm/prebuilt/windows-x86_64/bin'
$clang = Join-Path $toolchain 'clang++.exe'
if (!(Test-Path -LiteralPath $clang)) { throw 'Point -Ndk to a Windows Android NDK r28c installation.' }
if ((Get-Content (Join-Path $Ndk 'source.properties') -Raw) -notmatch 'Pkg.Revision\s*=\s*28\.2\.13676358') {
    throw 'Native builds use Android NDK r28c (28.2.13676358).'
}
New-Item -ItemType Directory -Force $Output | Out-Null
$destination = (Resolve-Path -LiteralPath $Output).Path
$stage = Join-Path $destination 'inputs'
New-Item -ItemType Directory -Force $stage | Out-Null
$archive = Join-Path $stage 'ffmpeg-8.0.1.tar.gz'
if (!(Test-Path -LiteralPath $archive)) {
    & curl.exe -fsSL --retry 2 'https://github.com/FFmpeg/FFmpeg/archive/refs/tags/n8.0.1.tar.gz' -o $archive
    if ($LASTEXITCODE) { throw 'FFmpeg headers download failed.' }
}
if ((Get-FileHash -LiteralPath $archive).Hash -ne $ffmpegHash) { throw 'The FFmpeg source checksum differs from n8.0.1.' }
& tar.exe -xf $archive -C $stage
if ($LASTEXITCODE) { throw 'Could not extract FFmpeg 8.0.1 headers.' }
$headers = Join-Path $stage 'FFmpeg-n8.0.1'
@"
#ifndef AVUTIL_AVCONFIG_H
#define AVUTIL_AVCONFIG_H
#define AV_HAVE_BIGENDIAN 0
#define AV_HAVE_FAST_UNALIGNED 0
#endif
"@ | Set-Content (Join-Path $headers 'libavutil/avconfig.h')
& tar.exe -xf $MpvAar -C $stage jni
if ($LASTEXITCODE) { throw 'Could not extract JNI libraries from the verified AAR.' }

$targets = [ordered]@{
    'armeabi-v7a' = 'armv7a-linux-androideabi25'
    'arm64-v8a' = 'aarch64-linux-android25'
    'x86' = 'i686-linux-android25'
    'x86_64' = 'x86_64-linux-android25'
}
$source = Join-Path $PSScriptRoot '../tv/app/src/main/cpp/media3_ffmpeg_decoder/ffmpeg_jni.cc'
foreach ($abi in $targets.Keys) {
    $libraries = Join-Path $stage "jni/$abi"
    $abiPath = Join-Path $destination "jniLibs/$abi"
    New-Item -ItemType Directory -Force $abiPath | Out-Null
    $binary = Join-Path $abiPath 'libffmpegJNI.so'
    & $clang "--target=$($targets[$abi])" -shared -fPIC -O2 -std=c++17 -I $headers $source `
        -L $libraries '-Wl,--no-undefined' '-Wl,-z,max-page-size=16384' '-Wl,-soname,libffmpegJNI.so' `
        -lavcodec -lavutil -lswresample -llog -landroid -o $binary
    if ($LASTEXITCODE) { throw "FFmpeg JNI link failed for $abi." }
    Get-FileHash -LiteralPath $binary
}
