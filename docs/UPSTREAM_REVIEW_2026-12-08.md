# Upstream review · 8 December 2026

Compared [the 30 November pins](UPSTREAM_SNAPSHOT_2026-11-30.json) with
[the current branch heads](UPSTREAM_SNAPSHOT_2026-12-08.json). The integration
starts from Cosmotune 1.0.38 (`344aa0fa4`), which already includes common
Settings, the Live TV search and guide repairs, the Continue shelf, and the
previous round of player and library integrations.

## Integrated

| Area | Cosmotune behavior | Reference |
| --- | --- | --- |
| Recording matching | Named remix credits stay part of the recording identity for provider matching, YouTube audio selection, and JioSaavn. An explicitly named mix can be identified by a release title that carries the same credit. | [LastWave Native remix matching](https://github.com/Clash-Projects/LastWave-Native/commit/d4006c52) |
| Watch streams | Recognizes standalone resolution tokens and explicit frame dimensions, with distinct low-resolution badges and filters. | [Euthopiar 1.6.0 quality fixes](https://github.com/TheARCreactorGUY/Euthopiar/releases/tag/v1.6.0) |
| Manga | Ctrl + mouse wheel uses the existing zoom. Vertical arrows scroll a short distance in webtoon mode, and paging keys and e-ink mode keep their page-sized steps. | [Mihon wheel zoom](https://github.com/mihonapp/mihon/commit/9668cbaf), [Mihon keyboard scrolling](https://github.com/mihonapp/mihon/commit/51084dd8) |
| Wear OS Podio | Direct podcast playback on the watch has speed choices. Local and online episodes use them, and radio starts at normal speed. Saving an episode matches its media ID. | [AntennaPod Wear OS controls](https://github.com/AntennaPod/AntennaPod/commit/08d5fba2) |
| Web Player | Motion artwork starts loading when visible and pauses outside the viewport or in a hidden tab, keeping the current clip on return. | [BitChord motion artwork](https://github.com/kushagrasinghx/BitChord/commit/85b02bdf) |
| Device sync | Publishing indexes local tracks and earlier playlist records once, and verifies and hashes a repeated audio file only once per operation. | [Lokal Desktop sync indexing](https://github.com/lokal-music/desktop/commit/149143a4), [Lokal Mobile sync batching](https://github.com/lokal-music/mobile/commit/09d4cfaf) |

## Other changes reviewed

| Project | Changes and integration status |
| --- | --- |
| BitChord | The new Electron shell, installer work and browser sign-in work belong to its desktop port. Cosmotune uses its existing native shell and account flow. |
| LastWave Native | Android Auto queue restoration and duplicate queue entries, Cast/USB output repairs and new device features need separate platform verification. The named-remix change uses Cosmotune's existing matcher. |
| LastWave Desktop | A new Rust/Tauri application. Candidate ideas include sharing queue snapshots across playback ticks, native desktop media integration and memory reduction. Cosmotune's desktop implementation stays in place. |
| Lokal Desktop and Mobile | Cast while locked, addon budgets and Atmos capability handling are follow-ups. ListenBrainz and Last.fm already have Cosmotune integrations. |
| Mornye | New spoken-audio features overlap with Podio and Read. Cosmotune already toggles the playing episode from its row and can download the newest five or all episodes. Selecting a custom batch, listening history and playlist changes merit separate review. |
| Mornye-Extension | The recent changes concern provider gateways, Apple Music download jobs and high-resolution download rules. No new gateway was added. |
| Mochy Music | Watch/TV resource reduction, playback recovery, direct USB and device sync need their own platform checks. |
| Mihon | Reader auto-scroll and additional tracker/extension changes are candidates after the reader input port. |
| Kotatsu-Redo and Tsuki | Parser fixes and new parser pins require the signed parser validation flow and Cosmotune's existing source exclusions. Tsuki also reorganized appearance settings. |
| Euthopiar | TV reconnect/discovery, stream ranking, and progressive search merit independent implementation against Cosmotune's Watch and TV code. The creator/supporter system and shader-based styling belong to Euthopiar. |
| anypod | Dependency and build-system updates only in this range. |

Nine repositories were unchanged, including AETHER and OpenCanvas. Dotify's
public branch was unavailable. The snapshot records branch comparisons, and
the integration checks selected changes against Cosmotune's current code.

## Verification

- Desktop, Android phone, Android TV, and Wear OS Kotlin compilation passed.
- 52 focused native tests passed, including the Manga desktop interaction and paired-device sync suites.
- All 175 Web Player tests passed. Type checking and the production Web Player build passed.
