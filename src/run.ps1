param(
    [switch]$Console,
    [ValidateRange(1, 100000)][int]$Samples = 20,
    [long]$ProcessId = 0
)

$ErrorActionPreference = 'Stop'
& (Join-Path $PSScriptRoot 'build.ps1')
$projectRoot = Split-Path -Parent $PSScriptRoot
$classes = Join-Path $projectRoot 'target\classes'
$appArguments = @()
if ($Console) {
    $appArguments += @('--console', '--samples', "$Samples")
}
if ($ProcessId -ne 0) {
    $appArguments += @('--pid', "$ProcessId")
}
& java --enable-preview --enable-native-access=ALL-UNNAMED -cp $classes org.example.Main $appArguments
exit $LASTEXITCODE
