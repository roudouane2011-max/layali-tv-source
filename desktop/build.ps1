[CmdletBinding()]
param(
    [ValidateSet("Debug", "Release")]
    [string]$Configuration = "Release"
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$solution = Join-Path $PSScriptRoot "Layali.Desktop.sln"

Write-Host "LAYALI TV Desktop build" -ForegroundColor Yellow
Write-Host "Repository: $repoRoot"
Write-Host "Configuration: $Configuration"

$dotnet = Get-Command dotnet -ErrorAction SilentlyContinue
if (-not $dotnet) {
    throw ".NET SDK not found. Install the .NET 10 SDK and retry."
}

$sdk = (& dotnet --version).Trim()
if ([version]$sdk.Split('-')[0] -lt [version]"10.0.0") {
    throw "The .NET 10 SDK is required. Detected: $sdk"
}

Push-Location $repoRoot
try {
    dotnet restore $solution
    if ($LASTEXITCODE -ne 0) { throw "dotnet restore failed with exit code $LASTEXITCODE" }

    dotnet build $solution --configuration $Configuration --no-restore
    if ($LASTEXITCODE -ne 0) { throw "dotnet build failed with exit code $LASTEXITCODE" }

    Write-Host "Build succeeded." -ForegroundColor Green
}
finally {
    Pop-Location
}
