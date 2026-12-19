param([string]$Scenario='missing', [int]$FixturePort=38476)
$ErrorActionPreference='Stop'
$a="$env:LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
$device='emulator-5564'
function TV { & $a -s $device @args; if ($LASTEXITCODE -ne 0) {throw 'ADB failed.'} }
function Log { (TV logcat -d -s JellyCastPlayback) -join "`n" }
function Wait-Log($pattern) {
    $timeout=[Diagnostics.Stopwatch]::StartNew()
    do {
        if ((Log) -match $pattern) {return}
        Start-Sleep -Milliseconds 350
    } while ($timeout.Elapsed.TotalSeconds -lt 45)
    throw "Missing playback log: $pattern. $(Log)"
}
function KeepAwake {
    $window=(TV shell dumpsys window windows)-join "`n"
    return $window -match '(?s)Window #\d+ Window\{[^\n]*local\.jellycast\.tv/(?:local\.jellycast\.tv)?\.MainActivity[^\n]*\}.*?(?=\n  Window #|\z)' -and
        $Matches[0] -match 'KEEP_SCREEN_ON'
}
TV reverse tcp:38471 "tcp:$FixturePort"
try {
    TV install -r 'tv/app/build/outputs/apk/debug/app-debug.apk'
    TV shell am force-stop local.channelcast.tv
    TV logcat -c
    TV shell am start -W -n local.channelcast.tv/local.jellycast.tv.MainActivity --ez jellycast.preview true
    Start-Sleep -Seconds 4
    TV shell input keyevent KEYCODE_DPAD_CENTER
    if ($Scenario -eq 'outage') {
        Wait-Log 'category=connection.*skip=false delay_ms=30000'
        if ((Log) -match 'skip=true|recovery_next') { throw 'A server outage advanced the schedule.' }
        if (KeepAwake) { throw 'Reconnect backoff should permit normal inactivity.' }
        'The server outage reached controlled backoff without changing programme.'
        return
    }
    if($Scenario -eq 'missing') {
        Wait-Log 'category=media.*attempt=1.*compatibility=false skip=false'
        Wait-Log 'category=media.*attempt=2.*compatibility=true skip=false'
        Wait-Log 'converted=true.*skip=true'
        Wait-Log 'recovery_next original first_frame_ms='
    } elseif ($Scenario -eq 'temporary') {
        Wait-Log 'category=connection.*skip=false'
        Wait-Log 'recovery original first_frame_ms='
        if ((Log) -match 'skip=true') { throw 'A temporary server error skipped the programme.' }
    } else {
        Wait-Log 'initial original first_frame_ms='
    }
    if(!(KeepAwake)){throw 'Window is not kept awake while playing.'}
    Start-Sleep -Milliseconds 3400
    TV shell input keyevent KEYCODE_DPAD_UP
    Wait-Log 'guide_mini_open'
    if(!(KeepAwake)){throw 'Mini Guide cleared the awake flag.'}
    TV shell input keyevent KEYCODE_BACK KEYCODE_BACK
    Wait-Log 'guide_open engine='
    if(!(KeepAwake)){throw 'Full Guide cleared the awake flag.'}
    TV shell input keyevent KEYCODE_BACK KEYCODE_MEDIA_PAUSE
    Start-Sleep -Milliseconds 800
    if(KeepAwake){throw 'Pause did not clear the awake flag.'}
    TV shell input keyevent KEYCODE_MEDIA_PLAY
    Start-Sleep -Milliseconds 700
    if(!(KeepAwake)){throw 'Resume did not restore the awake flag.'}
    TV shell input keyevent KEYCODE_MEDIA_STOP
    Start-Sleep -Milliseconds 800
    if(KeepAwake){throw 'Stop did not clear the awake flag.'}
    'Playback, guide overlays, pause/resume and stop maintained the expected window flags.'
} finally {
    TV shell am force-stop local.channelcast.tv
    TV reverse --remove tcp:38471
}
