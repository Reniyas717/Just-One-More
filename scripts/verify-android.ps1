param([string]$Serial, [ValidateSet('usage','full')][string]$Tracking = 'usage')

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $env:ANDROID_HOME) {
    $env:ANDROID_HOME = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else {
        Join-Path $env:LOCALAPPDATA 'Android/Sdk'
    }
}
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$deviceArgs = if ($Serial) { @('-s', $Serial) } else { @() }
$variant = $Tracking.Substring(0, 1).ToUpperInvariant() + $Tracking.Substring(1) + 'Debug'

Push-Location $root
try {
    & '.\gradlew.bat' ":app:assemble$variant" ":app:assemble${variant}AndroidTest"
    if ($LASTEXITCODE -ne 0) { throw 'APK build failed.' }
    & $adb @deviceArgs install -r "kotlin/app/build/outputs/apk/$Tracking/debug/app-$Tracking-debug.apk"
    if ($LASTEXITCODE -ne 0) { throw 'App install failed.' }
    & $adb @deviceArgs install -t -r "kotlin/app/build/outputs/apk/androidTest/$Tracking/debug/app-$Tracking-debug-androidTest.apk"
    if ($LASTEXITCODE -ne 0) { throw 'Test install failed.' }
    $result = & $adb @deviceArgs shell am instrument -w -r com.reniyas.justonemore.test/com.reniyas.justonemore.VerificationRunner
    $result
    if ($LASTEXITCODE -ne 0 -or ($result -join "`n") -notmatch 'INSTRUMENTATION_CODE: -1') {
        throw 'Device checks failed.'
    }
} finally {
    Pop-Location
}
