param([string]$Serial)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $env:ANDROID_HOME) {
    $env:ANDROID_HOME = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else {
        Join-Path $env:LOCALAPPDATA 'Android/Sdk'
    }
}
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$deviceArgs = if ($Serial) { @('-s', $Serial) } else { @() }

Push-Location $root
try {
    & '.\gradlew.bat' :app:assembleDebug :app:assembleDebugAndroidTest
    if ($LASTEXITCODE -ne 0) { throw 'APK build failed.' }
    & $adb @deviceArgs install -r 'kotlin/app/build/outputs/apk/debug/app-debug.apk'
    if ($LASTEXITCODE -ne 0) { throw 'App install failed.' }
    & $adb @deviceArgs install -r 'kotlin/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk'
    if ($LASTEXITCODE -ne 0) { throw 'Test install failed.' }
    $result = & $adb @deviceArgs shell am instrument -w com.reniyas.justonemore.test/com.reniyas.justonemore.VerificationRunner
    $result
    if ($LASTEXITCODE -ne 0 -or ($result -join "`n") -notmatch 'INSTRUMENTATION_CODE: -1') {
        throw 'Device checks failed.'
    }
} finally {
    Pop-Location
}
