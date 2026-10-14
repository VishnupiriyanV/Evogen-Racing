@echo off
rem Mini Party headless server. Extra options pass through, e.g. --playlist=1,2,3 --conditioner=wifi
cd /d "%~dp0.."
java -jar server\build\libs\server-all.jar %*
