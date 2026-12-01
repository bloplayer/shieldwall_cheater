@echo off
setlocal
call "%~dp0build.cmd" --tests
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.ProcessMemoryIntegrationTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.HealthMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.UnitLimitMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.SkillMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.HornCooldownMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.SpearCooldownMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.SpearSpeedMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.HornDurationMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.StandardExperienceMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.LeaderEspMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.EspProjectionTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.EspCameraReaderTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.MovementSpeedMemoryTest
if errorlevel 1 exit /b 1
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "%~dp0..\target\classes" org.example.FlightMemoryTest
exit /b %errorlevel%
