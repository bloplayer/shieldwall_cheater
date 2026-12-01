@echo off
setlocal EnableDelayedExpansion
for %%I in ("%~dp0..") do set "PROJECT_ROOT=%%~fI"
set "CLASSES=%PROJECT_ROOT%\target\classes"
set "SOURCES_FILE=%PROJECT_ROOT%\target\java-sources.txt"
if not exist "%CLASSES%" mkdir "%CLASSES%"
> "%SOURCES_FILE%" (
    for /r "%~dp0main\java" %%F in (*.java) do (
        set "SOURCE_PATH=%%F"
        echo "!SOURCE_PATH:\=/!"
    )
    if /i "%~1"=="--tests" (
        for /r "%~dp0test\java" %%F in (*.java) do (
            set "SOURCE_PATH=%%F"
            echo "!SOURCE_PATH:\=/!"
        )
    )
)
javac --enable-preview --release 21 -encoding UTF-8 -d "%CLASSES%" @"%SOURCES_FILE%"
if errorlevel 1 exit /b 1
echo Built: "%CLASSES%"
exit /b 0
