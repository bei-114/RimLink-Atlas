@echo off
setlocal
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Integration\Start-Gameplay.ps1" -Target Minecraft
pause
