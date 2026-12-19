param(
    [int]$FixturePort = 38475,
    [string]$Serial = 'emulator-5564',
    [string]$ScreenshotDirectory
)
# Use a disposable Android TV AVD with the direct-media fixture already linked.
$ErrorActionPreference = 'Stop'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$stationName = 'Studio Test ' + (Get-Date -Format 'HHmmss')
function TV {
    & $adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw 'ADB failed.' }
}
function Nodes([string]$xpath) {
    for ($attempt = 0; $attempt -lt 6; $attempt++) {
        TV shell uiautomator dump /sdcard/jellycast-studio.xml | Out-Null
        [xml]$report = (TV shell cat /sdcard/jellycast-studio.xml) -join ''
        $element = $report.SelectSingleNode($xpath)
        if ($element) { return $element }
    }
    throw "Missing Studio control $xpath"
}
function Tap($element) {
    if ($element.bounds -notmatch '\[(\d+),(\d+)\]\[(\d+),(\d+)\]') { throw 'Invalid bounds' }
    TV shell input tap ([int](([int]$Matches[1]+[int]$Matches[3])/2)) ([int](([int]$Matches[2]+[int]$Matches[4])/2))
}
function Named([string]$name) { Tap (Nodes "//node[@text='$name']") }
function Shot([string]$name) {
    if (!$ScreenshotDirectory) { return }
    New-Item -ItemType Directory -Force $ScreenshotDirectory | Out-Null
    TV shell screencap -p "/sdcard/$name.png"
    TV pull "/sdcard/$name.png" (Join-Path $ScreenshotDirectory "$name.png")
    TV shell rm "/sdcard/$name.png"
}
function Launch { TV shell am start -W -n local.channelcast.tv/local.jellycast.tv.MainActivity --ez jellycast.preview false }
TV reverse "tcp:$FixturePort" "tcp:$FixturePort"
try {
    TV install -r tv/app/build/outputs/apk/debug/app-debug.apk
    TV shell am force-stop local.channelcast.tv
    Launch
    $null=Nodes "//node[@text='Build a TV Station']"
    TV shell input keyevent KEYCODE_MENU KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_CENTER
    $null=Nodes "//node[@text='Build your own TV station']"
    Shot '01-station-builder'
    Named 'Recommended stations'
    $null=Nodes "//node[@content-desc='Action Movies']"
    Shot '02-recommendations'
    TV shell input keyevent KEYCODE_BACK
    Named 'Choose your content'
    $null=Nodes "//node[@content-desc='Action film 1']"
    Shot '03-movie-selection'
    Named 'Action film 1'
    Named 'TV Shows'
    $null=Nodes "//node[@content-desc='Comedy series 1']"
    Shot '04-series-selection'
    Named 'Comedy series 1'
    Named 'Review selection · 2'
    Named 'Personalise station'
    $null=Nodes "//node[@text='Make it your station']"
    $name=(Nodes "//node[@class='android.widget.EditText']") | Select-Object -First 1
    Tap $name
    TV shell input text ($stationName.Replace(" ","%s"))
    TV shell input keyevent KEYCODE_BACK
    Shot '07-personalisation'
    Named 'Preview station'
    $null=Nodes "//node[@text='Create Station']"
    $null=Nodes "//node[starts-with(@text,'1 movies  ·  1 series  ·  3 episodes')]"
    Shot '08-preview'
    Named 'Create Station'
    $null=Nodes "//node[@text='Your station is ready']"
    Shot '09-confirmation'
    Named 'Create another station'
    Named 'Filter by metadata'
    $null=Nodes "//node[@text='Personalise station']"
    Shot '05-metadata'
    TV shell input keyevent KEYCODE_BACK
    Named 'Public lists'
    $null=Nodes "//node[@text='Back to Station Builder']"
    Shot '06-public-lists'
    TV shell input keyevent KEYCODE_BACK
    Named 'Manage existing stations'
    $null=Nodes "//node[@content-desc='$stationName']"
    Shot '10-management'
    'Station Studio fixture created a mixed station and found it in management.'
} finally {
    TV shell am force-stop local.channelcast.tv
    TV reverse --remove "tcp:$FixturePort"
}
