# Builds the APK. The Android build script cannot handle spaces in paths
# (javac @argfile, aapt2 inputs), so the project is mapped to a spare drive letter during the build.
param([switch]$Test)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$bash = 'D:\Program Files\Git\bin\bash.exe'
if (-not (Test-Path $bash)) { throw "Git Bash not found: $bash" }
if (-not (Test-Path "$root\libs") -or -not (Test-Path "$root\build-win.sh")) { & "$root\setup.ps1" }
if ($Test) {
    & "$root\run_tests.ps1"
    if ($LASTEXITCODE -ne 0) { throw 'Unit tests failed - build skipped' }
}

$letter = $null
foreach ($c in 'Z','Y','X','W','V','U','T','S','R','Q','P','O','N','M','L','K','J','I','H','G','F','E') { if (-not (Test-Path ($c + ':\'))) { $letter = $c; break } }
if (-not $letter) { throw 'No free drive letter available for subst' }

subst ($letter + ':') $root
$code = 1
try {
    $env:TV_ROOT = '/' + $letter.ToLower()
    # Signing identity lives outside the project; subst breaks ../ relative paths,
    # so pass the real sibling folder explicitly in Git Bash form.
    $keyDir = Join-Path (Split-Path $root -Parent) 'layali-keys'
    $env:LAYALI_KEYDIR = '/' + $keyDir.Substring(0,1).ToLower() + ($keyDir.Substring(2) -replace '\\','/')
    Push-Location ($letter + ':\')
    cmd /c "`"$bash`" build-win.sh > build.log 2>&1"
    $code = $LASTEXITCODE
    Pop-Location
} finally {
    subst ($letter + ':') /d
}

$ok = ($code -eq 0) -and (Select-String -Path "$root\build.log" -Pattern 'LAYALI_BUILD_OK' -Quiet)
"BUILD ExitCode = $code ; LAYALI_BUILD_OK = $ok"
if ($ok) {
    Get-ChildItem "$root\out\*.apk" | Sort-Object LastWriteTime -Descending | Select-Object -First 1 Name, Length, LastWriteTime
} else {
    '--- last 40 lines of build.log ---'
    Get-Content "$root\build.log" -Tail 40
    exit 1
}
