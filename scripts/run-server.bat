@echo off
rem Evogen Racing headless server. Extra options pass through, e.g. --calendar=monza,monaco --conditioner=wifi
cd /d "%~dp0.."
java -jar server\build\libs\server-all.jar %*
