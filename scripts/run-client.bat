@echo off
rem Evogen Racing client. Usage: run-client.bat [host] [extra options]
cd /d "%~dp0.."
set HOST=%1
if "%HOST%"=="" set HOST=127.0.0.1
java --enable-native-access=ALL-UNNAMED -jar lwjgl3\build\libs\evogen-racing.jar --host=%HOST% %2 %3 %4 %5
