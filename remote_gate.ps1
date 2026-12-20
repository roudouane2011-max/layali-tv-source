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
Step '08-ok-live' 23 $true
Step '09-down-live-grid' 20 $true
Step '10-back' 4 $true
Step '11-up-topbar' 19 $true
Step '12-left' 21 $true
Step '13-left' 21 $true
Step '14-ok-movies' 23 $true
Step '15-down-movies' 20 $true
Step '16-back' 4 $true
Step '17-up-topbar' 19 $true
Step '18-left' 21 $true
Step '19-left' 21 $true
Step '20-left' 21 $true
Step '21-ok-series' 23 $true
Step '22-back' 4 $true
if ($script:fail -gt 0) { Write-Output "REMOTE GATE FAIL fails=$script:fail"; exit 1 }
Write-Output 'REMOTE GATE OK'
exit 0
