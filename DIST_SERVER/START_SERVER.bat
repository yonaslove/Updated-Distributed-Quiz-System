@echo off
echo ===================================================
echo   Distributed Quiz Server Launcher
echo ===================================================
echo.
set /p id="Enter this machine's Node ID (1-4): "
echo.
echo Starting Server Node %id%...
java -jar QuizServer.jar %id%
pause
