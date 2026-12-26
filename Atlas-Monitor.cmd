@echo off
setlocal
python "%~dp0Integration\monitor.py"
if errorlevel 1 pause