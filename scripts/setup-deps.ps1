$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    .\gradlew.bat :app:downloadSherpaAar
    if ($LASTEXITCODE -ne 0) { throw "Could not prepare sherpa-onnx" }
} finally {
    Pop-Location
}
