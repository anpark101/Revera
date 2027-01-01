# Changelog

## 2.0.0
- Synced upstream Revera 2.0 playback, lyrics, Spotify Connect handoff, licence-backoff guard, and YouTube Music engine improvements.
- Added BitChord v1.12 audio & playback suite: USB/DAP Bit-Perfect output, Smart Track Buffering, 15-style DJ AutoMix engine, SCNet 4-stem Karaoke & vocal separator, Spatial Crossfeed, Dynamic Island & Lock Screen player, Listen Together Jam rooms, HTTP/SOCKS5 proxy routing, and WebDAV cloud library.
- Hardened Spotify playback, rapid track-switching, skipping, queue reconciliation, `playNext` fallback, stale-`uid` `skipTo` recovery, and `spclient` gateway retry resilience.
- Unified SF Pro Display / Vazirmatn typography across Mobile, Android TV, and Wear OS, and removed the bottom-right corner bug glyph overlay.

## 1.1.0-gecko-necko
- Migrated embedded web playback host to GeckoView + Necko transport with improved VPN and background reliability.
- Fixed Immersive player lyric preview line wrapping and bottom-edge anchoring above the track title.
- Smoother Home scrolling and screen/tab transitions.
- Changed default extension download quality mode to Prefer for graceful fallback.
- Added one-time first-launch verification gate.

## 1.0.x
- Rebranded UI and package to Revera (`app.revera.dev`) with Classic and Immersive looks.
- Added word-by-word synced lyrics, Genius song meanings, Live Radio (Radio Browser), 10-band equalizer, A-B loop, and per-output audio profiles.
- Added Android TV Night Blackout, Sleep Timer, Wear OS companion, and sandboxed third-party extensions.
