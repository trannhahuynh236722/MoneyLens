@echo off
setlocal
title MoneyLens Local Backend
echo Start MySQL in XAMPP first. Keep this window open while using MoneyLens.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0backend\start-local.ps1"
set "backendExit=%ERRORLEVEL%"
if not "%backendExit%"=="0" (
  echo.
  echo Backend failed. Review the error above. MySQL must be running on port 3306.
  pause
)
exit /b %backendExit%
