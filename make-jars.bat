@echo off
echo ===================================================
echo   Creating Executable JAR Files (Target: Java 8)
echo ===================================================

:: 1. Compile first to be safe
echo Compiling source...
if not exist bin mkdir bin
javac --release 8 -cp "lib/*" -d bin src/common/*.java src/server/*.java src/client/*.java

:: 2. Create Manifest for Client
echo Main-Class: client.QuizClient > manifest-client.txt

:: 3. Create Manifest for Server
echo Main-Class: server.QuizServer > manifest-server.txt
echo Class-Path: lib/mysql-connector-j-9.5.0.jar >> manifest-server.txt

:: 4. Build Client JAR
echo.
echo Building QuizClient.jar...
jar cvfm QuizClient.jar manifest-client.txt -C bin .

:: 5. Build Server JAR
echo.
echo Building QuizServer.jar...
jar cvfm QuizServer.jar manifest-server.txt -C bin .

:: 6. Sync Config Files
echo.
echo Syncing configuration files...
copy run-client-dist.bat DIST_STUDENT\run-client.bat /Y
copy QuizClient.jar DIST_STUDENT\QuizClient.jar /Y
copy peers.txt DIST_STUDENT\peers.txt /Y
copy How_To_Connect.txt DIST_STUDENT\How_To_Connect.txt /Y

copy QuizServer.jar DIST_SERVER\QuizServer.jar /Y
copy peers.txt DIST_SERVER\peers.txt /Y
copy config.properties DIST_SERVER\config.properties /Y
copy run-node-1.bat DIST_SERVER\ /Y
copy run-node-2.bat DIST_SERVER\ /Y
copy run-node-3.bat DIST_SERVER\ /Y
copy run-node-4.bat DIST_SERVER\ /Y
if not exist DIST_SERVER\lib mkdir DIST_SERVER\lib
copy lib\* DIST_SERVER\lib\ /Y

:: 7. Build Distribution ZIPs
echo.
echo Creating distribution ZIPs...
powershell -Command "Compress-Archive -Path DIST_STUDENT\* -DestinationPath Student_Quiz_Package.zip -Force"
powershell -Command "Compress-Archive -Path DIST_SERVER\* -DestinationPath Server_Quiz_Package.zip -Force"

:: 8. Cleanup
echo.
echo Cleaning up...
del manifest-client.txt
del manifest-server.txt

echo.
echo ===================================================
echo   Done!
echo   - Student_Quiz_Package.zip (For Students)
echo   - Server_Quiz_Package.zip (For Server Node)
echo.
echo   NOTE: You can now share Student_Quiz_Package.zip.
echo ===================================================
pause
