$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
if (-not (Test-Path $adb)) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { $adb = $cmd.Source } else { throw "adb not found. Install Android SDK Platform-Tools." }
}

Push-Location $root
try {
    & "$PSScriptRoot\setup-deps.ps1"
    Write-Host "Building debug APK..."
    .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed" }

    $apk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
    if (-not (Test-Path $apk)) { throw "APK not found at $apk" }

    Write-Host "Checking connected devices..."
    $devices = & $adb devices
    Write-Host $devices
    if ($devices -notmatch '\tdevice') {
        Write-Warning "No authorized Android device found. Plug in your Pixel 11 Pro and accept the USB debugging prompt, then re-run this script."
        exit 1
    }

    Write-Host "Installing $apk..."
    & $adb install -r -g $apk
    if ($LASTEXITCODE -ne 0) { throw "adb install failed" }

    & $adb shell pm grant com.skydive.pixel android.permission.RECORD_AUDIO 2>$null
    & $adb shell pm grant com.skydive.pixel android.permission.POST_NOTIFICATIONS 2>$null
    & $adb shell am start -n com.skydive.pixel/.ui.MainActivity

    Write-Host ""
    Write-Host "Installed & launched Skydive Pixel!"
    Write-Host "Next step on your Pixel 11 Pro:"
    Write-Host "  Enable 'Skydive Pixel Voice Agent' in Settings -> Accessibility -> Installed apps"
} finally {
    Pop-Location
}
