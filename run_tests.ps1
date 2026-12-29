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
# Second candidate was one contributor's personal JDK 21 install path (audit
# 2026-12-28): useless on any other machine, and it contradicted the project's
# own JDK 17 target. Now: JAVA_HOME -> PATH -> common install roots.
$candidates = @($env:JAVA_HOME)
$jc = Get-Command javac.exe -ErrorAction SilentlyContinue
if ($jc) { $candidates += (Split-Path (Split-Path $jc.Source -Parent) -Parent) }
$candidates += (Join-Path $env:ProgramFiles 'Java\jdk-17')
$candidates += (Join-Path $env:ProgramFiles 'Eclipse Adoptium\jdk-17')
$candidates += 'C:\Program Files\Java\jdk-21.0.12.1'
foreach ($c in $candidates) {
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
