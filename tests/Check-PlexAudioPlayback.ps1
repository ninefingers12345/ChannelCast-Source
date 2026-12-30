param(
    [Parameter(Mandatory)][string]$Device,
    [ValidateRange(38470,38479)][int]$Port = 38472,
    [ValidateSet('dts','truehd')][string]$SourceAudio = 'dts',
    [string]$Adb = "$env:ANDROID_HOME/platform-tools/adb.exe"
)

$ErrorActionPreference = 'Stop'
$listener = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
if ($listener) { throw "Fixture port $Port is in use" }
$directory = Join-Path ([IO.Path]::GetTempPath()) ("channelcast-audio-fixture-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $directory | Out-Null
$original = Join-Path $directory 'original.mkv'
$playlist = Join-Path $directory 'audio.m3u8'
$segments = Join-Path $directory 'audio-%02d.ts'
$fixture = Join-Path $PSScriptRoot 'direct-media-fixture.mjs'
$node = (Get-Command node).Source
$encoder = if ($SourceAudio -eq 'truehd') { @('-c:a:0','truehd','-strict','-2') } else { @('-c:a:0','dca','-strict','-2','-b:a:0','768k') }
& ffmpeg -hide_banner -loglevel error -f lavfi -i 'color=c=0x17293c:s=480x270:r=24:d=22' `
    -f lavfi -i 'anullsrc=r=48000:cl=5.1' -f lavfi -i 'anullsrc=r=48000:cl=stereo' `
    -map 0:v -map 1:a -map 2:a -c:v libx264 -preset ultrafast -pix_fmt yuv420p -g 48 `
    @encoder -c:a:1 aac -metadata:s:a:0 language=eng -metadata:s:a:1 language=fra -t 22 $original
if ($LASTEXITCODE) { throw 'Could not create fixture source' }
& ffmpeg -hide_banner -loglevel error -i $original -map 0:v -map 0:a:0 -c:v copy -c:a aac -ac 2 `
    -hls_time 2 -hls_list_size 0 -hls_segment_filename $segments $playlist
if ($LASTEXITCODE) { throw 'Could not prepare video-copy fixture' }
$oldPort = $env:JELLYCAST_DIRECT_FIXTURE_PORT
$oldDirectory = $env:CHANCAST_AUDIO_HLS_FIXTURE
$env:JELLYCAST_DIRECT_FIXTURE_PORT = "$Port"
$env:CHANCAST_AUDIO_HLS_FIXTURE = $directory
$process = $null
$reverse = $false
try {
    $process = Start-Process -FilePath $node -ArgumentList ('"{0}" "{1}"' -f $fixture, $original) `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $directory 'fixture.log') `
        -RedirectStandardError (Join-Path $directory 'fixture-error.log')
    $ready = $false
    for ($attempt = 0; $attempt -lt 25; $attempt++) {
        try {
            Invoke-RestMethod -Uri "http://127.0.0.1:$Port/events" -TimeoutSec 2 | Out-Null
            $ready = $true
            break
        } catch { Start-Sleep -Milliseconds 200 }
    }
    if (!$ready) { throw "Fixture failed to start. See $directory" }
    & $Adb -s $Device reverse "tcp:$Port" "tcp:$Port"
    if ($LASTEXITCODE) { throw 'ADB reverse failed' }
    $reverse = $true
    $output = & $Adb -s $Device shell am instrument -w -e fixturePort $Port -e audioPlaybackFixture true -e nativeFixtureCodec $SourceAudio `
        local.channelcast.tv.beta.test/local.jellycast.tv.GuideRefreshInstrumentation
    $output
    if ($LASTEXITCODE -or ($output -join "`n") -notmatch '(?:automatic and manual HLS playback and seeking passed|local FFmpeg (?:dts|truehd) direct audio and seeking passed)') {
        throw 'Audio-only integration regression failed'
    }
} finally {
    if ($reverse) { & $Adb -s $Device reverse --remove "tcp:$Port" }
    if ($process -and !$process.HasExited) { Stop-Process -Id $process.Id }
    $env:JELLYCAST_DIRECT_FIXTURE_PORT = $oldPort
    $env:CHANCAST_AUDIO_HLS_FIXTURE = $oldDirectory
}
