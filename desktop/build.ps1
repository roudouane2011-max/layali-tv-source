[CmdletBinding()]
param([ValidateSet("Debug","Release")][string]$Configuration="Release",[switch]$BuildOnly)
$ErrorActionPreference="Stop"
$repoRoot=Split-Path -Parent $PSScriptRoot
$solution=Join-Path $PSScriptRoot "Layali.Desktop.sln"
$outDir=Join-Path $PSScriptRoot "artifacts\LayaliTV-Windows"
Write-Host "LAYALI TV Desktop · Windows x64" -ForegroundColor Yellow
$dotnet=Get-Command dotnet -ErrorAction SilentlyContinue
if(-not $dotnet){throw "Install the .NET 10 SDK (Windows x64) first."}
$sdk=(& dotnet --version).Trim()
if([version]$sdk.Split('-')[0] -lt [version]"10.0.0"){throw ".NET 10 SDK required. Detected: $sdk"}
Push-Location $repoRoot
try {
 dotnet restore $solution
 if($LASTEXITCODE -ne 0){throw "Restore failed: $LASTEXITCODE"}
 dotnet build $solution --configuration $Configuration --no-restore
 if($LASTEXITCODE -ne 0){throw "Build failed: $LASTEXITCODE"}
 if(-not $BuildOnly){
  New-Item -ItemType Directory -Force -Path $outDir | Out-Null
  dotnet publish (Join-Path $PSScriptRoot "src\Layali.Desktop\Layali.Desktop.csproj") -c $Configuration -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o $outDir
  if($LASTEXITCODE -ne 0){throw "Publish failed: $LASTEXITCODE"}
  Write-Host "Published: $outDir\Layali.Desktop.exe" -ForegroundColor Green
 }
} finally {Pop-Location}
