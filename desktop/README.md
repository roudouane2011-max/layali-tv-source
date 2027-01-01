# LAYALI TV Desktop · Windows x64

Windows companion client for LAYALI TV. All desktop work is isolated under this directory; Android app and Supabase schema are read-only dependencies.

## Included
- Black/gold WPF desktop interface and LibVLC native player.
- M3U/M3U8 remote playlist loading and local M3U file import.
- Xtream Codes playlist endpoint support (server, username, password).
- Channel search, content type filtering, source switching, refresh and removal.
- DPAPI-protected local settings and source credentials.
- Phone-to-PC pairing using the existing Layali Supabase pairing RPC.
- Source-list sync using the existing Android l1 AES-GCM envelope and sync-record format.

## Build a ready-to-run EXE
Windows 10/11 x64 and .NET 10 SDK required. From repository root, run in PowerShell:

~~~powershell
git fetch origin
git checkout desktop/phase-0.5-foundation
.\desktop\build.ps1
~~~

Output: desktop\artifacts\LayaliTV-Windows\Layali.Desktop.exe. The publish is self-contained and includes VLC native libraries.

Compile only:
~~~powershell
.\desktop\build.ps1 -BuildOnly
~~~

## Account pairing
1. Sign in to the desired LAYALI account in the Android app.
2. Click CONNECT PHONE in Windows.
3. In the phone app, open account/device connection and confirm the six-digit code.
4. Click SYNC on Windows to merge playlist sources.

## Important limitations
- Existing E2E l2 records are not downgraded. The current desktop build fails closed if it cannot decrypt one; it does not push.
- Initial Windows sync writes one selected profile. Multi-profile management, profile metadata, favourites, watch history, settings stamps and tombstones need a later parity phase.
- Stremio, Stalker, full Xtream VOD/series/EPG, subtitle/audio selection, parental profiles and watch-history resume are not included in this first test build.
- Pairing requires the already deployed Supabase pairing tables/RPC and the Android pairing UI.
- Build, publish and playback must be verified on Windows before treating this as a validated release.
- No Android source, Supabase SQL, root Gradle files or main branch changes are made by this work.
