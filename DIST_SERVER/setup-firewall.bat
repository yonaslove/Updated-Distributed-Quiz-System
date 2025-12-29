@echo off
echo ===================================================
echo   Windows Firewall Configuration for Distributed Quiz
echo ===================================================
echo.
echo This script will open the required TCP ports (1099-1105) 
echo for the Distributed Quiz system.
echo.
echo Please ensure you are running this as ADMINISTRATOR.
echo.

powershell -Command "if (!(Get-NetFirewallRule -DisplayName 'DistributedQuiz_RMI' -ErrorAction SilentlyContinue)) { New-NetFirewallRule -DisplayName 'DistributedQuiz_RMI' -Direction Inbound -LocalPort 1099,1100,1101,1102,1103,1104,1105 -Protocol TCP -Action Allow } else { Set-NetFirewallRule -DisplayName 'DistributedQuiz_RMI' -LocalPort 1099,1100,1101,1102,1103,1104,1105 }"

echo.
echo Firewall rules added/updated successfully.
echo.
pause
