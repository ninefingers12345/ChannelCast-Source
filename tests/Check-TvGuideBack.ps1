param(
    [string]$Serial = 'emulator-5564',
    [int]$FixturePort = 38478,
    [string]$Apk = 'tv/app/build/outputs/apk/debug/app-debug.apk',
    [string]$ScreenshotDirectory
)
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
function Device {
    & $adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw "ADB failed for $($args -join ' ')." }
}
function Key([string[]]$keys) { Device shell input keyevent @keys | Out-Null }
function Capture([string]$name) {
    if (!$ScreenshotDirectory) { return }
    New-Item -ItemType Directory -Force -Path $ScreenshotDirectory | Out-Null
    $remote = "/sdcard/$name.png"
    Device shell screencap -p $remote
    Device pull $remote (Join-Path $ScreenshotDirectory "$name.png")
    Device shell rm $remote
}
function GuideFocus {
    Device shell uiautomator dump /sdcard/jellycast-guide-focus.xml | Out-Null
    [xml]$tree = (Device shell cat /sdcard/jellycast-guide-focus.xml) -join ''
    return $tree.SelectSingleNode('//node[@focused="true"]')
}
function PlaybackLog { (Device logcat -d -s JellyCastPlayback) -join "`n" }
function Wait-Log([string]$pattern, [int]$count = 1) {
    $timeout = [Diagnostics.Stopwatch]::StartNew()
    do {
        $matches = [regex]::Matches((PlaybackLog), $pattern)
        if ($matches.Count -ge $count) { return $matches[$count - 1] }
        Start-Sleep -Milliseconds 400
    } while ($timeout.Elapsed.TotalSeconds -lt 35)
    throw "Missing '$pattern' occurrence $count. $(PlaybackLog)"
}
function Guide-Event($eventName, $count) {
    Wait-Log "guide_$eventName engine=(\d+) revision=(\d+) position_ms=(\d+) playing=(true|false)" $count
}
function Open-Guide([int]$count) {
    Key @('KEYCODE_DPAD_UP')
    Guide-Event open $count
}
function SamePlayback($open, $close, [bool]$paused = $false) {
    $from = [long]$open.Groups[3].Value
    $to = [long]$close.Groups[3].Value
    $expectedPlaying = if ($paused) { 'false' } else { 'true' }
    if ($open.Groups[1].Value -ne $close.Groups[1].Value -or
        $open.Groups[2].Value -ne $close.Groups[2].Value -or
        $open.Groups[4].Value -ne $expectedPlaying -or $close.Groups[4].Value -ne $expectedPlaying -or
        ($paused -and $from -ne $to) -or (!$paused -and $from -ge $to)) {
        throw "Playback changed across the guide. $open | $close"
    }
    "Same player and session across guide. Position $from → $to ms. Playing $expectedPlaying."
}

Device reverse tcp:38471 "tcp:$FixturePort"
try {
    Device install -r $Apk
    Device shell am force-stop local.channelcast.tv
    Device logcat -c
    Device shell am start -W -n local.channelcast.tv/local.jellycast.tv.MainActivity --ez jellycast.preview true
    Start-Sleep -Seconds 4
    Key @('KEYCODE_DPAD_CENTER')
    $null = Wait-Log 'initial original first_frame_ms='
    Start-Sleep -Milliseconds 3200
    Key @('KEYCODE_DPAD_CENTER')
    $null = Wait-Log 'controls_visible=true'
    Capture 'JellyCast-TV-player-controls'
    Start-Sleep -Milliseconds 3500
    if ([regex]::Matches((PlaybackLog),'controls_visible=(true|false)')[-1].Value -ne 'controls_visible=false') {
        throw 'Playback controls did not time out.'
    }
    Key @('KEYCODE_DPAD_DOWN')
    $mini = Guide-Event mini_open 1
    Capture 'JellyCast-TV-mini-guide'
    Key @('KEYCODE_BACK')
    SamePlayback $mini (Guide-Event mini_close 1)
    $live = Open-Guide 1
    Key @('KEYCODE_DPAD_DOWN','KEYCODE_DPAD_RIGHT')
    if (!(GuideFocus).'content-desc') { throw 'Expected a programme to be focused.' }
    Key @('KEYCODE_BACK')
    SamePlayback $live (Guide-Event close 1)

    $null = Open-Guide 2
    Key @('KEYCODE_DPAD_RIGHT','KEYCODE_DPAD_CENTER')
    $null = Wait-Log 'guide original first_frame_ms='
    $vod = Open-Guide 3
    Capture 'JellyCast-TV-guide-navigation'
    Key @('KEYCODE_BACK')
    SamePlayback $vod (Guide-Event close 3)
    if ([long]$vod.Groups[3].Value -gt 45000) { throw 'Expected an on-demand start near the beginning.' }

    Key @('KEYCODE_MEDIA_FAST_FORWARD')
    Key @('KEYCODE_MEDIA_PAUSE')
    $seeked = Open-Guide 4
    Key @('KEYCODE_DPAD_DOWN','KEYCODE_BACK')
    SamePlayback $seeked (Guide-Event close 4) $true
    if ([long]$seeked.Groups[3].Value -lt 25000) { throw 'Fast forward did not move playback to the expected position.' }
} finally {
    Device shell am force-stop local.channelcast.tv
    Device reverse --remove tcp:38471
}
