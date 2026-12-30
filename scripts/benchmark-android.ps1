param([switch]$Portable)

$ErrorActionPreference = 'Stop'
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
if (-not (Test-Path $adb)) { $adb = (Get-Command adb -ErrorAction Stop).Source }
$devices = & $adb devices
if (@($devices -match '\tdevice$').Count -ne 1) { throw "Connect one Android device and accept the USB debugging prompt." }
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    .\gradlew.bat assembleDebug assembleDebugAndroidTest
    if ($LASTEXITCODE) { throw "Build failed" }
    $apk = 'app/build/outputs/apk/debug/app-debug.apk'
    & $adb install -r $apk
    if ($LASTEXITCODE) { throw "Could not install Cue" }
    & $adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
    if ($LASTEXITCODE) { throw "Could not install the benchmark" }
    try {
        $extra = @()
        if ($Portable) { $extra = @('-e', 'visionModel', 'gemma-4-e2b-general') }
        $start = (& $adb shell 'date "+%m-%d %H:%M:%S.000"').Trim()
        $result = & $adb shell am instrument -w -e cueBench true @extra io.github.falcononrails.cue.test/androidx.test.runner.AndroidJUnitRunner
        $result | Write-Output
        & $adb logcat -d -T $start -s CueBench:I
        if (-not ($result -match '^OK \(')) { throw "Benchmark failed. Check the installed models." }
    } finally {
        # Instrumentation force-stops the accessibility service. Reinstall in place to rebind it.
        & $adb uninstall io.github.falcononrails.cue.test
        & $adb install -r $apk
        if ($LASTEXITCODE) { throw "Could not restore Cue" }
        & $adb shell am start -W -n io.github.falcononrails.cue/.ui.MainActivity
    }
} finally {
    Pop-Location
}
