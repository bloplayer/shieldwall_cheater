$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'build.ps1') -Tests
$projectRoot = Split-Path -Parent $PSScriptRoot
$classes = Join-Path $projectRoot 'target\classes'
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.ProcessMemoryIntegrationTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.HealthMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.UnitLimitMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.SkillMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.HornCooldownMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.SpearCooldownMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.SpearSpeedMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.HornDurationMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.StandardExperienceMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.LeaderEspMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.EspProjectionTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.EspCameraReaderTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.MovementSpeedMemoryTest
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.FlightMemoryTest
exit $LASTEXITCODE
