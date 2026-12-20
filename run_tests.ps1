# Compiles and runs the pure-Java suites (no Android SDK needed).
#
# The source and suite lists are NOT hardcoded here any more: they live in
# test/sources.txt and test/suites.txt, shared with tools/run-tests.sh, so
# the two shells can never drift apart again (the old script ran 37 suites
# from a machine-specific JDK while runtests.sh ran 17 and could not even
# compile). test/ApiLevelTest.java fails if a pure class is missing from
# the lists.
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
Set-Location $root

$jh = $null
foreach ($c in @($env:JAVA_HOME, 'C:\Program Files\Java\jdk-21.0.12.1')) {
  if ($c -and (Test-Path (Join-Path $c 'bin\javac.exe'))) { $jh = $c; break }
}
if (-not $jh) { throw 'JDK not found (set JAVA_HOME to a JDK 17+)' }

$out = Join-Path $root 'out-test'
if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory $out | Out-Null

function Read-List($path) {
  Get-Content -LiteralPath (Join-Path $root $path) |
    ForEach-Object { ($_ -split '#')[0].Trim() } |
    Where-Object { $_ -ne '' }
}

$srcs = @()
foreach ($rel in (Read-List 'test/sources.txt')) {
  $srcs += Join-Path $root ('app/src/main/java/dev/layali/tv/{0}.java' -f $rel)
}
$srcs += Get-ChildItem (Join-Path $root 'test') -Filter *.java | ForEach-Object { $_.FullName }
# test/support: org.json shim + no-op Guard (lets the gate compile the
# JSON clients without the Android framework on the classpath).
$support = Join-Path $root 'test/support'
if (Test-Path $support) {
  $srcs += Get-ChildItem $support -Recurse -Filter *.java | ForEach-Object { $_.FullName }
}

Write-Output ('javac: {0} files -> out-test' -f $srcs.Count)
& (Join-Path $jh 'bin\javac.exe') -encoding UTF-8 --release 17 -d $out $srcs
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

$suites = @(Read-List 'test/suites.txt')
$failed = @()
foreach ($s in $suites) {
  & (Join-Path $jh 'bin\java.exe') -cp $out ('dev.layali.tv.{0}' -f $s)
  if ($LASTEXITCODE -ne 0) { $failed += $s }
}
if ($failed.Count -gt 0) {
  Write-Output ('TEST GATE FAIL ' + $failed.Count + '/' + $suites.Count + ' failed: ' + ($failed -join ','))
  exit 1
}
Write-Output ('TEST GATE OK ' + $suites.Count + '/' + $suites.Count)
exit 0
