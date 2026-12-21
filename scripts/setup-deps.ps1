$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$libsDir = Join-Path $root 'app\libs'
New-Item -ItemType Directory -Force -Path $libsDir | Out-Null

$aar = Join-Path $libsDir 'sherpa-onnx-2.0.4.aar'
$url = 'https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar'

if ((Test-Path $aar) -and ((Get-Item $aar).Length -gt 10MB)) {
    Write-Host "Already present: $aar"
    exit 0
}

Write-Host "Downloading sherpa-onnx-2.0.4.aar..."
curl.exe -fL --retry 3 -o $aar $url
if ($LASTEXITCODE -ne 0) { throw "Failed to download $url" }
Write-Host ("Downloaded {0:N1} MB -> {1}" -f ((Get-Item $aar).Length / 1MB), $aar)
