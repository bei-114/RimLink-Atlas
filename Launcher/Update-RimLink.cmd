@echo off
setlocal
set "script=%~dp0SharedWorld\Integration\Update-AtlasPair.ps1"
if not exist "%script%" set "script=%~dp0..\SharedWorld\Integration\Update-AtlasPair.ps1"
if not exist "%script%" (
    echo Please extract the full RimLink package before updating.
    pause
    exit /b 1
)
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%script%"
set "rc=%errorlevel%"
pause
exit /b %rc%
