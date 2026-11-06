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

Write-Host "=== PDF Signer Web ==="
Write-Host "  URL:      http://localhost:$Port"

if ($env:LOGIN_USERNAME -and $env:LOGIN_PASSWORD) {
    Write-Host "  Auth:     login enabled (user: $($env:LOGIN_USERNAME))"
} elseif ($env:API_KEY) {
    Write-Host "  Auth:     API key mode — the browser will ask for the key"
    Write-Host "  Hint:     Set `$env:LOGIN_USERNAME and `$env:LOGIN_PASSWORD"
    Write-Host "            for a normal login screen instead"
} else {
    Write-Host "  Auth:     DISABLED — open to anyone who can reach this port"
    Write-Host "  Hint:     Set `$env:LOGIN_USERNAME = 'admin'"
    Write-Host "            `$env:LOGIN_PASSWORD = (a long random password)"
    Write-Host "            `$env:SESSION_SECRET = (-join ((1..32) | % { '{0:x}' -f (Get-Random -Max 16) }))"
}
Write-Host ""
Write-Host "Starting server..."

& $PythonExe -m uvicorn web.app:app --host $Host --port $Port --proxy-headers
