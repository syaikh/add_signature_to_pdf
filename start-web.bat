@echo off
REM start-web.bat - Start PDF Signer web interface
REM Usage: start-web.bat [port]

setlocal

set PORT=%1
if "%PORT%"=="" set PORT=8000
set HOST=%HOST%
if "%HOST%"=="" set HOST=127.0.0.1

set SCRIPT_DIR=%~dp0
set PYTHON_EXE=%SCRIPT_DIR%.venv\Scripts\python.exe

REM uvicorn must run from the project root so the `web` package resolves.
cd /d "%SCRIPT_DIR%"

if not exist "%PYTHON_EXE%" (
    echo Error: Virtual environment not found at %PYTHON_EXE%
    echo Create one with: uv sync --extra web
    exit /b 1
)

"%PYTHON_EXE%" -c "import uvicorn" 2>nul
if %ERRORLEVEL% neq 0 (
    echo Error: uvicorn not installed. Run: uv sync --extra web
    exit /b 1
)

echo === PDF Signer Web ===
echo   URL:      http://localhost:%PORT%

REM Effective auth status asked from the app itself - the `web` package loads
REM .env on import, so this is the single source of truth (no double parsing).
set AUTH_STATUS=
set AUTH_USER=
for /f "usebackq tokens=1,2 delims= " %%A in (`"%PYTHON_EXE%" -c "import sys; sys.path.insert(0, '.'); from web.auth import login_enabled, login_credentials; from web.dependencies import API_KEY; u = login_credentials()[0]; print('login ' + u if login_enabled() else 'apikey' if API_KEY else 'off')" 2^>nul`) do (
    set "AUTH_STATUS=%%A"
    set "AUTH_USER=%%B"
)

if "%AUTH_STATUS%"=="login" (
    echo   Auth:     login enabled (user: %AUTH_USER%)
    goto auth_end
)
if "%AUTH_STATUS%"=="apikey" (
    echo   Auth:     API key mode - the browser will ask for the key
    echo   Hint:     set LOGIN_USERNAME/LOGIN_PASSWORD in .env for a login screen
    goto auth_end
)
echo   Auth:     DISABLED - open to anyone who can reach this port
echo   Hint:     copy deploy\.env.example to .env, then set LOGIN_USERNAME
echo             and LOGIN_PASSWORD (the app reads .env automatically)
:auth_end
echo.
echo Starting server...

"%PYTHON_EXE%" -m uvicorn web.app:app --host %HOST% --port %PORT% --proxy-headers
