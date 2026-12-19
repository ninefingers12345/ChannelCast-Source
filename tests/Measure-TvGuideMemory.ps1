param(
    [Parameter(Mandatory)][string]$BaselineApk,
    [Parameter(Mandatory)][string]$CandidateApk,
    [string]$Serial = 'emulator-5564',
    [string]$FixtureMedia = 'builds/epg-back-long.mp4'
)

$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$env:JELLYCAST_RECOVERY_PORT = '38478'
$env:JELLYCAST_RECOVERY_UPSTREAM = '38479'
$media = (Resolve-Path -LiteralPath $FixtureMedia).Path

function Device {
    & $adb -s $Serial @args
    if ($LASTEXITCODE) { throw "ADB failed for $($args -join ' ')" }
}
function Key($key) { Device shell input keyevent $key | Out-Null }
function Measure-Pss {
    $info = Device shell dumpsys meminfo local.channelcast.tv
    $match = [regex]::Match(($info -join "`n"), 'TOTAL PSS:\s+(\d+)')
    if (!$match.Success) { throw 'Process memory measurement unavailable.' }
    return [int]$match.Groups[1].Value
}
function PlaybackLog { (Device logcat -d -s JellyCastPlayback) -join "`n" }

foreach ($trial in @('baseline', 'candidate', 'candidate', 'baseline')) {
    $apk = if ($trial -eq 'baseline') { $BaselineApk } else { $CandidateApk }
    Device install -r -d $apk | Out-Null
    Device shell am force-stop local.channelcast.tv | Out-Null
    $fixture = Start-Process -FilePath (Get-Command node).Source -ArgumentList @(
        'tests/tv-recovery-fixture.mjs', ('"' + $media + '"')) -WindowStyle Hidden -PassThru
    try {
        Start-Sleep -Seconds 2
        if ($fixture.HasExited) { throw 'Streaming fixture did not start.' }
        Device reverse tcp:38471 tcp:38478 | Out-Null
        Device logcat -c
        Device shell am start -W -n local.channelcast.tv/local.jellycast.tv.MainActivity --ez jellycast.preview true | Out-Null
        Start-Sleep -Seconds 4
        Key KEYCODE_DPAD_CENTER
        $deadline = [DateTime]::UtcNow.AddSeconds(30)
        while ((PlaybackLog) -notmatch 'initial original first_frame_ms=' -and [DateTime]::UtcNow -lt $deadline) {
            Start-Sleep -Milliseconds 350
        }
        if ((PlaybackLog) -notmatch 'initial original first_frame_ms=') { throw 'Playback did not begin.' }
        Start-Sleep -Seconds 4
        $samples = @(Measure-Pss)
        for ($batch = 0; $batch -lt 3; $batch++) {
            for ($cycle = 0; $cycle -lt 12; $cycle++) {
                Key KEYCODE_GUIDE
                Start-Sleep -Milliseconds 400
                Key KEYCODE_BACK
                Start-Sleep -Milliseconds 250
            }
            $samples += Measure-Pss
        }
        $events = [regex]::Matches((PlaybackLog), 'guide_(open|close) engine=(\d+) revision=(\d+) position_ms=(\d+) playing=true')
        $sessions = @($events | ForEach-Object { $_.Groups[2].Value + '/' + $_.Groups[3].Value } | Select-Object -Unique)
        if ($events.Count -ne 72 -or $sessions.Count -ne 1) {
            throw "$trial observed $($events.Count) guide events and $($sessions.Count) playback sessions."
        }
        [pscustomobject]@{ build = $trial; pssKiB = $samples; guideEvents = $events.Count; sessions = $sessions.Count } |
            ConvertTo-Json -Compress
    } finally {
        Device shell am force-stop local.channelcast.tv | Out-Null
        Device reverse --remove tcp:38471 | Out-Null
        if (!$fixture.HasExited) { Stop-Process -Id $fixture.Id }
    }
}
