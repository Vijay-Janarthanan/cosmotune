# Exhale, Lume TV and Joi Tunes

Reviewed for Cosmotune 1.0.56 on 21 December 2026. The observations below come from public code, installation instructions and product screenshots. We have not played the third-party streams or installed these three apps.

## Exhale

[Exhale 1.0.703](https://github.com/ozyern/exhale/releases/tag/v1.0.703) has several ways to find another recording. Desktop has a built-in source list. Android has an automatic catalogue lookup, optional accounts and an extension system. The audio quality available for any given track depends on which of those paths actually succeeds.

### What ships on each platform

| Path | Behaviour in the reviewed code |
| --- | --- |
| Android catalogue | [MusicService](https://github.com/ozyern/exhale/blob/v1.0.703/app/src/main/kotlin/com/ozyern/exhale/playback/MusicService.kt#L1560-L1575) defaults to looking for a FLAC copy. [ArchiveFlac](https://github.com/ozyern/exhale/blob/v1.0.703/app/src/main/kotlin/com/ozyern/exhale/playback/ArchiveFlac.kt#L59-L116) remembers a match and uses a distinct cache key. [OpenFlac](https://github.com/ozyern/exhale/blob/v1.0.703/openflac/src/main/kotlin/com/ozyern/exhale/openflac/OpenFlac.kt#L258-L346) compares title, artist and runtime in Internet Archive, Wikimedia Commons and, if configured, Jamendo. The outer duration tolerance is 12 seconds, with a 2-second close match. |
| Android extensions | The [player](https://github.com/ozyern/exhale/blob/v1.0.703/app/src/main/kotlin/com/ozyern/exhale/utils/YTPlayerUtils.kt#L432-L505) reads enabled IDs and source URLs with empty defaults. [ModuleManager](https://github.com/ozyern/exhale/blob/v1.0.703/spine/src/main/kotlin/com/music/spine/ModuleManager.kt#L43-L89) understands repository indexes and Eclipse add-on manifests. [ModulePlaybackResolver](https://github.com/ozyern/exhale/blob/v1.0.703/app/src/main/kotlin/com/ozyern/exhale/utils/ModulePlaybackResolver.kt#L50-L118) allows three simultaneous lookups, a 15-second overall limit and up to 400 ms for a higher-priority answer. |
| Android account and fallback | The [Tidal branch](https://github.com/ozyern/exhale/blob/v1.0.703/app/src/main/kotlin/com/ozyern/exhale/utils/YTPlayerUtils.kt#L503-L570) checks for a preferred account first. The separate public-instance option defaults off. Source and quality preferences can skip these branches. JioSaavn and YouTube remain other playback paths. |
| Desktop | [DesktopPlayer](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/DesktopPlayer.kt#L374-L386) calls the [default source installer](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/LosslessSources.kt#L198-L209) and [respects removals](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/LosslessSources.kt#L256-L295). Its seven entries are Radio Paradise, Monochrome, Tidal, Qobuz, Internet Archive, Wikimedia Commons and DLNA. [Prefer lossless](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/data/AppSettings.kt#L161) defaults on. Local folders, Subsonic, Plex, Jellyfin, Jamendo and add-on servers are additional choices. |
| Availability | [Radio Paradise](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/LosslessSources.kt#L699-L730) checks what is airing. DLNA depends on nearby libraries. Some branded entries use third-party services. A source label alone cannot establish catalogue coverage, availability, account entitlement or decoded quality. |

### What happens after pressing Play

- Desktop [starts looking ahead in the queue](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/DesktopPlayer.kt#L797-L805) and [can change the source during playback](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/DesktopPlayer.kt#L926-L983). It respects a manual choice, checks the loaded song and waits for a mix to finish. Its [range reader](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/LosslessRangeProxy.kt#L274-L323) handles offsets and lengths for the native player.
- The [ranker](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/LosslessSources.kt#L146-L174) favours lossless formats and nearby sources. The [parallel search](https://github.com/ozyern/exhale/blob/v1.0.703/desktop/app/src/main/kotlin/com/ozyern/exhale/desktop/player/LosslessSources.kt#L504-L552) can end as soon as the leading result reports at least 44.1 kHz. A better source may arrive later. The same code contains special cases for an artist and a list of titles, which can also match unrelated songs.
- Android [checks the live codec before using stored metadata](https://github.com/ozyern/exhale/blob/v1.0.703/app/src/main/kotlin/com/ozyern/exhale/ui/player/AudioQualityBadge.kt#L71-L90) and [has a stall guard](https://github.com/ozyern/exhale/blob/v1.0.703/app/src/main/kotlin/com/ozyern/exhale/playback/MusicService.kt#L3691-L3791) for failed lossless playback. Rate, container, decoder format and output device format answer different questions.

### Recommendations for Cosmotune

1. Keep the existing [background upgrade logic](../app/src/main/java/com/cosmotune/music/playback/QualityUpgrade.kt) and [three-second decoded duration check](../shared/src/jvmSharedMain/kotlin/com/cosmotune/audio/RecordingUpgradePolicy.kt). Keep explicit choices pinned. Match the recording by ID when possible and check version, duration, album and artist evidence before changing playback. Avoid per-artist rules.
2. Give each row in [Source comparison](../sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/nowplaying/AudioDetailsSheet.kt) a reason for the final decision. Distinguish recording found, verification required, stream opened, format decoded and switch rejected. Keep output format separate from source depth.
3. Consider an optional open catalogue with provenance, licence and attribution on every release. Label live radio as live. A station airing a song cannot stand in for a seekable album track.
4. Limit speculative preloads to the next likely item on metered connections. Measure startup time, bytes discarded after a skip and recovery after a dropped connection. An upgrade should survive a seek and should never rewind the queue after the listener changes tracks.

## Lume TV Player

The [installation page](https://lume-tv-be0.pages.dev/#como-instalar) describes an externally supplied library, personal M3U lists and XMLTV programme guides. Its copy advertises a 24-hour trial followed by R$10 per 30 days. The page lists Android, Android TV, Fire TV, Windows and iPhone builds. It describes Samsung Tizen and Roku as upcoming. I found no LG webOS installation on that page.

- **Installation** — Present a device picker, recommend the universal APK when architecture is unknown, explain smaller packages and put sound, update and installation troubleshooting next to the matching download. Keep LG webOS pairing visible.
- **Source choice** — The site describes prioritising Portuguese-language tracks and using subtitles for original audio. Translate that into user preferences for language, original audio, forced subtitles and accessibility captions. Prefer the actual audio track list over a filename. Never silently disable accessibility captions.
- **Player** — The site advertises preparation on the details page, decoder recovery on a missing picture, fine subtitle timing and a connection test. First preload metadata and manifests. Require a play action before large media transfers. Offer a diagnostic that separates connection, media availability and decoder output.
- **TV** — Keep the current remote navigation. Surface profile-specific progress and a compact Now / Next view with local times and an explicit schedule-unavailable state. Confirm remote focus remains on the same channel after refresh.

## Joi Tunes

[Chris Yates's four screenshots](https://x.com/chrisyatesdev/status/2134516516464824399) show three South Arcade EPs and the artist page. He credits some of the art extension to iOS photo editing. [Joi Tunes](https://apps.apple.com/us/app/joi-tunes-music-library/id6740175148) supports custom imagery and colours. These pictures do not establish automatic artwork generation.

| Screen | Detail to try |
| --- | --- |
| [2005](https://pbs.twimg.com/media/HZ9TJu7XoAAHBmh.jpg?name=orig) | The square cover stays intact. Cyan around the cover becomes a darker blue behind white text. |
| [PLAY!](https://pbs.twimg.com/media/HZ9TJu5XYAAKDUq.jpg?name=orig) | The same layout uses dark controls on a pale green field. Choose text and icon contrast per surface. |
| [Welcome 2 The Real World](https://pbs.twimg.com/media/HZ9TJu5WwAEsYLO.jpg?name=orig) | A small editorial note follows the controls. Add a stable backing behind the title where the image becomes bright. |
| [South Arcade](https://pbs.twimg.com/media/HZ9TdYiXgAEYz_7.jpg?name=orig) | A wide image sets the palette. Artist identity, primary controls and one latest-release card come before the song list. |

In [Cosmotune's release page](../sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/pages/CosmoReleasePage.kt), keep our current controls and derive a restrained background from the cover edges. Preserve the full square art. Use [existing artist visuals](../sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/pages/ArtistVisuals.kt) with a still fallback, and offer a local replacement and reset. Reserve space for the mini-player so its buttons never cover tracks. Use a side-by-side hero on wide screens and keep focus outlines distinct on TV.
