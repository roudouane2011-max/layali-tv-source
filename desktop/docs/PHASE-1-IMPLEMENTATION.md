# Desktop Phase 1 implementation notes

## Implemented
- Native Windows WPF shell and LibVLC player.
- DPAPI-protected local source persistence.
- M3U/M3U8 parser, local playlist import and Xtream get.php endpoint construction.
- Channel search, type filters and source selection.
- Existing account pairing RPC sequence and refresh-token rotation.
- Android-compatible l1 source encryption and PostgREST sync records.

## Safety guards
- No service-role key.
- No writes to Android or Supabase schema.
- A source record that cannot be decrypted aborts sync before any push.
- Local M3U files stay local and are excluded from cross-device sync.
- Source credentials are protected with Windows DPAPI and are not written to logs.

## Known limitations before release
- E2E l2 recovery-key flow is not ported; l2 source data causes sync to fail closed.
- Android profile selection is represented by one selected sync profile on Windows; full multi-profile UI and conflict/tombstone parity remain future work.
- Stremio, Stalker, full Xtream VOD/series/EPG, subtitles/audio track selection, parental profiles and watch-history resume are not included.
- Pairing must be verified against the published Android build and live Supabase RPC.
- Build/publish and actual playback must be verified on Windows 10/11 x64.
