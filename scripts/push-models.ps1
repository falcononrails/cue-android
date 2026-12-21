param(
    [switch]$SkipVlm,
    [switch]$UseMoonshine
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$cache = Join-Path $root 'models'
New-Item -ItemType Directory -Force -Path $cache | Out-Null

$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
if (-not (Test-Path $adb)) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { $adb = $cmd.Source } else { throw "adb not found." }
}

$devices = & $adb devices
if ($devices -notmatch '\tdevice') {
    throw "No authorized Android device connected. Replug Pixel 11 Pro and enable USB debugging."
}

$remoteDir = '/sdcard/Android/data/com.skydive.pixel/files/models'
& $adb shell "mkdir -p $remoteDir"

function Ensure-Download($url, $outFile) {
    if ((Test-Path $outFile) -and ((Get-Item $outFile).Length -gt 100KB)) {
        Write-Host "Using cached: $outFile"
        return
    }
    Write-Host "Downloading $url ..."
    curl.exe -fL --retry 3 -o "$outFile.part" $url
    if ($LASTEXITCODE -ne 0) { throw "Failed downloading $url" }
    Move-Item -Force "$outFile.part" $outFile
}

# 1. Silero VAD v5
$vad = Join-Path $cache 'silero_vad_v5.onnx'
Ensure-Download 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad_v5.onnx' $vad
Write-Host "Pushing Silero VAD v5..."
& $adb push $vad "$remoteDir/silero_vad_v5.onnx"

# 2. Local STT (Parakeet TDT 0.6B v3 int8 or Moonshine Tiny EN int8)
if ($UseMoonshine) {
    $sttName = 'sherpa-onnx-moonshine-tiny-en-int8'
    $sttUrl = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-tiny-en-int8.tar.bz2'
} else {
    $sttName = 'sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8'
    $sttUrl = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2'
}

$sttDir = Join-Path $cache $sttName
$sttArc = Join-Path $cache "$sttName.tar.bz2"
if (-not (Test-Path (Join-Path $sttDir 'tokens.txt'))) {
    Ensure-Download $sttUrl $sttArc
    Write-Host "Extracting $sttName ..."
    tar -xjf $sttArc -C $cache
    if ($LASTEXITCODE -ne 0) { throw "Failed extracting $sttArc (install 7-Zip or use Windows tar with bzip2)" }
}
Write-Host "Pushing $sttName..."
& $adb push $sttDir "$remoteDir/"

# 3. Gemma 4 E2B IT (Google Tensor G6 NPU)
if (-not $SkipVlm) {
    $vlmName = 'gemma-4-E2B-it_Google_Tensor_G6.litertlm'
    $vlmPath = Join-Path $cache $vlmName
    Ensure-Download "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/$vlmName" $vlmPath
    Write-Host "Pushing Gemma 4 E2B Tensor G6 NPU model (3.29 GB)..."
    & $adb push $vlmPath "$remoteDir/$vlmName"
}

Write-Host "All models pushed to $remoteDir!"
