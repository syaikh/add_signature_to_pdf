# start-web.ps1 - Start PDF Signer web interface
# Usage: .\start-web.ps1 [[-Port] <int>] [[-Host] <string>]

param(
    [int]$Port = 8000,
    [string]$Host = "127.0.0.1"
)

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$PythonExe = Join-Path $ScriptDir ".venv\Scripts\python.exe"

# uvicorn harus dijalankan dari root proyek agar modul `web` bisa diimpor.
Set-Location $ScriptDir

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

# Status auth dari konfigurasi EFEKTIF — package `web` memuat .env sendiri
# saat diimpor, jadi tanyakan langsung ke sana (parser tunggal, tidak dobel).
$AuthStatus = ""
try {
    $AuthStatus = (& $PythonExe -c "import sys; sys.path.insert(0, '.'); from web.auth import login_enabled, login_credentials; from web.dependencies import API_KEY; u = login_credentials()[0]; print('login ' + u if login_enabled() else 'apikey' if API_KEY else 'off')" 2>$null)
} catch { }

$parts = @($AuthStatus -split ' ', 2)
switch ($parts[0]) {
    'login' {
        Write-Host "  Auth:     login enabled (user: $($parts[1]))"
    }
    'apikey' {
        Write-Host "  Auth:     API key mode — the browser will ask for the key"
        Write-Host "  Hint:     set LOGIN_USERNAME/LOGIN_PASSWORD in .env for a login screen"
    }
    default {
        Write-Host "  Auth:     DISABLED — open to anyone who can reach this port"
        Write-Host "  Hint:     copy deploy\.env.example to .env, then set LOGIN_USERNAME"
        Write-Host "            and LOGIN_PASSWORD (the app reads .env automatically)"
    }
}
Write-Host ""
Write-Host "Starting server..."

& $PythonExe -m uvicorn web.app:app --host $Host --port $Port --proxy-headers
