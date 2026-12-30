$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
if (-not (Test-Path $adb)) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { $adb = $cmd.Source } else { throw "adb not found. Install Android SDK Platform-Tools." }
}

Push-Location $root
try {
    Write-Host "Building debug APK..."
    .\gradlew.bat assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed" }

    $apk = Join-Path $root 'app\build\outputs\apk\debug\app-debug.apk'
    if (-not (Test-Path $apk)) { throw "APK not found at $apk" }

    Write-Host "Checking connected devices..."
    $devices = & $adb devices
    Write-Host $devices
    if (@($devices -match '\tdevice$').Count -ne 1) {
        Write-Warning "Connect one Pixel and accept the USB debugging prompt."
        exit 1
    }

    Write-Host "Installing $apk..."
    & $adb install -r -g $apk
    if ($LASTEXITCODE -ne 0) { throw "adb install failed" }

    & $adb shell am start -W -n com.skydive.pixel/.ui.MainActivity
    if ($LASTEXITCODE -ne 0) { throw "Could not start Skydive" }

    Write-Host ""
    Write-Host "Installed & launched Skydive Pixel!"
    Write-Host "On your Pixel:"
    Write-Host "  Enable 'Skydive Pixel' in Settings -> Accessibility -> Installed apps"
} finally {
    Pop-Location
}
