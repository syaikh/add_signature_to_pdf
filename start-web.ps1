# start-web.ps1 - Start PDF Signer web interface
# Usage: .\start-web.ps1 [[-Port] <int>] [[-Host] <string>]

param(
    [int]$Port = 8000,
    [string]$Host = "127.0.0.1"
)

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$PythonExe = Join-Path $ScriptDir ".venv\Scripts\python.exe"

if (-not (Test-Path $PythonExe)) {
    Write-Host "Error: Virtual environment not found at $PythonExe"
    Write-Host "Create one with: uv sync --extra web"
    exit 1
}

$Check = & $PythonExe -c "import uvicorn" 2>&1
if ($LASTEXITCODE -ne 0) {
    Write-Host "Error: uvicorn not installed. Run: uv sync --extra web"
    exit 1
}

$AuthStatus = if ($env:AUTH_REQUIRED -eq "true") { "enabled (set API_KEY)" } else { "disabled" }

Write-Host "=== PDF Signer Web ==="
Write-Host "  URL:      http://localhost:$Port"
Write-Host "  Auth:     $AuthStatus"
Write-Host ""
Write-Host "Starting server..."

& $PythonExe -m uvicorn web.app:app --host $Host --port $Port --reload
