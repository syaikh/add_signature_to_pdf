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

if not "%API_KEY%"=="" goto auth_on
if "%AUTH_REQUIRED%"=="true" goto auth_on
echo   Auth:     disabled
echo   Hint:     set API_KEY=your-secret-key
echo             then re-run this script
goto auth_end
:auth_on
echo   Auth:     enabled
:auth_end
echo.
echo Starting server...

"%PYTHON_EXE%" -m uvicorn web.app:app --host %HOST% --port %PORT%
