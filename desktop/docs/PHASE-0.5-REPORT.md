# Phase 0.5 — Windows Foundation & Playback Spike

## Scope

This delivery adds files only under `desktop/`. The Android project (`app/`), Supabase directory, root Gradle configuration, and existing Android build scripts are outside the change set.

## Decisions

- Windows 10/11 x64
- .NET 10 + WPF
- Black & Gold visual foundation
- LibVLCSharp.WPF 3.10.2
- VideoLAN.LibVLC.Windows 3.0.24
- User-supplied HTTP(S) stream URL for the isolated playback spike
- No credentials, IPTV playlist, or third-party stream URL committed

## Implemented

- Standalone WPF solution and application project
- Premium dark/gold prototype shell
- LibVLCSharp WPF video surface
- Basic play/stop lifecycle and media disposal
- PowerShell restore/build script
- Explicit protection boundary for Android and Supabase

## Validation status

The source-level project and build script are prepared. A successful Windows build and real stream playback are **not yet certified by this repository change**. They require execution on a Windows runner with the .NET 10 SDK and native VLC runtime assets.

## Known limitations

- This is a playback spike, not the final MVVM player.
- No source management, Xtream, Stalker, M3U parser, EPG, account sign-in, or synchronization is implemented yet.
- Required account synchronization remains a product requirement; this phase deliberately makes no backend or Android changes.
- WPF video surface overlay and resize behavior must be verified on actual Windows hardware.
- VLC redistribution and licensing notices must be reviewed before packaging a public release.

## Next gate

Run the PowerShell build on Windows, then test authorized HLS and MPEG-TS streams, seek/reconnect behavior, resize/fullscreen, audio/subtitle selection, and CPU/GPU use. Only after that should the player be extracted into a dedicated MVVM playback module.
