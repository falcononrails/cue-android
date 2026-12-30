param(
    [switch]$SkipVlm,
    [switch]$UseMoonshine,
    [switch]$Portable
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$cache = Join-Path $root 'models'
$manifest = Get-Content -Raw (Join-Path $root 'app\src\main\resources\skydive-models.json') | ConvertFrom-Json
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
if (-not (Test-Path $adb)) { $adb = (Get-Command adb -ErrorAction Stop).Source }
$devices = & $adb devices
if (@($devices -match '\tdevice$').Count -ne 1) { throw "Connect one Android device and accept the USB debugging prompt." }
if (-not (& $adb shell pm path com.skydive.pixel)) { throw "Install Skydive first." }

$chip = (& $adb shell getprop ro.soc.model | Out-String).Trim() -replace '^Google\s+', ''
$remote = '/sdcard/Android/data/com.skydive.pixel/files/models'
& $adb shell "mkdir -p $remote"
if ($LASTEXITCODE) { throw "Could not access the models folder" }
New-Item -ItemType Directory -Force -Path $cache | Out-Null

function Install-SkydiveModel($model) {
    $file = Join-Path $cache $model.filename
    $target = $model.filename -replace '\.tar\.bz2$', ''
    $archive = $model.kind -eq 'STT_SHERPA_ARCHIVE'
    if ($archive) {
        & $adb shell "test -s $remote/$target/tokens.txt"
    } else {
        & $adb shell "test `$(stat -c %s $remote/$target 2>/dev/null || echo 0) = $($model.sizeBytes)"
    }
    if ($LASTEXITCODE -eq 0) {
        Write-Host "Already installed: $($model.title)"
        return
    }

    if (-not (Test-Path -LiteralPath $file) -or (Get-FileHash -LiteralPath $file).Hash -ne $model.sha256) {
        Write-Host "Downloading $($model.title) ($($model.subtitle))"
        curl.exe -fsSL --retry 3 -o "$file.part" $model.downloadUrl
        if ($LASTEXITCODE -or (Get-FileHash -LiteralPath "$file.part").Hash -ne $model.sha256) {
            throw "Could not verify $target"
        }
        Move-Item -LiteralPath "$file.part" -Destination $file -Force
    }
    $source = $file
    if ($archive) {
        tar -xjf $file -C $cache
        if ($LASTEXITCODE) { throw "Could not extract $target" }
        $source = Join-Path $cache $target
    }
    Write-Host "Copying $target"
    $stage = "$remote/$target.$([guid]::NewGuid().ToString('N')).part"
    & $adb push $source $stage
    if ($LASTEXITCODE) { throw "Could not copy $target" }
    & $adb shell "mv -T $stage $remote/$target"
    if ($LASTEXITCODE) { throw "Could not install $target. Check the existing model folder." }
}

Install-SkydiveModel ($manifest | Where-Object kind -eq 'VAD_ONNX')
$speechId = if ($UseMoonshine) { 'moonshine-tiny-en-int8' } else { 'parakeet-tdt-v3-int8' }
Install-SkydiveModel ($manifest | Where-Object id -eq $speechId)
if (-not $SkipVlm) {
    $vision = $manifest | Where-Object {
        $_.kind -eq 'VLM_LITERT' -and (-not $_.tensor -or (-not $Portable -and $_.tensor -eq $chip))
    } | Select-Object -First 1
    Write-Host "Vision model: $($vision.filename)"
    Install-SkydiveModel $vision
}
