@echo off
setlocal
for %%I in ("%~dp0..") do set "PACKAGE_PROJECT_ROOT=%%~fI"
set "PACKAGE_JAR=%PACKAGE_PROJECT_ROOT%\target\untitled-1.0-SNAPSHOT.jar"
set "PACKAGE_INPUT=%PACKAGE_PROJECT_ROOT%\target\jpackage-input"
set "PACKAGE_DEST=%PACKAGE_PROJECT_ROOT%\target\windows"
if not "%~1"=="" for %%I in ("%~1") do set "PACKAGE_DEST=%%~fI"

if not exist "%PACKAGE_JAR%" (
    echo Missing JAR: "%PACKAGE_JAR%"
    echo Build the project with Maven package first.
    exit /b 1
)
if exist "%PACKAGE_DEST%\ShieldwallHelper" (
    echo Output already exists: "%PACKAGE_DEST%\ShieldwallHelper"
    echo Move the previous bundle, or pass a different output directory as the first argument.
    exit /b 1
)

set "PACKAGE_JAVA_HOME=%~2"
if defined PACKAGE_JAVA_HOME goto check_jdk
for /f "tokens=2 delims==" %%I in ('java -XshowSettings:properties -version 2^>^&1 ^| findstr /c:"java.home ="') do for /f "tokens=*" %%J in ("%%I") do set "PACKAGE_JAVA_HOME=%%J"

:check_jdk
if not exist "%PACKAGE_JAVA_HOME%\bin\jpackage.exe" (
    echo A full JDK 21 with jpackage is required on the build computer.
    echo Usage: src\package.cmd [output-directory] [jdk21-directory]
    exit /b 1
)
set "PACKAGE_JAVA_VERSION="
for /f "tokens=2 delims==" %%V in ('findstr /b "JAVA_VERSION=" "%PACKAGE_JAVA_HOME%\release"') do set "PACKAGE_JAVA_VERSION=%%~V"
if not "%PACKAGE_JAVA_VERSION:~0,3%"=="21." (
    echo This application requires JDK 21. Detected: %PACKAGE_JAVA_VERSION%
    exit /b 1
)

if not exist "%PACKAGE_INPUT%" mkdir "%PACKAGE_INPUT%"
if errorlevel 1 exit /b 1
copy /y "%PACKAGE_JAR%" "%PACKAGE_INPUT%\ShieldwallHelper.jar" >nul
if errorlevel 1 exit /b 1

"%PACKAGE_JAVA_HOME%\bin\jpackage.exe" ^
    --type app-image ^
    --name ShieldwallHelper ^
    --app-version 1.0.0 ^
    --description "Shieldwall Helper" ^
    --input "%PACKAGE_INPUT%" ^
    --main-jar ShieldwallHelper.jar ^
    --main-class org.example.Main ^
    --dest "%PACKAGE_DEST%" ^
    --add-modules java.base,java.desktop ^
    --jlink-options "--strip-debug --no-man-pages --no-header-files" ^
    --java-options "--enable-preview" ^
    --java-options "--enable-native-access=ALL-UNNAMED" ^
    --java-options "-Dfile.encoding=UTF-8"
if errorlevel 1 exit /b 1

echo Created: "%PACKAGE_DEST%\ShieldwallHelper\ShieldwallHelper.exe"
echo Copy the entire ShieldwallHelper folder to another 64-bit Windows computer.
exit /b 0
