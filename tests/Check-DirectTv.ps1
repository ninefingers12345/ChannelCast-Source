param(
    [string]$Serial = 'emulator-5564',
    [int]$FixturePort = 38477,
    [string]$OutputDirectory = 'builds',
    [switch]$Plex,
    [switch]$ExpectedNoLibraries,
    [switch]$ManualPlex,
    [switch]$PlexLocalFallback,
    [switch]$PlexRevoked,
    [switch]$CheckAudio,
    [switch]$CheckCaptions,
    [string]$Apk = 'tv/app/build/outputs/apk/debug/app-debug.apk',
    [switch]$Baseline,
    [switch]$StarterChannels,
    [switch]$Trending,
    [switch]$CheckLargeSelection,
    [switch]$CheckStartup,
    [switch]$CheckBackdrops,
    [switch]$CheckGuideRecovery,
    [switch]$CheckInterruptedRefresh,
    [ValidateSet('local.channelcast.tv','local.channelcast.tv.beta')]
    [string]$Package = 'local.channelcast.tv'
)
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
function TV {
    & $adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw 'ADB command failed.' }
}
function Find([string]$xpath, [switch]$RevealPlayer) {
    for ($attempt = 0; $attempt -lt 8; $attempt++) {
        if ($RevealPlayer) { TV shell input keyevent KEYCODE_DPAD_DOWN KEYCODE_DPAD_CENTER }
        TV shell uiautomator dump /sdcard/direct-setup-check.xml | Out-Null
        [xml]$tree = (TV shell cat /sdcard/direct-setup-check.xml) -join ''
        $view = $tree.SelectSingleNode($xpath)
        if ($view) { return $view }
        Start-Sleep -Milliseconds 350
    }
    throw "Missing TV screen element $xpath."
}
function Tap($view) {
    if ($view.bounds -notmatch '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') { throw 'Invalid control bounds.' }
    TV shell input tap ([int](([int]$Matches[1]+[int]$Matches[3])/2)) ([int](([int]$Matches[2]+[int]$Matches[4])/2)) | Out-Null
}
function Screenshot($name) {
    TV shell screencap -p /sdcard/direct-setup-check.png | Out-Null
    TV pull /sdcard/direct-setup-check.png (Join-Path $OutputDirectory $name) | Out-Null
}

TV reverse "tcp:$FixturePort" "tcp:$FixturePort" | Out-Null
try {
    $eventsUrl = "http://127.0.0.1:$FixturePort/events"
    $initialMedia = @((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq 'media' }).Count
    $initialLibraries = @((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq 'plex-libraries' }).Count
    $initialScans = @((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq 'plex-scan' }).Count
    if ($Baseline) { TV install -r -d $Apk }
    else { TV install -r $Apk }
    TV shell am force-stop $Package
    TV logcat -c
    TV shell am start -W -n "$Package/local.jellycast.tv.MainActivity" --ez jellycast.preview false --ez jellycast.setup true --es jellycast.plexFixture "http://127.0.0.1:$FixturePort" | Out-Null
    $provider = if ($Plex) { 'Plex' } else { 'Jellyfin' }
    $connect = Find "//node[@text='Connect to $provider']"
    Screenshot 'JellyCast-direct-welcome.png'
    Tap $connect
    if ($Plex) {
        if ($PlexRevoked) {
            $null = Find "//node[contains(@text,'Plex rejected this sign-in')]"
            if ((Invoke-RestMethod $eventsUrl) -notcontains 'plex-account-rejected') { throw 'Account validation did not run.' }
            'Revoked Plex account was rejected before server selection.'
            return
        }
        $server = Find "//node[@text='Fixture Plex']"
        $clock = [Diagnostics.Stopwatch]::StartNew()
        Tap $server
        if ($CheckStartup) {
            $null = Find "//node[@text='Connecting to Plex…']"
            Screenshot 'JellyCast-startup-simple.png'
        }
        if ($PlexLocalFallback) {
            $null = Find "//node[contains(@text,'could not resolve a Plex server address')]"
            Tap (Find "//node[@text='Allow HTTP on my local network']")
            Tap (Find "//node[translate(@text,'ABCDEFGHIJKLMNOPQRSTUVWXYZ','abcdefghijklmnopqrstuvwxyz')='allow and retry']")
        }
        if ($ExpectedNoLibraries) {
            $null = Find "//node[contains(@text,'returned no movie or TV libraries')]"
            "Plex linked the account and correctly reported empty library access."
            return
        }
        if ($ManualPlex) {
            $null = Find "//node[contains(@text,'no supported server addresses')]"
            Tap (Find "//node[@text='Enter server address manually']")
            Tap (Find "//node[@class='android.widget.EditText']")
            TV shell input text "http://127.0.0.1:$FixturePort"
            TV shell input keyevent KEYCODE_BACK
            Tap (Find "//node[@text='Connect']")
        }
    } else {
        Tap (Find "//node[@class='android.widget.EditText']")
        TV shell input text "http://127.0.0.1:$FixturePort"
        TV shell input keyevent KEYCODE_BACK
        Tap (Find "//node[@text='Continue']")
        Tap (Find "//node[@text='Use Quick Connect']")
    }
    $build = Find "//node[@text='Build channels']"
    if ($CheckLargeSelection) {
        $null = Find "//node[@text='1002 selected']"
        for ($row = 0; $row -lt 20; $row++) { TV shell input keyevent KEYCODE_DPAD_DOWN }
        $null = Find "//node[@focused='true' and @class='android.widget.ListView']"
        $first = Find "(//node[starts-with(@text,'Fixture library ')])[1]"
        if ($first.text -match ' [1-5]$') { throw 'The library list did not scroll.' }
        TV shell input keyevent KEYCODE_DPAD_RIGHT
        $null = Find "//node[@focused='true' and @text='Build channels']"
        TV shell input keyevent KEYCODE_DPAD_LEFT
        $null = Find "//node[@focused='true' and @class='android.widget.ListView']"
        $restored = Find "(//node[starts-with(@text,'Fixture library ')])[1]"
        if ($first.text -ne $restored.text) { throw 'The library scroll position changed.' }
        $null = Find "//node[@text='1002 selected']"
        Screenshot 'JellyCast-large-library-selection.png'
        'Right and Left retained list focus, scroll position and selected count in a 1,002-row library list.'
        return
    }
    if ($ManualPlex -or $PlexLocalFallback) {
        $events = Invoke-RestMethod $eventsUrl
        if ($events -notcontains 'plex-account-validated' -or $events -notcontains 'plex-identity' -or
            $events -contains 'plex-identity-with-token') {
            throw 'Plex account validation and unauthenticated server identity checks are required.'
        }
    }
    if ($Plex) {
        $elapsed = $clock.ElapsedMilliseconds
        $before = Invoke-RestMethod $eventsUrl
        $libraryCalls = @($before | Where-Object { $_ -eq 'plex-libraries' }).Count - $initialLibraries
        $expected = if ($Baseline) { 2 } else { 1 }
        if ($libraryCalls -ne $expected) {
            throw "Plex discovery made $libraryCalls library requests. Expected $expected."
        }
        if (@($before | Where-Object { $_ -eq 'plex-scan' }).Count -ne $initialScans) {
            throw 'Plex retrieved media metadata before confirming libraries.'
        }
        "Plex server selection to library picker: ${elapsed}ms and $libraryCalls library requests, including Android UI inspection."
        if ($Baseline) { return }
    }
    $playlists = Find "//node[@text='Discover playlists now']"
    if ($playlists.checked -eq 'false') { Tap $playlists }
    if ($Plex) {
        $collections = Find "//node[@text='Discover collections now']"
        if ($collections.checked -eq 'false') { Tap $collections }
    }
    Screenshot "JellyCast-direct-$provider-libraries.png"
    Tap $build
    if ($CheckStartup) {
        $null = Find "//node[contains(@text,'Library 1 of 2')]"
        Screenshot 'JellyCast-startup-extended.png'
    } elseif ($Plex -and $env:JELLYCAST_FIXTURE_SCAN_DELAY) {
        $null = Find "//node[@text='Building your channels']"
        Screenshot 'JellyCast-setup-progress.png'
    }
    $setup = Find "//node[@text='Choose starter channels' or @text='Comedy TV']"
    if ($StarterChannels -and $setup.text -ne 'Choose starter channels') { throw 'Expected first-run starter channels.' }
    if ($setup.text -eq 'Choose starter channels') {
        if ($StarterChannels) {
            $null = Find "//node[starts-with(@text,'Movie genres') and contains(@text,'1 of 2 selected')]"
            $null = Find "//node[starts-with(@text,'Playlists') and contains(@text,'2 of 2 selected')]"
            $null = Find "//node[starts-with(@text,'Collections') and contains(@text,'0 of 1 selected')]"
            $null = Find "//node[starts-with(@text,'Networks') and contains(@text,'0 of 1 selected')]"
            $null = Find "//node[starts-with(@text,'Categories') and contains(@text,'0 of')]"
            Screenshot 'JellyCast-TV-starter-channels.png'
        }
        Tap (Find "//node[starts-with(@text,'TV genres') and contains(@text,'1 of 1 selected')]")
        $null = Find "//node[@text='Comedy TV' and @checked='true']"
        Tap (Find "//node[@text='CONFIRM SELECTION' or @text='Confirm selection']")
        if ($Trending) {
            Tap (Find "//node[starts-with(@text,'Smart Channels')]")
            Tap (Find "//node[@text='Trending Films' and @checked='false']")
            Tap (Find "//node[@text='CONFIRM SELECTION' or @text='Confirm selection']")
        }
        Tap (Find "//node[@text='Open TV guide']")
    }
    $guideChannel = if ($Trending) { "Trending Films" } else { "Comedy TV" }
    $null = Find "//node[@text='$guideChannel']"
    $null = Find "//node[@text='Action Movies']"
    if ($Trending) { $null = Find "//node[@text='Trending Films']" }
    $null = Find "//node[@text='Friday Night Films']"
    if ($CheckBackdrops) {
        foreach ($entry in @(@('Action Movies','movie'), @('Comedy TV','series'))) {
            $kind = $entry[1]
            $target = $entry[0]
            for ($n = 0; $n -lt 6; $n++) {
                $current = Find "//node[@focused='true']"
                if ($current.'content-desc' -like "$target,*") { break }
                TV shell input keyevent $(if ($kind -eq 'movie') { 'KEYCODE_DPAD_UP' } else { 'KEYCODE_DPAD_DOWN' })
            }
            $null = Find "//node[@focused='true' and starts-with(@content-desc,'$target,')]"
            $deadline = (Get-Date).AddSeconds(8)
            while ((Invoke-RestMethod $eventsUrl) -notcontains "backdrop-$kind" -and (Get-Date) -lt $deadline) {
                Start-Sleep -Milliseconds 200
            }
            if ((Invoke-RestMethod $eventsUrl) -notcontains "backdrop-$kind") { throw "$provider did not request $kind backdrop." }
            Start-Sleep -Milliseconds 500
            Screenshot "JellyCast-$provider-$kind-backdrop.png"
        }
    }
    Screenshot "JellyCast-direct-$provider-guide.png"
    if (@((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq 'media' }).Count -ne $initialMedia) {
        throw 'Browsing initiated upstream playback.'
    }
    TV shell am force-stop $Package
    TV reverse --remove "tcp:$FixturePort" | Out-Null
    TV shell am start -W -n "$Package/local.jellycast.tv.MainActivity" --ez jellycast.preview false | Out-Null
    $null = Find "//node[@text='$guideChannel']"
    TV reverse "tcp:$FixturePort" "tcp:$FixturePort" | Out-Null
    TV shell input keyevent KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
    for ($i = 0; $i -lt 25; $i++) {
        $log = (TV logcat -d -s JellyCastPlayback) -join ' '
        if ($log -match 'initial original first_frame_ms=') { break }
        Start-Sleep -Milliseconds 750
    }
    if ($log -notmatch 'initial original first_frame_ms=') { throw 'No direct-play first frame.' }
    if (@((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq 'media' }).Count -le $initialMedia) {
        throw 'No direct media request reached the fixture.'
    }
    if ($CheckAudio) {
        $tunes = [regex]::Matches($log, 'authorised_ms=').Count
        if ($CheckCaptions) {
            TV shell input keyevent KEYCODE_MEDIA_AUDIO_TRACK
        } else {
            $audio = Find "//node[@text='Audio tracks']" -RevealPlayer
            if (((TV shell cat /sdcard/direct-setup-check.xml) -join '') -match 'resource-id="[^"]*:id/exo_settings"') {
                throw 'Media3 speed settings are still visible in the player.'
            }
            Screenshot 'JellyCast-player-controls.png'
            Tap $audio
        }
        $second = Find "//node[contains(@text,'French')]"
        Screenshot 'JellyCast-audio-tracks.png'
        Tap $second
        Start-Sleep -Milliseconds 1200
        if ($CheckCaptions) { TV shell input keyevent KEYCODE_MEDIA_AUDIO_TRACK }
        else { Tap (Find "//node[@text='Audio tracks']" -RevealPlayer) }
        $null = Find "//node[contains(@text,'French') and @checked='true']"
        if ([regex]::Matches(((TV logcat -d -s JellyCastPlayback) -join ' '), 'authorised_ms=').Count -ne $tunes) {
            throw 'Audio selection started a new programme stream.'
        }
        TV shell input keyevent KEYCODE_BACK
        'Selected French audio without retuning the programme.'
    }
    if ($CheckCaptions) {
        $tunes = [regex]::Matches(((TV logcat -d -s JellyCastPlayback) -join ' '), 'authorised_ms=').Count
        TV shell input keyevent KEYCODE_CAPTIONS
        Tap (Find "//node[contains(@text,'English') and @checkable='true']")
        Start-Sleep -Milliseconds 1200
        TV shell input keyevent KEYCODE_CAPTIONS
        $null = Find "//node[contains(@text,'English') and @checked='true']"
        Tap (Find "//node[@text='Off' and @checkable='true']")
        Start-Sleep -Milliseconds 1200
        TV shell input keyevent KEYCODE_CAPTIONS
        $null = Find "//node[@text='Off' and @checked='true']"
        TV shell input keyevent KEYCODE_BACK
        $trackLog = (TV logcat -d -s JellyCastPlayback) -join ' '
        if ([regex]::Matches($trackLog, 'authorised_ms=').Count -ne $tunes -or
            $trackLog -notmatch 'dimensions=3840x2160') {
            throw 'Caption selection retuned playback or the source was not 4K.'
        }
        'Enabled and disabled subtitles during original 4K playback without retuning.'
    }
    Start-Sleep -Seconds 5
    if ($CheckCaptions) { TV shell input keyevent KEYCODE_GUIDE }
    else { TV shell input keyevent KEYCODE_DPAD_UP }
    Start-Sleep -Seconds 1
    if ($CheckCaptions) { TV shell input keyevent KEYCODE_BACK }
    else { TV shell input keyevent KEYCODE_DPAD_DOWN KEYCODE_DPAD_RIGHT KEYCODE_BACK }
    Start-Sleep -Seconds 1
    $log = (TV logcat -d -s JellyCastPlayback) -join ' '
    $window = [regex]::Match($log, 'guide_open engine=(\d+) revision=(\d+) position_ms=(\d+) playing=true.*guide_close engine=\1 revision=\2 position_ms=(\d+) playing=true')
    if (!$window.Success -or [long]$window.Groups[4].Value -le [long]$window.Groups[3].Value) {
        throw 'Guide Back did not retain the direct player and playback position.'
    }
    TV shell am force-stop $Package
    TV logcat -c
    TV shell am start -W -n "$Package/local.jellycast.tv.MainActivity" --ez jellycast.preview false | Out-Null
    $null = Find "//node[@text='ChannelCast']"
    $timer = [Diagnostics.Stopwatch]::StartNew()
    do {
        $log = (TV logcat -d -s JellyCastPlayback) -join ' '
        if ($log -match 'initial original first_frame_ms=') { break }
        Start-Sleep -Milliseconds 500
    } while ($timer.Elapsed.TotalSeconds -lt 30)
    if ($log -notmatch 'guide_open engine=' -or $log -notmatch 'initial original first_frame_ms=') {
        throw 'Saved connection did not restore live playback in the guide preview.'
    }
    Screenshot "JellyCast-direct-$provider-resume.png"
    if ($CheckGuideRecovery) {
        TV shell input keyevent KEYCODE_BACK
        TV shell input keyevent KEYCODE_BACK
        Tap (Find "//node[@text='Manage Channels']")
        $visible = Find "//node[contains(@text,'visible channels')]"
        if ($visible.text -notmatch '^[1-9]') { throw 'Expected a populated guide.' }
        function MenuAction($name) {
            for ($i=0; $i -lt 15; $i++) {
                $focused = Find "//node[@focused='true']"
                if ($focused.'content-desc' -eq $name) { TV shell input keyevent KEYCODE_DPAD_CENTER; return }
                TV shell input keyevent KEYCODE_DPAD_DOWN
            }
            throw "Could not reach $name"
        }
        $scanEvent = if ($Plex) { 'plex-scan' } else { 'scan' }
        $scanCount = @((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq $scanEvent }).Count
        Invoke-RestMethod -Method Post "http://127.0.0.1:$FixturePort/fixture-scan-fault?mode=unauthorised" | Out-Null
        MenuAction 'Refresh entire guide'
        $null = Find "//node[contains(@text,'future schedules updated')]"
        MenuAction 'Refresh current channel schedule'
        $null = Find "//node[contains(@text,'1 future schedules updated')]"
        if (@((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq $scanEvent }).Count -ne $scanCount) {
            throw 'Schedule-only refresh contacted the media library.'
        }
        TV shell input keyevent KEYCODE_DPAD_UP
        Invoke-RestMethod -Method Post "http://127.0.0.1:$FixturePort/fixture-scan-fault?mode=empty" | Out-Null
        MenuAction 'Synchronise media library'
        $null = Find "//node[contains(@text,'no playable titles')]"
        Tap (Find "//node[translate(@text,'ABCDEFGHIJKLMNOPQRSTUVWXYZ','abcdefghijklmnopqrstuvwxyz')='continue']")
        Start-Sleep -Milliseconds 650
        if ($CheckInterruptedRefresh) {
            Invoke-RestMethod -Method Post "http://127.0.0.1:$FixturePort/fixture-scan-fault?mode=unauthorised" | Out-Null
            MenuAction 'Synchronise media library'
            $null = Find "//node[contains(@text,'rejected access')]"
            Tap (Find "//node[translate(@text,'ABCDEFGHIJKLMNOPQRSTUVWXYZ','abcdefghijklmnopqrstuvwxyz')='continue']")
            Start-Sleep -Milliseconds 650
        }
        TV shell input keyevent KEYCODE_BACK
        Tap (Find "//node[@text='Programme Guide']")
        $null = Find "//node[@text='Action Movies']"
        $still = (TV logcat -d -s JellyCastPlayback) -join ' '
        if ($still -notmatch 'guide_close engine=(\d+) revision=(\d+).*guide_open engine=\1 revision=\2') {
            throw 'A failed refresh did not preserve the playback session.'
        }
        if ($CheckInterruptedRefresh) {
            TV shell input keyevent KEYCODE_BACK
            TV shell input keyevent KEYCODE_BACK
            Tap (Find "//node[@text='Manage Channels']")
            Invoke-RestMethod -Method Post "http://127.0.0.1:$FixturePort/fixture-scan-fault?mode=delay" | Out-Null
            $before = @((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq 'scan-delayed' }).Count
            MenuAction 'Synchronise media library'
            $deadline = (Get-Date).AddSeconds(8)
            while (@((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq 'scan-delayed' }).Count -eq $before -and
                (Get-Date) -lt $deadline) { Start-Sleep -Milliseconds 200 }
            if (@((Invoke-RestMethod $eventsUrl) | Where-Object { $_ -eq 'scan-delayed' }).Count -eq $before) {
                throw 'Could not interrupt a request that had entered the fixture.'
            }
        }
        TV shell am force-stop $Package
        if ($CheckInterruptedRefresh) { TV reverse --remove "tcp:$FixturePort" | Out-Null }
        Invoke-RestMethod -Method Post "http://127.0.0.1:$FixturePort/fixture-scan-fault?mode=" | Out-Null
        TV shell am start -W -n "$Package/local.jellycast.tv.MainActivity" --ez jellycast.preview false | Out-Null
        $null = Find "//node[@text='Action Movies']"
        if ($CheckInterruptedRefresh) { TV reverse "tcp:$FixturePort" "tcp:$FixturePort" | Out-Null }
        "$provider retained playback during refresh and kept the populated guide after an empty library sync and restart."
    }
    "$provider sign-in, library selection, automatic channels, offline guide restore, original streaming and guide Back passed."
} finally {
    TV shell am force-stop $Package
    TV reverse --remove "tcp:$FixturePort"
}
