param(
    [Parameter(Mandatory)][string]$Output,
    [ValidateSet('AVC', 'HEVC')][string]$Video = 'AVC',
    [ValidateSet('1080p', '4K')][string]$Resolution = '1080p',
    [ValidateSet('24000/1001', '24', '25', '30', '60')][string]$FrameRate = '24000/1001',
    [ValidateSet('AAC', 'AC3', 'EAC3', 'DTS')][string]$Surround = 'AAC',
    [ValidateRange(1, 240)][int]$Minutes = 60,
    [ValidateRange(2, 80)][int]$VideoMbit = 12,
    [switch]$NvidiaEncoder
)

$ErrorActionPreference = 'Stop'
if ([IO.Path]::GetExtension($Output) -ne '.mkv') { throw 'Use an .mkv output for this fixture.' }
$ffmpeg = (Get-Command ffmpeg -CommandType Application | Select-Object -First 1).Source
$ffprobe = (Get-Command ffprobe -CommandType Application | Select-Object -First 1).Source
$size = if ($Resolution -eq '4K') { '3840x2160' } else { '1920x1080' }
$surroundCodec = @{ AAC = 'aac'; AC3 = 'ac3'; EAC3 = 'eac3'; DTS = 'dca' }[$Surround]
$surroundBitrate = @{ AAC = '384k'; AC3 = '640k'; EAC3 = '768k'; DTS = '1536k' }[$Surround]
$videoOptions = if ($NvidiaEncoder) {
    $encoder = if ($Video -eq 'HEVC') { 'hevc_nvenc' } else { 'h264_nvenc' }
    @('-c:v', $encoder, '-preset', 'p4')
} elseif ($Video -eq 'HEVC') {
    @('-c:v', 'libx265', '-preset', 'fast', '-x265-params', 'pools=2:frame-threads=1')
} else {
    @('-c:v', 'libx264', '-preset', 'fast', '-threads:v', '2')
}

$temporarySubtitles = New-TemporaryFile
try {
    @"
1
00:00:02,000 --> 00:00:05,000
Synthetic playback fixture

2
00:19:58,000 --> 00:20:03,000
20-minute timing marker

3
00:39:58,000 --> 00:40:03,000
40-minute timing marker
"@ | Set-Content -LiteralPath $temporarySubtitles.FullName -Encoding utf8
    $surroundSource = 'aevalsrc=0.08*sin(2*PI*220*t)|0.08*sin(2*PI*277*t)|0.08*sin(2*PI*330*t)|0.05*sin(2*PI*60*t)|0.08*sin(2*PI*440*t)|0.08*sin(2*PI*554*t):s=48000:c=5.1'
    $seconds = (60 * $Minutes).ToString([Globalization.CultureInfo]::InvariantCulture)
    $maximumBitrate = ($VideoMbit * 2).ToString() + 'M'
    $outputBitrate = $VideoMbit.ToString() + 'M'
    $argsList = @('-nostdin', '-n', '-hide_banner', '-loglevel', 'warning',
        '-f', 'lavfi', '-i', ('testsrc2=size={0}:rate={1}' -f $size,$FrameRate),
        '-f', 'lavfi', '-i', $surroundSource,
        '-f', 'lavfi', '-i', 'sine=frequency=880:sample_rate=48000',
        '-f', 'srt', '-i', $temporarySubtitles.FullName,
        '-map', '0:v:0', '-map', '1:a:0', '-map', '2:a:0', '-map', '3:s:0',
        '-t', $seconds, '-pix_fmt', 'yuv420p',
        '-b:v', $outputBitrate, '-maxrate', $maximumBitrate, '-bufsize', $maximumBitrate)
    $argsList += $videoOptions
    if ($Surround -eq 'DTS') { $argsList += @('-strict:a:0', '-2') }
    $argsList += @('-c:a:0', $surroundCodec, '-b:a:0', $surroundBitrate,
        '-c:a:1', 'aac', '-ac:a:1', '2', '-b:a:1', '128k', '-c:s', 'srt',
        '-metadata:s:a:0', 'language=eng', '-metadata:s:a:1', 'language=spa',
        '-disposition:a:0', 'default', '-disposition:a:1', '0',
        '-metadata:s:s:0', 'language=eng', $Output)
    $externalSubtitles = [IO.Path]::ChangeExtension($Output, '.srt')
    $profile = $Output + '.ffprobe.json'
    if ((Test-Path -LiteralPath $externalSubtitles) -or (Test-Path -LiteralPath $profile)) { throw 'A fixture sidecar path already exists.' }
    & $ffmpeg @argsList
    if ($LASTEXITCODE -ne 0) { throw 'Fixture encoding failed.' }
    Copy-Item -LiteralPath $temporarySubtitles.FullName -Destination $externalSubtitles
    $description = & $ffprobe -v error -show_entries 'format=duration,size:stream=index,codec_type,codec_name,profile,width,height,avg_frame_rate,channels,sample_rate:stream_tags=language,title:stream_disposition=default,forced' -of json $Output
    if ($LASTEXITCODE -ne 0) { throw 'Fixture verification failed.' }
    $description | Set-Content -LiteralPath $profile -Encoding utf8
    $description
} finally {
    Remove-Item -LiteralPath $temporarySubtitles.FullName
}
