# Remote screenshot gate (phase 2026-12-20, reference-study idea 2).
# Declared D-pad sequence on the TV; every press must change the
# screenshot hash unless the step declares ExpectSame (edge consume).
# Covers Home rows, top bar, Live, Movies, Series and Back.
# Usage: powershell -File remote_gate.ps1 [-Tv 192.168.100.9:5555]
param([string]$Tv = '192.168.100.9:5555')
$ErrorActionPreference = 'Continue'
$adb = 'C:\Users\admin\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$outDir = Join-Path $env:TEMP 'layali-remote-gate'
New-Item -ItemType Directory -Path $outDir -Force | Out-Null
$script:prevHash = ''
$script:fail = 0
function ShotHash($name) {
  & $adb -s $Tv shell screencap -p "/sdcard/gate-$name.png" | Out-Null
  & $adb -s $Tv pull "/sdcard/gate-$name.png" "$outDir\$name.png" 2>&1 | Out-Null
  & $adb -s $Tv shell rm "/sdcard/gate-$name.png" | Out-Null
  return (Get-FileHash "$outDir\$name.png" -Algorithm SHA256).Hash
}
Add-Type -AssemblyName System.Drawing
function MeanBrightness($file) {
  $bmp = [System.Drawing.Bitmap]::FromFile($file)
  $sum = 0.0; $n = 0
  for ($y = 0; $y -lt $bmp.Height; $y += 24) {
    for ($x = 0; $x -lt $bmp.Width; $x += 24) {
      $c = $bmp.GetPixel($x, $y)
      $sum += ($c.R + $c.G + $c.B) / 3.0; $n++
    }
  }
  $bmp.Dispose()
  return $sum / $n
}
# Section transition: sample every 250ms after OK; more than two
# consecutive near-black frames (mean < 8) fails the gate.
function TransitionStep($name, $key) {
  & $adb -s $Tv shell input keyevent $key | Out-Null
  $black = 0; $maxBlack = 0; $samples = @()
  for ($i = 0; $i -lt 8; $i++) {
    Start-Sleep -Milliseconds 250
    $h = ShotHash "$name-$i"
    $b = [math]::Round((MeanBrightness "$outDir\$name-$i.png"), 1)
    $samples += $b
    if ($b -lt 8) { $black++; if ($black -gt $maxBlack) { $maxBlack = $black } }
    else { $black = 0 }
    $script:prevHash = $h
  }
  $ok = $maxBlack -le 2
  if (-not $ok) { $script:fail++ }
  Write-Output ("GATE {0} transition brightness={1} maxBlackRun={2} {3}" -f $name, ($samples -join ','), $maxBlack, $(if ($ok) { 'OK' } else { 'FAIL' }))
}
function Step($name, $key, $expectChange) {
  if ($key -gt 0) { & $adb -s $Tv shell input keyevent $key | Out-Null }
  Start-Sleep -Milliseconds 1600
  $h = ShotHash $name
  $changed = ($h -ne $script:prevHash)
  $ok = ($changed -eq $expectChange) -or ($script:prevHash -eq '')
  if (-not $ok) { $script:fail++ }
  Write-Output ("GATE {0} key={1} changed={2} expectChange={3} {4}" -f $name, $key, $changed, $expectChange, $(if ($ok) { 'OK' } else { 'FAIL' }))
  $script:prevHash = $h
}
& $adb connect $Tv 2>&1 | Out-Null
& $adb -s $Tv shell am force-stop dev.layali.tv | Out-Null
& $adb -s $Tv shell am start -n dev.layali.tv/.EntryActivity | Out-Null
Start-Sleep -Seconds 14
# keycodes: 19 Up 20 Down 21 Left 22 Right 23 OK 4 Back
Step '01-home' 0 $true
Step '02-down-rows' 20 $true
Step '03-left-card' 21 $true
Step '04-right-card' 22 $true
Step '05-up-hero' 19 $true
Step '06-up-topbar' 19 $true
Step '07-left-live-focus' 21 $true
TransitionStep '08-ok-live' 23
Step '09-down-live-grid' 20 $true
Step '10-back' 4 $true
Step '11-up-topbar' 19 $true
Step '12-left' 21 $true
Step '13-left' 21 $true
TransitionStep '14-ok-movies' 23
Step '15-down-movies' 20 $true
Step '16-back' 4 $true
# Back from Movies already lands on the top bar: Up is an edge consume.
Step '17-up-topbar' 19 $false
Step '18-left' 21 $true
Step '19-left' 21 $true
Step '20-left' 21 $true
TransitionStep '21-ok-series' 23
Step '22-back' 4 $true
# v1.99 home: Hero -> Continue -> Matches -> News, no channel grid.
Step '23-home-row1' 20 $true
Step '24-home-row2' 20 $true
Step '25-home-news-row' 20 $true
Step '26-news-ok' 23 $true
Step '27-news-back' 4 $true
Step '28-home-up' 19 $true
if ($script:fail -gt 0) { Write-Output "REMOTE GATE FAIL fails=$script:fail"; exit 1 }
Write-Output 'REMOTE GATE OK'
exit 0
