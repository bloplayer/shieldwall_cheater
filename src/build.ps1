param([switch]$Tests)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$classes = Join-Path $projectRoot 'target\classes'
$javacCommand = (Get-Command javac -ErrorAction Stop).Source
$javaCommand = (Get-Command java -ErrorAction Stop).Source
$runtimeVersion = (& $javaCommand --version | Select-Object -First 1)
$compilerVersion = (& $javacCommand -version)
if ($runtimeVersion -notmatch '^(java|openjdk)\s+21[.\s]' -or $compilerVersion -notmatch '^javac 21[.\s]') {
    throw 'This project requires a matching 64-bit JDK 21 runtime and compiler.'
}
New-Item -ItemType Directory -Force -Path $classes | Out-Null
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'main\java') -Filter '*.java' -Recurse |
    ForEach-Object { $_.FullName })
if ($Tests) {
    $sources += @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'test\java') -Filter '*.java' -Recurse |
        ForEach-Object { $_.FullName })
}
& $javacCommand --enable-preview --release 21 -encoding UTF-8 -d $classes $sources
if ($LASTEXITCODE -ne 0) {
    throw 'Compilation failed.'
}
Write-Host "Built: $classes"
