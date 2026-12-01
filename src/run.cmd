@echo off
setlocal
call "%~dp0build.cmd"
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.Main %*
exit /b %errorlevel%
