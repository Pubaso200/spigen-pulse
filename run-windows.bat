@echo off
setlocal
REM Spigen Pulse — Windows Launcher (Developed by Asmit Upadhyay)
cd /d "%~dp0"

where py >nul 2>&1
if %errorlevel%==0 (
    set "PY=py -3"
) else (
    where python >nul 2>&1
    if %errorlevel%==0 (
        set "PY=python"
    ) else (
        echo Python 3.10+ not found. Install from https://www.python.org/downloads/
        pause
        exit /b 1
    )
)

%PY% win_app.py %*
