# Copies the proven pipeline pieces (libs, Cairo fonts, merge_manifest.py, build-win.sh)
# from the existing tvplayer-v3 project into this one, and adapts build-win.sh.
param([string]$Source = 'D:\App\DevAdminPanel\tvplayer-v3')
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
if (-not (Test-Path -LiteralPath "$Source\build-win.sh")) { throw "Source project not found: $Source" }

New-Item -ItemType Directory -Force "$root\libs" | Out-Null
Get-ChildItem -LiteralPath "$Source\libs" -File |
    Where-Object { $_.Name -notlike 'zxing*' } |
    Copy-Item -Destination "$root\libs" -Force

# NEVER overwrite pipeline pieces that already exist and were fixed here
# (the old behaviour clobbered merge_manifest.py and build-win.sh from
# another project, silently undoing later fixes such as version.properties
# injection, permission merging and the TV_* overrides).
function Copy-IfMissing($src, $dst) {
    if (Test-Path -LiteralPath $dst) { Write-Output "keep    : $dst (already present)" ; return }
    Copy-Item -LiteralPath $src -Destination $dst -Force
    Write-Output "copy    : $dst"
}
Copy-IfMissing "$Source\merge_manifest.py" "$root\merge_manifest.py"

$fonts = "$root\app\src\main\assets\fonts"
New-Item -ItemType Directory -Force $fonts | Out-Null
Copy-Item -LiteralPath "$Source\app\src\main\assets\fonts\cairo_regular.ttf", "$Source\app\src\main\assets\fonts\cairo_bold.ttf" -Destination $fonts -Force

$utf8 = New-Object System.Text.UTF8Encoding($false)
$t = [IO.File]::ReadAllText("$Source\build-win.sh")
$t = $t.Replace('/d/App/DevAdminPanel/tvplayer-v3', '/d/App/ITPV ELGOLEA')
$t = $t.Replace('tv-player-v4.0.apk', 'itpv-elgolea-v1.0.apk')
$t = $t.Replace('TVPLAYER_BUILD_OK', 'ITPV_BUILD_OK')
$t = $t.Replace('CN=TV Player Phase0,O=EL GOLEA DEV', 'CN=ITPV ELGOLEA Dev,O=EL GOLEA DEV')
# debug keystore of this project uses the public Android debug password (never use it for a release key)
# Phase 0: passwords are never written into build-win.sh (env / ../layali-keys/signing.properties).

if (Test-Path -LiteralPath "$root\build-win.sh") {
    # Existing script wins: it carries the version.properties wiring, the
    # TV_* overrides and the early environment checks.
    Write-Output 'keep    : build-win.sh (already present)'
} else {
    [IO.File]::WriteAllText("$root\build-win.sh", $t, $utf8)
    Write-Output 'copy    : build-win.sh'
}

'--- setup summary ---'
'libs copied      : ' + (Get-ChildItem "$root\libs" -File).Count
Get-ChildItem $fonts | Select-Object Name, Length
'--- leftovers of the old project name in build-win.sh (comments are fine) ---'
Select-String -Path "$root\build-win.sh" -Pattern 'tvplayer|tv-player|TVPLAYER|Phase0' |
    ForEach-Object { '{0}: {1}' -f $_.LineNumber, $_.Line.Trim() }
'--- key lines ---'
Select-String -Path "$root\build-win.sh" -Pattern 'ITPV_BUILD_OK|itpv-elgolea|CN=ITPV' |
    ForEach-Object { '{0}: {1}' -f $_.LineNumber, $_.Line.Trim() }
