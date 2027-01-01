# LAYALI TV Desktop

Windows desktop client for the LAYALI TV ecosystem.

## Current scope

Phase 0.5 foundation and playback proof-of-concept. This directory is intentionally isolated from the existing Android and Supabase projects.

## Requirements

- Windows 10/11 x64
- .NET 10 SDK
- Visual Studio 2026 or Build Tools with the .NET desktop workload (optional; the SDK is sufficient for CLI builds)

## Build

From the repository root in PowerShell:

```powershell
./desktop/build.ps1 -Configuration Release
```

Or:

```powershell
dotnet restore ./desktop/Layali.Desktop.sln
dotnet build ./desktop/Layali.Desktop.sln -c Release --no-restore
```

## Playback spike

The first window hosts LibVLCSharp.WPF and accepts a user-provided HTTP(S) media URL. No IPTV source credentials, playlist URLs, or sample streams are embedded in the repository.

The player is an isolated technical spike, not yet the final MVVM playback subsystem.

## Safety boundary

- Do not modify `app/`, `supabase/`, existing root Gradle files, or existing Android build scripts as part of Desktop work.
- Cross-device sync is required by product decision, but no account, database, RLS, or Supabase changes are made in this phase.
- Do not commit real credentials, tokens, playlist URLs, or private streams.
