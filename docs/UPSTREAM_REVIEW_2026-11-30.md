# Upstream check, 30 November 2026

Read-only research. Cosmotune checked: main at 1.0.37 (`4d77b94c1`). Nothing there was edited or built.

## How this was done, and two things to know

- All 24 tracked repos were compared from the pins in `docs/UPSTREAM_SNAPSHOT_2026-11-16.json` to today's branch heads (GitHub compare plus every commit subject, plus releases since 12 Nov). New snapshot: `docs/UPSTREAM_SNAPSHOT_2026-11-30.json`.
- **A later review already exists.** A 20 November review, kept outside the repo, moved the pins on 20 November, and `docs/UPSTREAM_IMPLEMENTATION_2026-11-21.md` took a set of ideas from that range. The 16 November pin is shown below as asked; where a change sits between the 16th and 20th it is marked "(seen 11-20)" and graded against Cosmotune's code today, so nothing already built is proposed again. The 20 November heads are stored in the new snapshot as `reviewed1120Head`.
- Cosmotune is far ahead of the 23 November audits: the gap work from those audits is merged. Many things the audits called Missing (live chat, channel groups, lock, next chapter, volume boost, skip silence, auto-delete played, queue move to top, Radio from BitChord 1.10, and so on) are Have now. Every Have/Partly below comes from a grep or read of the 1.0.37 tree plus those status files; "Missing" means grep found nothing under any obvious name.
- Dotify (`AsHfIEXE/Dotify`) now answers HTTP 404 (removed, renamed or private). It was unchanged at the last check, so nothing is lost.
- Declined by an earlier decision and not re-proposed: beat-synced and animated cover backgrounds (MN-10), Material 3 Expressive and liquid-glass UI (Orbit is flat by design), Discord, hero-trailer autoplay (W35), app-icon choice (M59), player theme switch (M49), paid or key-based services, Usenet, adult sources, piracy scrapers, add-on gateways (Mornye-Extension).

Legend: Have / Partly / Missing / Declined / In progress. Worth it: High, Medium, Low.

---

# 1. Tracked repositories (24)

## BitChord (`kushagrasinghx/BitChord`, GPL-3.0)
Pin `acf219a7e4` → `a085ac6fa7`. Releases: **v1.10 (21 Nov, already taken)** and **v1.10.1 (28 Nov, hotfix)**. 414 commits from the old pin, 32 after v1.10.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Update is checked against GitHub's published SHA-256 and size before it installs | fix (security) | Partly | `app/.../data/AppUpdateChecker.kt` reads only the asset size (`assetSize`); no digest anywhere in the update path | High: tiny change, protects every one-click update |
| Musixmatch and PaxSenix lyrics removed after a legal notice | fix | Have | Both sources already removed (`docs/lyrics-sources-2026-11.md`; `AppSettings.kt` wipes the stored key) | Low: done |
| Next, Previous and seeking from the notification, headset or Android Auto act like the in-app buttons, also while casting and with shuffle | fix | Partly | Slots reserved in 1.10 work (`NotificationButtons.kt`); cast and shuffle edge cases not verified | Medium: worth a device test |
| No lost or replayed song at a crossfade handoff; repeat-all never crossfades a song into itself | fix | Partly | `CrossfadeController.kt` handles repeat-one; one-song repeat-all not checked | Low |
| Sleep timer pauses whatever is playing: phone, Cast or watch | fix | Partly | `SleepTimerWatcher.kt`; the fade skips Cast (noted in the 1.10 report) | Medium |
| Queued downloads survive the app being killed, restart cleanly, say when storage is full | fix | Have | `docs/DOWNLOAD_RECOVERY.md`, `music/download/DownloadService.kt` | Low: done |
| USB DAC: position drift after underrun, short packets, DAC volume remembered per device | fix | Partly | `docs/DIRECT_OUTPUT.md` covers exclusive output; per-device DAC volume not found | Low |
| 16-bit sources bit-exact, limiter catches crossfade and echo peaks, pipeline reports only what was measured | fix | Have | `PeakLimiter.kt`, `AudioPipelineDialog.kt`, `shared/audio/DeliveredAudio.kt` | Low: done |
| Offline Last.fm and ListenBrainz scrobbles queue and send later | fix | Have | `ScrobbleManager.kt`, `listening/ScrobbleQueue` | Low: done |
| Credentials encrypted and kept out of backups; Copy Log hides signed links and tokens; app-open count off | fix | Partly | `AuthStore.kt`, `data_extraction_rules`; log redaction exists only for Listen Together (`ListenTogether.kt` `redact`) | Medium: a shared log redactor is cheap |
| Modules cannot reach the home network; add-ons and redirects drop credentials meant for another server; WebDAV password only goes to WebDAV; only trusted apps control playback | fix (security) | Partly | `PlaybackService.kt` `onConnect` exists, allow-list not verified; provider package rules in `docs/PROVIDER_*.md` | Medium: review once |
| Replay Year as animated shareable stories | feature | Partly | `ui/replay/ReplayStoryPage`, `ReplayShareSheet.kt` (cards, no animated year film) | Medium |
| Google Drive backup with auto-sync | feature | Declined | Own cloud sync plus WebDAV auto backup (`data/stats/AutoBackupWorker.kt`) | Low |
| Animated lyrics share clip (story video) | feature | Have | 9:16 video clip (status M7) | Low: done |
| AutoMix artwork transitions between mixed songs | feature | Missing | No cover cross-morph in `CrossfadeController.kt` | Low: Orbit keeps covers still |
| Apple Music-style button animations | feature | Declined | Orbit identity | Low |
| Option for total duration instead of time left | feature | Partly | Seek bar shows elapsed and remaining (`PlayerControls.kt`); no toggle | Low |
| Hide lyrics preview; turn off Spotify Canvas | feature | Have | `inlineLyrics` (off by default), `openCanvasEnabled` | Low: done |
| Search can filter to my library; swipe to queue in live results | feature | In progress | Search builder's work (not re-checked) | n/a |
| Track-number sort for local albums | feature | Have | `data/LocalGroups.kt` sorts by track number | Low: done |
| High-res covers for YouTube video tracks; local tracks show their own cover | fix | Have | `data/remote/EmbeddedArt.kt`, `RemoteArtworkStore.kt` | Low |
| YouTube Music timed lyrics; synced preferred over plain; lyrics from local MP3 | feature | Have | `data/lyrics/YouTubeLyrics.kt`, `EmbeddedLyrics.kt` | Low: done |
| AC-4 audio plays through FFmpeg | feature | Partly | Platform decoder only (`PlaybackService.kt` near line 7001) | Low |
| Loudness limiter engages with spatial audio | fix | Partly | `SpatialAudioProcessor.kt` runs after loudness; no explicit rule | Low |
| Android Auto: new list no longer crashes or resumes at the wrong song | fix | Partly | Not verified on a head unit | Low |
| Widget clears when the queue is empty | fix | Partly | `widget/MediaWidget*` not checked | Low |
| Translations, CI, TV APK upload | skip | n/a | | n/a |

## LastWave Native (`Clash-Projects/LastWave-Native`, GPL-3.0)
Pin `7070bb2ea2` → `8729fcd647` (321 commits; 11-20 head `b4889eeb19`). Release **5.3.0 (24 Nov)**; 5.2.1 (13 Nov) was seen before. Notification Repeat, pause-on-mute resume, letter lift and band-name fixes were taken on 21 Nov.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| AutoMix Pro: audio analysis, beat alignment, bass exchange, lyric-aware cues | feature | Have | `CrossfadeController.kt`, `playback/smart/TrackAnalyzer.kt`, `docs/BEAT_MODEL_COMPATIBILITY.md` | Low: done |
| Live "studio" popup with both songs and transition waveforms | feature | Partly | Mix view popup shows tempo, key, loudness (status M51); no waveforms | Low |
| Lyrics inside Now Playing with saved Auto or Center alignment | feature | Have | Player options, inline lyrics (`docs/UPSTREAM_PLAYER_2026-11-16.md`) | Low: done |
| LastWave signature card for intros and unavailable lyrics | feature | Declined | Their branding | Low |
| Flow and Halo lyric styles with in-player chooser; letter-by-letter lift | feature | Partly | Letter lift Have (`LetterLift.kt`); style chooser not built | Low |
| Lyra beat-synced artwork motion | feature | Declined | MN-10 (beat-synced backgrounds not taken) | Low |
| ListenBrainz and Libre.fm scrobblers | feature | Have | `ListenBrainzManager.kt`, `LastFM.kt` (Libre.fm endpoint) | Low: done |
| More listening charts, records, comparisons; collapsing Stats header | feature | Partly | Replay and Listening stats exist; no period-vs-period comparison | Medium |
| Waveform seek bar style; pause at zero volume; Repeat in notification | feature | Have | `WaveformSeekRow`, `MuteResume`, `NotificationButtons.kt` | Low: done |
| Headphone music recognition (identify audio from other apps) | feature | Partly | Microphone recognition only (`data/recognition/SongRecognition.kt`, Shazam-style); no playback capture | Medium: needs capture consent flow |
| AutoEQ import/export and typed Q, gain, frequency | feature | Have | `audio/HeadphoneEq.kt`, `EqPresetText.kt`, `EqualizerScreen.kt` | Low: done |
| Auto-sliding Artist Spotlight on Home | feature | Missing | No artist pager on Home | Low |
| Hide Quick access on Home | feature | Have | Home sections setting (`CosmoLookSettings.kt`) | Low: done |
| Local songs and Downloads pills above playlists | feature | Partly | Library has Cached songs and Local music entries; not as a pill pair | Low |
| Choose download quality per track | feature | Have | `ui/providers/ProviderDownloadQualityPicker.kt` | Low: done |
| DSD: DSF/DFF recognition, DoP output, DSD badge | feature | Have | `docs/DSD_TRANSPORT_AND_EQ.md` | Low: done |
| USB DAC volume mode (fixed 100 percent), configurable exclusive buffer, 88.2 to 352.8 kHz without resampling, OLAF stall fixes | feature/fix | Partly | `docs/DIRECT_OUTPUT.md`; fixed-100 mode and buffer setting not found | Low: audiophile only |
| Stop at playlist end and reshuffle each repeat round | fix | Have | `PlaybackService.kt` `reshuffleIfRoundRestarted` | Low: done |
| Song matching when credits differ; exclusions honoured in Home and radio | fix | Have | `MusicFeedback.kt`, `ArtistIdentity` (11-21) | Low: done |
| In-app update download and install | feature | Have | `UpdateInstallReceiver.kt` | Low: done |
| Material 3 Expressive UI, new 3-dot menus, progressive blur | redesign | Declined | Orbit | Low |
| Backups keep credentials and more audio settings | fix | Declined | Cosmotune keeps secrets out of backups on purpose | Low |
| Discord card only while playing | fix | Have | `PlaybackService.kt` presence handling | Low |
| Headphone: Atmos routed to USB DAC through the spatializer | fix | Partly | `AndroidPlatformSpatial.kt` | Low |

## LastWave Desktop (`Clash-Projects/LastWave-Desktop`, no licence found: ideas only)
Pin `2436953aaa` → `2da432efe0` (202 commits; 11-20 head `90bb64c550`). Releases **v2.2.0 (21 Nov), v2.3.0, v2.4.0 (22 Nov), v2.5.0 (24 Nov), v2.6.0 (26 Nov), v2.6.1 (28 Nov)**.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Local music library (Songs, Albums, Artists, Folders, Playlists) | feature | Have | `data/LocalGroups.kt`, `LocalMusicScreen.kt`, desktop `DesktopLocalMusic.kt` | Low: done |
| Spotify as the recommendation source | feature | Declined | Needs a Spotify web session | Low |
| Offline queues for three scrobblers, strictly serialised submissions | fix | Have | `DesktopScrobbling.kt`, shared queue | Low: done |
| Jam: browser guests join without installing | feature | Partly | Browser companion exists; guest join for rooms was built (status M38 done) | Low |
| Window snapping, Snap Layouts on the maximize button, opening maximised | feature | Missing | Custom frame in `DesktopWindowChrome.kt` | Low |
| Linux arm64 packages, AppImage updates in place; macOS Now Playing and media keys | feature | Partly | `docs/DESKTOP_RELEASES.md`; macOS metadata done in 1.0.24 | Low |
| Glass UI everywhere, artwork theme, 29 fonts, five mini-player styles | redesign | Declined | Orbit | Low |
| Self-healing YouTube sign-in after corrupt WebView data | fix | Partly | `DesktopAccounts.kt` | Low |
| DAC that rejects hardware volume falls back to software volume | fix | Partly | Not found | Low |
| Playback stays paused on device loss, sleep or route change | fix | Have | Built from the 23 Nov list | Low: done |
| Now Playing Full Bleed and Minimal layouts, 9:16 Canvas edge to edge | feature | Declined | Orbit layouts; OpenCanvas covered elsewhere | Low |
| One-click Performance Mode | feature | Partly | Performance settings exist (`AppSettings.kt`) | Low |
| Kinetic lyric animation styles, duet lyrics, glowing instrumental-break note | feature | Partly | Duets and gap dots Have (`LyricGaps.kt`); animation packs Declined | Low |
| Statistics from the local play log, real durations, top 100, delta badges, tap a day bar to see its tracks, right-click menus | feature | Partly | Replay and Listening stats; no deltas or per-day drill-down | Medium |
| One "Scrobbler accounts" card with a primary scrobbler | feature | Partly | Separate rows per service | Low |
| Local profile picture crop and custom display name | feature | Missing | Not found | Low |
| Global interface zoom with keyboard shortcuts | feature | Have | `CosmoLookSettings.kt` interface size | Low: done |
| Per-add-on on and off switches | feature | Have | Sources page rows | Low: done |
| Windows media shell can scrub (SMTC seeking) | feature | Have | `DesktopWindowsMedia.kt` `onSeek` | Low: done |
| Interactive "Ear Profile" customiser in the equaliser (Listen and Tell) | feature | Missing | EQ has headphone profiles and AutoEQ, no listening test | Medium |
| Smooth wheel scrolling, frosted menus, glass shader | polish | Declined | Orbit | Low |
| 15 languages | feature | Declined | English only | n/a |

## Lokal desktop (`lokal-music/desktop`, was `lokal-music/lokal`, MIT) and Lokal mobile (`lokal-music/mobile`, was `lokal-mobile`, GPL-3.0)
Desktop pin `5077665df6` → `942471cc04` (118 commits; 11-20 head `1256eb74ae`), release **desktop 18.0.2 (29 Nov, rolling tag)**. Mobile pin `a2b79d5895` → `ad179bb9ac` (126 commits; 11-20 head `04f599ffb9`), no release since 8 Nov.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Fullscreen track-details toggle remembered; auto-show lyrics toggle | feature | Partly | Full-screen player settings exist; no auto-lyrics toggle | Low |
| Mica and Acrylic footer bar surfaces | feature | Declined | Solid bars by design | Low |
| Reorder and hide sections of Local Home | feature | Have | Home sections setting | Low: done |
| Sonos groups and UPnP receivers; stale-poll, split-reply and screen-off Cast fixes | feature/fix | Partly | DLNA/UPnP Have (status M53); Sonos not tested | Low |
| Desktop to phone: Send to mobile, paired song transfers, multi-desktop pairing | feature | Have | Device sync copies missing files both ways (status M43); one desktop at a time | Low |
| Duplicate cleaner | feature | Have | `listening/LocalLibraryAudit.kt` | Low: done |
| Own cover for a playlist | feature | Have | `data/covers` (11-21) | Low: done |
| Volume boost above 100 percent | feature | Have | Sound effects volume boost (`SpatialAudioProcessor.kt`) | Low: done |
| Download progress notifications and history | feature | Have | `DownloadService.kt` (status M101) | Low: done |
| Shuffle that avoids recent repeats | feature | Have | `music/playback/FreshShuffle.kt` | Low: done |
| Offline motion covers and Spotify Canvas | feature | Partly | Canvas cache exists | Low |
| Edit YouTube clips for a track's video | feature | Missing | Not found | Low |
| Interactive recap dashboard on mobile | feature | Partly | Replay; recap artwork was not taken on 21 Nov | Low |
| Genre tiles with chromatic covers | feature | Missing | Genres use Cosmotune's own tiles | Low |
| Windows installer skin, Linux updater fixes, iPhone widgets, Russian | other | n/a | Not applicable | n/a |

## Mornye (`mornyeapp/Mornye`, LGPL-3.0, Flutter and Rust: ideas only)
Pin `45df986066` → `af9a4d6422` (788 commits; 11-20 head `c4a1c7b812`). Releases **v5.4.0 (17 Nov, seen 11-20)** and **v5.4.5 (24 Nov)**.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Parametric equalizer, up to 20 filters, AutoEQ-style text import and export | feature | Have | `audio/HeadphoneEq.kt`, `EqPresetText.kt` | Low: done |
| Cast to DLNA/UPnP and FCast receivers | feature | Partly | DLNA Have; FCast not built | Low |
| Home always personal, Search its own tab | feature | Declined | Search sits in one place in every mode | Low |
| "Recommended for you" daily shelf from outside the library | feature | Partly | `recommendations/DiscoveryFeed.kt` (daily mix, rediscover) | Medium |
| More Home mixes: Deep Cuts, Year Mix, rotating artist mixes, per-genre shelves | feature | Missing | Only `daily_mix` and `rediscover` | Medium: built from local history, no network |
| Home status line (new since last visit, downloads) and "Finish your collection" | feature | Missing | Not found | Low |
| Pin albums, artists, genres and folders to Home | feature | Partly | Playlists pin first (`LibraryScreen.kt` `pinnedFirst`) | Medium |
| Quick Play: nine library songs, one tap | feature | Missing | Not found | Medium |
| Autoplay learns by output and from how mixes were received | feature | Partly | `LocalPreferenceLearning.kt`, `OnlinePreferenceModel.kt` | Low |
| Full listener profile page and Share profile as a story image | feature | Partly | Replay cards (`ReplayShareSheet.kt`) | Medium |
| Download focus mode for an external player | feature | Declined | Cosmotune is the player | Low |
| Hand-edit lyric translations, readable translation tags | feature | Partly | Lyrics editor Have; translation editing not found | Low |
| Share-lyrics card styles: story, square, wide, sizes, alignment | feature | Partly | `AndroidLyricsShareSheet.kt` (9:16 only) | Medium |
| Play together over Link; phone hosts Link and lends storage; computer-library visibility | feature | Partly | Rooms and device sync cover play together and file copy; phone-as-host not built | Low |
| Update saved songs' tags from a connected device | feature | Missing | Not found | Low |
| Per-song lyric timing offset; best-timed provider first | feature | Have | `lyricsOffset`, `LyricsAligner.kt` | Low: done |
| Sort a playlist's songs by title, artist, album, date added | feature | Have | `SongSort` (`AppSettings.kt`) | Low: done |
| Headphone resume with three modes, name your car, sleep timer to end of song, loud-volume warning | feature | Have | Player options (`PlayerOptions.kt`), `SleepTimerWatcher`, loud-volume setting | Low: done |
| Skip silence, resampler quality, SoXR, smart dither (TPDF HP), ALAC conversion | feature | Partly | Skip silence and resampler Have; dither choice and ALAC export not found | Low |
| Hi-res authenticity check, null test, compare with another file | feature | Partly | `LibraryAudioAnalysis.kt`, `docs/LOCAL_LIBRARY_TOOLS.md`; no spectrum view or null test | Medium |
| Genre browse, tap action choice, shuffle button on Songs, folder playlists with subfolders | feature | Partly | Genres in search; "create playlist from folder" not found | Low |
| Queue: lock against edits, add without duplicates, swipe to play a copy next, save whole queue as playlist | feature | Partly | Save as playlist Have (`OrbitQueue.kt`); lock and copy-next not found | Low |
| Slide a finger over songs to select them | feature | Missing | Select mode is tap based | Low |
| Lyrics: offline romanisation, .lrc beside songs, bilingual LRC, lock-screen sung line | feature | Have | `StatusBarLyrics.kt`, `EmbeddedLyrics.kt`, romanisation | Low: done |
| Scrobble to Last.fm, Libre.fm, ListenBrainz on mobile | feature | Have | Scrobbling code | Low: done |
| Volume normalisation can turn quiet songs up | feature | Partly | `PeakLimiter.kt`, loudness; no make-up gain claim verified | Low |
| New releases from favourite artists on Home; saved offline artist page | feature | Partly | New releases worker Have (`ReleaseCheckWorker.kt`); offline artist page not found | Low |
| Spring motion, iOS 27 glass, Material 3 Expressive | redesign | Declined | Orbit | Low |
| Windows taskbar thumbnail playback buttons | feature | Have | `DesktopWindowsTaskbar.kt` | Low: done |

## Mornye Extension (`mornyeapp/Mornye-Extension`, LGPL-3.0)
Pin `12530ceda4` → `0d7aae52ee` (24 commits; 11-20 head `39e1e0905c`). No releases. Provider add-ons: custom Amazon download endpoint, Tidal tokens, Deezer playlists past 200, YouTube Opus tokens, SoundCloud albums. **Declined** (gateways and paid or private services; same ruling as 21 Nov). Nothing new.

## Mochy (`realidkroo/Mochy-Music`, GPL-3.0)
Pin `6e5b137117` → `fda4661f16` (160 commits; 11-20 head `a5bc898b67`). Releases **8.4.3 (20 Nov, seen 11-20), 8.4.4 (21 Nov), 8.4.5, 8.4.6 (23 Nov), 8.5.0 pre (25 Nov), 8.5.1, 8.5.2 (29 Nov)**.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| 8D audio, 3D room, saved effect presets | feature | Have | Sound effects (status M45, M103) | Low: done |
| Custom crossfade transition editor | feature | Missing | Crossfade has length and mode only | Low |
| Audio FX mixer with EEL2 "liveprog" scripts (JamesDSP) | feature | Missing | Not found | Low: power users, GPL-2 dependency |
| Profiles: several people on one phone, each with library, history, logins | feature | Partly | Account profiles (`AccountSessions.kt`), Watch profiles; not a whole-app profile | Medium |
| ListenBrainz scrobbling | feature | Have | `ListenBrainzManager.kt` | Low: done |
| Lyrics in the notification | feature | Have | `StatusBarLyrics.kt` | Low: done |
| Offline mode | feature | Have | Extras offline mode (`CosmotuneApplication.kt`) | Low: done |
| Lyrics provider order override; Unison provider | feature | Have | `lyricsSourceOrder`; status M1 | Low: done |
| Cloud backup to Dropbox, OneDrive, WebDAV | feature | Partly | WebDAV Have; Dropbox and OneDrive need app keys (R125 decision) | Low |
| Import a playlist from a link | feature | Have | Spotify, Apple Music, Deezer, Amazon links (status M104) | Low: done |
| Songs shared from a file manager play where they are | fix | Have | `content://` handling (`Downloads.kt`) | Low: done |
| Custom UI font import | feature | Missing | Watch subtitles accept your font; app text font fixed choices | Low |
| Sound-file analyser with spectrum (beta) | feature | Missing | No spectrum view | Medium |
| Direct USB: own driver or libusb, more DACs, 4 and 8 channel, Apple USB-C adapter | feature | Partly | `docs/DIRECT_OUTPUT.md` | Low |
| Module system, module store, security sheet, signed code modules | feature | Declined | Cosmotune uses signed provider packages | n/a |
| Unified yearly rewrap, floating lyrics, Origin Island, HyperOS | feature | Partly | Replay; overlays need a permission | Low |
| Landscape fills camera cutout; video quality picker in player menu (seen 11-20) | fix | Partly | Reviewed 11-20 | Low |

## AETHER (`GHOSTxASR/AETHER`, GPL-3.0)
Pin `d952c18c57` → `9e5dac6735` (2 commits). Releases **v3.0.0 (20 Nov, taken 21 Nov)** and **v3.1.0 (25 Nov)**.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Two-way sync of a playlist with its copy in your YouTube Music account (adds, removals, renames) | feature | Partly | Liked songs sync (`MainViewModel.kt` `syncLikedMusic`); other playlists not mirrored | Medium |
| Home-screen widgets 2x2 and 4x2 | feature | Have | `widget/MediaWidget*` | Low: done |
| Soft lights in the cover's colours behind Now Playing | feature | Declined | Flat Orbit | Low |
| Put any list in order with a visible key and remembered order | feature | Partly | `LibrarySort`, `SongSort`, `LocalMusicSort` | Low |
| EQ and Automix shape FLAC; ALAC plays everywhere; ReplayGain by tags; bit-perfect to USB DAC on Android 14+ | feature | Have | Loudness and ReplayGain (`SettingsSheet.kt`), `DIRECT_OUTPUT.md` | Low: done |
| Latin letters first, large, in Verse lyrics | feature | Missing | Romanisation exists, "Latin first" layout does not | Low |
| Keeping a song takes seconds (short ranges at full speed) | fix | Have | `AudioCache.kt` chunked fetch | Low: done |
| FLAC on Samsung phones played as loud static: use Android's own decoder | fix | Partly | FLAC route not checked (ALAC and AC-4 use the platform decoder) | Medium: a Samsung-only risk worth a device test |
| Ending a cast returns music to headphones or speaker it came from | fix | Partly | `AudioRouting.kt` | Low |
| Song just kept lands at the top of Kept; artist's music videos play in a row | fix | Partly | Not checked | Low |

## Euthopiar (`TheARCreactorGUY/Euthopiar`, was `Euthopiar-`, no licence: ideas only)
Pin `b6bb9210f1` → `b78b7191dc` (3 release commits). Releases **v1.3.0 (21 Nov), v1.3.1 (22 Nov), v1.4.0 (29 Nov)**; v1.2.0 (15 Nov) was seen.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| TV companion: find the TV on Wi-Fi, "Play on TV" hand-off with headers, subtitle and time, remote with D-pad and phone keyboard, push add-ons to the TV | feature | Partly | Phone remote (`TvPhoneRemote.kt`, `docs/LAN_REMOTE.md`), Watch cast sheet (`WatchCastSheet.kt`); pushing add-on lists to the TV not built | Medium |
| DLNA/UPnP cast; external players found on Android 11+ (VLC, MX, Just Player, mpv) | feature | Have | `WatchCasting.kt`, `WatchExternalPlayer.kt` | Low: done |
| Sync deletions with tombstones and server watermarks | feature | Have | `SyncWatchLibrary.kt`, cloud sync | Low: done |
| Trakt (PKCE) and Simkl two-way, loop prevention | feature | Have | `WatchTrackingService.kt` | Low: done |
| Smart auto-cache: priority eviction, size limit, stale retention days, clear P2P cache on exit, low-space guard | feature | Partly | Cache limit and clear (`WatchSettingsPage.kt` Cache dialog) | Medium |
| Switch to turn P2P streams off | feature | Have | Plugins page switch (status W36) | Low: done |
| Persistent multi-episode batch downloads; UI blur switch | feature | Have | `WatchBatchDownloads.kt`; blur-free setting | Low: done |
| Cold-start fixes: deferred cache work, single-flight DNS, first six rails in parallel | fix | Partly | Not measured | Low |
| Liquid-glass navbar, 12 tab transitions | redesign | Declined | Orbit | Low |

## AntennaPod (`AntennaPod/AntennaPod`, GPL-3.0)
Pin `45de161929` → `9f4c8eec49` (30 commits; 11-20 head `c45496dc56`). Release **3.13.0 (22 Nov)**.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Password-protect the "add feed" screen (parental control) | feature | Have | `podio/PodioFollowLock.kt` | Low: done |
| Queue swipe: move to top or bottom, share | feature | Have | `PodioQueuePage.kt` (status P15) | Low: done |
| Widget resizing | feature | Have | One widget, 2x2 and 4x2 | Low: done |
| Honour skip-intro/outro and speed changes during playback | fix | Partly | `PodioShowRules.kt` exists; live apply not verified | Medium |
| Use the show's current auto-delete setting when an episode finishes | fix | Partly | `deletePlayedDownloads`, `PodioShowRules.deletePlayed` | Low |
| Skipped episodes become played again; chapter tap after service stopped | fix | Partly | Not verified | Low |
| Sleep timer vibrates again after extend or reset; 12 not 00 at noon | fix | Partly | `SleepTimerUi` | Low |
| Pull to refresh chapters | feature | Missing | Not found | Low |
| Bottom navigation for everyone, more audio formats, filter dialog, Wear OS screens | other | n/a | | n/a |

## Mihon (`mihonapp/mihon`, Apache-2.0)
Pin `4823ba69ca` → `0cbc0f1713` (24 commits; 11-20 head `f64d82b942`). No release since v0.21.3 (25 Oct).

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Chapter starts loading from the page it opens on; download the page you are on first; load ahead only in the chapter being read | fix | Partly | `manga/.../MangaReader.kt` preloads; open-page-first order not verified | Medium |
| Stop a cancelled page download hanging the decoder | fix | Partly | Not verified | Low |
| Extension store shows icons | feature | Have | `MangaExtensions` store rows | Low |
| Navigation 3, WebView screen, Android 17 prompts, crash guards | maintenance | n/a | | n/a |

## Kotatsu parsers redo (`Kotatsu-Redo/kotatsu-parsers-redo`, GPL-3.0)
Pin `a90648aebd` → `8e4b04f3df` (26 commits; 11-20 head `172b68d776`). Release rolling `parsers-bundle` (13 Nov). Cosmotune took the range up to `9f1b46a9e0` on 21 Nov.

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| MangaWorld rebuilt after its redesign; "Cancellato" status | fix | Missing | After `9f1b46a9e0` | High: source repair, Italian users |
| DrakeScans rewritten, MangaSusuku fixed, Voratoon update, a wait fix | fix | Missing | After `9f1b46a9e0` | Medium |
| DoujinDesu and LectorHentai repairs | fix | Declined | Adult sources are excluded by policy | n/a |

## Tsuki (`TsukiAndroid/Tsuki`, GPL-3.0)
Pin `f410269b9b` → `60423b9f18` (309 commits; 11-20 head `90fa804cfc`). Releases stable-latest and beta-latest (27 and 28 Nov), alpha-latest (28 Nov).

| Change | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Transparent reader: artwork under translucent controls with an opacity slider | feature | Missing | `MangaReaderOptions.kt` has no control opacity | Medium |
| Browser Source: read a site's chapters inside a built-in browser, with ad and cosmetic filters, progressive image extraction | feature | Missing | Custom websites exist (status R55), no in-app browser reader | Low: ads and site terms |
| MyAnimeList linking and chapter progress sync; AniList from the browser source; MAL never moves progress backwards | feature/fix | Partly | `MangaListServices.kt`, `MangaTracking.kt`; the no-backwards rule not found | Medium |
| Consent dialog before enabling external executable code (F-Droid) | feature | Partly | Source install prompts exist; not a code-disclosure dialog | Low |
| SEO pages, F-Droid build, localisation fixes | other | n/a | | n/a |

## gPodder (`gpodder/gpodder`, GPL-3.0)
Pin `6109e60dae` → `0132680e43` (2 commits). One fix: use truncating int for mygpo timestamps (they can be fractional). Cosmotune's gPodder sync (`PodioCatalogue.kt`) should parse timestamps as numbers, not integers: **Partly, not verified; Low.** No release.

## anypod (`thurstonsand/anypod`, MIT)
Pin `96f508d63f` → `211bca2c2d` (24 commits). Releases **v2.0.0-rc.1, rc.2, rc.3 (all 29 Nov)**. A self-hosted server that turns YouTube, Patreon and X into podcast feeds; new: transcripts embedded as soft subtitles in MP4, media conversion presets, Patreon audio. Server-side, needs yt-dlp. **Skipped** (Cosmotune has its own YouTube podcast path). Nothing to bring.

## Unchanged
Podgrab, audimo, p-fm-bot, votify, spotifeed, OpenCanvas and podpull have no new commits. Dotify returns 404.

---

# 2. Leading apps, releases published after 22 November

| App | Licence | Releases after 22 Nov | Verdict |
|---|---|---|---|
| Metrolist | GPL-3.0 | nightly (30 Nov, 14.0.1+25a8623); stable 14.0.1 was 19 Nov | rows below |
| SimpMusic | GPL-3.0 | v2.7.0 (27 Nov) | rows below |
| OuterTune, Echo, Harmony Music, Gramophone, RiMusic (archived), Kreate | GPL-3.0 (Echo: no licence file) | none | no change; Kreate v2.2.5 is 6 Nov |
| NewPipe | GPL-3.0 | none (0.29.3 on 10 Nov) | player rows in part 3 |
| LibreTube | GPL-3.0 | none (nightly 2 Sep); unreleased commits only | part 3 |
| SmartTube | MIT | 32.83 (24 Nov), 32.85 (27 Nov), 32.86 (29 Nov), all beta | rows below |
| PipePipe | GPL-3.0 | none (v5.6.0 was 20 Nov) | part 3 |
| Grayjay | source-available | not on GitHub; ideas only; not re-read | none |
| CloudStream | GPL-3.0 | pre-release 28 Nov: a nsfw setting and memory-leak fixes | nothing to bring |
| NuvioTV / Nuvio Mobile | GPL-3.0 | 1.2.0-beta.4 (24 Nov); 1.1.0-beta.3 (24 Nov), beta.4 (28 Nov) | rows below |
| Anikku, Komikku, Kotatsu (archived) | Apache-2.0 / GPL-3.0 | none | no change |
| Findroid | GPL-3.0 | v1.2.1 (29 Nov) | rows below |
| AntennaPod | GPL-3.0 | 3.13.0 (22 Nov) | in part 1 |
| Pocket Casts | MPL-2.0 | 8.25.1 and 8.26-rc-1 (23 Nov) | rows below |
| Podverse | AGPL-3.0 | none | no change |
| Mihon | Apache-2.0 | none | in part 1 |
| Readest | AGPL-3.0 (ideas only) | v0.12.26 (26 Nov) | rows below |
| KOReader | AGPL-3.0 | none after 29 Sep OTA | no change |
| Jellyfin Android TV | GPL-2.0 | v0.20.1 (26 Nov) | rows below |
| Komga / Suwayomi | MIT / MPL-2.0 | 1.30.2 (24 Nov, fixes only) / v2.4.2372-3 (21 Nov, server builds) | nothing to bring |
| Plezy / Fladder | GPL-3.0 | 3.0.0-beta.1/2 (26-27 Nov) / v0.12.1 (20 Nov) | one row each |

| Change | App | Kind | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|---|
| Radio builder: pick artists, songs and genres, tune variety, one radio from all; save a radio | SimpMusic 2.7.0 | feature | Missing | Radio from one song exists (`TvSongActionsDialog.kt` station seed, `YtMusicRepository`); no multi-seed builder | Medium: stands out, fits the Radio section from BitChord 1.10 |
| Replay Mix card plays this week's, then this month's most played | SimpMusic | feature | Have | Radio stations include Replay Mix (`radio/MixGroups.kt`) | Low: done |
| Delete lyrics for a song (and never show that copy again); vote down a bad one | SimpMusic | feature | Missing | Search for lyrics and source picker exist (status M1), no "remove these" | Medium: wrong lyrics are the top lyrics complaint |
| Animated lyrics background that pulses with bass | SimpMusic | feature | Declined | MN-10 | Low |
| Search in Settings | SimpMusic | feature | Have | `SearchableSettingsGroup` | Low: done |
| More AI providers for lyrics translation | SimpMusic | feature | Declined | Needs the listener's own keys (`docs/LYRICS_TRANSLATION.md`) | Low |
| Choose the app icon | SimpMusic | feature | Declined | M59 | Low |
| AMOLED theme | SimpMusic | feature | Have | `cosmo_amoled` (`CosmoLookSettingsRows.kt`) | Low: done |
| F11 for full screen on desktop | SimpMusic | feature | Have | Native window handles F11 (`window_jni.cpp`) | Low |
| Setting to stop scrolling text so long titles cut at the edge | SimpMusic | feature | Missing | `MarqueeText` always scrolls (`LandscapePlayer.kt`) | Medium: accessibility and calm UI |
| Android Auto: Play all on playlists, tap plays the playlist as the queue, local playlists in sorted order; five Auto fixes | SimpMusic | feature/fix | Partly | `PlaybackService.kt`; Auto behaviour not re-tested | Medium |
| Equalizer preamp down to minus 30 dB | SimpMusic | feature | Partly | `EqualizerProcessor.kt` preamp exists; range not checked | Low |
| AutoMix fade over the outgoing outro, never before the last drop's second half | SimpMusic | fix | Partly | `CrossfadeController.kt` has its own planner | Low |
| Remixes and live versions no longer get the original's lyrics from Spotify and LRCLIB | SimpMusic | fix | Have | `RecordingLanguageTest`, strict recording matching (11-16) | Low: done |
| Shuffle fixes on Liked Music and offline playlists; removing one copy of a duplicated song | SimpMusic | fix | Partly | Not verified | Low |
| Android Auto "search song playback mode" setting | Metrolist nightly | feature | Missing | Not found | Low |
| Option to show the active lyric above the artwork | Metrolist | feature | Have | Inline lyrics preview under the card | Low: done |
| Synced lyrics in the desktop mini player | Metrolist | feature | Missing | `MiniPlayerPanel.kt` has no lyric line | Medium |
| LRCLIB word-synced Lyricsfile | Metrolist | feature | Missing | `LrcLib.kt` reads LRC and enhanced LRC; no "Lyricsfile" | Medium: keyless word timing |
| Always show background vocals; allow turning off YouTube captions as a lyrics source | Metrolist | feature | Have | Backing lines drawn (`EmbeddedLyrics.kt`); source list per source toggle | Low: done |
| Cache whole songs while playing, show buffered progress on the seek bar | Metrolist | feature | Partly | `AudioCache.kt` caches whole files; no buffered fill on the bar | Low |
| Start radio in every song menu; shuffle speed-dial picks on refresh | Metrolist | feature | Partly | Song menus vary | Low |
| Car Lights, Material 3 adaptive panes, iOS work, wake locks during cast | Metrolist | other | n/a | Declined or platform only | Low |
| Next-chapter key mapping (UP skips chapter) | SmartTube 32.80s | feature | Have | Remote buttons mapping (status V49), Next chapter (V6) | Low: done |
| Cast from a phone without a TV code (DIAL) | SmartTube 32.70s | feature | Have | Let phones cast here (V31) | Low: done |
| Option to stop auto-jumping to the live position | SmartTube | feature | Have | Live resume rule (V28) | Low |
| Alternative SABR streams, live stability fixes | SmartTube | fix | n/a | Cosmotune has its own stream path | Low |
| Audio night mode on Android; audio-based subtitle sync; faster embedded-subtitle sync | Nuvio Mobile beta | feature | Have | Night (status W21), automatic Sync (`watch/SubtitleSync.kt`) | Low: done |
| Subtitle font up to 60 sp; addon's own subtitle label in the list; format badge for styled subtitles | Nuvio | feature | Partly | Subtitle size/style editor Have (W4); addon label not shown | Low |
| ASS/SSA styling with libass | Nuvio | feature | Partly | ASS controls Have (W3); Android engine maps ASS to Media3 text (`AndroidVideoEngine.kt`), desktop mpv draws it | Medium |
| Memory-only torrent cache option | Nuvio Mobile | feature | Missing | Torrent settings (`WatchSettingsPage.kt`) have seeding and bind interface only | Medium: privacy |
| Android TV home-screen "Continue watching" row | NuvioTV | feature | Missing | No `androidx.tvprovider` use in `tv/` | Medium: expected on Android TV |
| Simkl rewatch support | NuvioTV | feature | Missing | Watch tracking has no rewatch field | Low |
| Keep position when switching source; restore the episode after process death | NuvioTV | fix | Have | Status W23, W53 | Low: done |
| Fall back to the next source on VC-1 or tunnelled decoder failure | NuvioTV | fix | Have | Source fallback (W23) | Low |
| Blu-ray BDAV/BDMV M2TS over HTTP and ISO, DTS-HD and LPCM track lists | NuvioTV | feature | Missing | `m2ts` container accepted only | Low |
| Usenet sources, connection tuner | Nuvio | feature | Declined | Paid providers | n/a |
| Frosted side panel toggle, trailer continues on details | NuvioTV | feature | Declined | Hero trailer W35, Orbit | Low |
| Home sections load independently so one failure leaves the rest | Findroid 1.2.1 | fix | Have | Per-row loads (`DefaultWatchRepository.rowPage`) | Low: done |
| libmpv off the main thread; Samsung audio-out and Pixel hwdec workarounds | Findroid | fix | n/a | Android uses Media3; desktop mpv is separate | Low |
| Server-preferred subtitle track honoured; playback-stopped events on queue advance; local AC3/EAC3/DTS/TrueHD decoder check; Vimu package | Jellyfin Android TV 0.20.1 | fix | Missing | `JellyfinPlugin.kt` builds subtitle streams but reads no server default or stop report | Medium: keeps Jellyfin's watched state right |
| Hide played podcasts from the Podcasts tab | Pocket Casts 8.25.1 | feature | Have | Following hides played shows (status P23) | Low: done |
| X-Ray: spoiler-free characters, places and terms up to the current page | Readest 0.12.26 | feature | Missing | Not found | Low: heavy |
| Read a PDF beside another book with a draggable divider; share a passage as a QR code | Readest | feature | Missing | Not found | Low |
| Library: sort by several fields, drag books into your own order, search by field | Readest | feature | Partly | Collections and sort exist (`BooksApp.kt`) | Medium |
| Monthly reading calendar and reading speed | Readest | feature | Partly | Reading time tile and last seven days (status R63) | Medium |
| Favourite TTS voices and filter by engine; background read-aloud stability | Readest | feature | Missing | `BookReadAloud.kt` voice picker only | Low |
| Dock the dictionary in the notebook; Anki cards with audio | Readest | feature | Missing | Look up sheet Have (R17) | Low |
| Copy with citation; pen page-turn gestures; two-page spreads kept together | Readest | feature | Partly | Two-page option exists for manga reader; books not checked | Low |
| Custom fonts sync through WebDAV, S3, Drive; QR sign-in; gift cards | Readest | feature | Declined | Own account sync; paid plan | n/a |
| Library filters on Home and sidebar; reorderable dashboard; profile pattern lock | Fladder 0.12.1 | feature | Partly | PIN lock Have (`ProfilePins.kt`); dashboard reorder not found | Low |
| Season chips show progress; Watch Next artwork; Downloads own page | Plezy 3.0 beta | feature | Partly | Seasons list Have; not checked | Low |

---

# 3. Player UX from other players

Compared with Cosmotune's video player (`video/.../ui/player/*`, Watch player, TV player, desktop mpv). Sources: mpv-android (MIT, last release 17 Sep), Just Player (Unlicense, v0.221 on 26 Nov only bumps Media3), NextPlayer (GPL-3.0, v0.20.0 on 2 Nov and v0.21.0 on 14 Nov), plus NewPipe 0.29.2, LibreTube (unreleased commits), SmartTube 32.70 to 32.86, PipePipe 5.6.0 and FreeTube 0.26 beta since 1 Nov.

| Player feature | From | Cosmotune | Where or why | Worth it |
|---|---|---|---|---|
| Swipe left or right on the picture to seek (with a time bubble) | Just Player, NextPlayer, mpv-android | Missing | `PlayerGestures.kt` has taps, long press, vertical and pinch; horizontal dragging works only on the seek bar | High: the most common gesture on the phone |
| Double-tap seek with an adding-up pill | Just Player, NewPipe | Have | `PlayerGestures.kt`, `SeekPill.kt` | Low: done |
| Vertical swipe for brightness and volume, adjustable area | Just Player, NextPlayer | Have | Status V24 | Low: done |
| Centre swipe sets speed | PipePipe, Tubular | Have | `speedFor` in `PlayerGestures.kt` | Low: done |
| Pinch to zoom, fit and fill, aspect ratios; keep pinch working after changing scale | Just Player, NextPlayer | Have | `video_aspect_*`, `video_zoom_*` | Low: done |
| Hold for 2x | NewPipe forks | Have | `video_speed_hold` | Low: done |
| Touch lock (Just Player: long press) | Just Player, PipePipe | Have | Lock button and `PlayerLock.kt` (V7); long-press trigger absent | Low |
| Volume boost; voice boost | Just Player, LibreTube | Have | `AudioBoost.kt` (V8) | Low: done |
| Skip silence | Just Player | Have | Status V26 | Low: done |
| Next and previous chapter; seek bar divided by chapters; chapter title in the bubble | NewPipe 0.29.2, SmartTube | Have | `PlayerScrubber.kt`, V6 | Low: done |
| Chapter title stays readable on narrow players; speed and rotation scroll in the bottom controls | NextPlayer 0.21 | Partly | `PlayerControls.kt`; behaviour at 360 dp not verified | Medium: matches the narrow-width rule |
| Adaptive "More" sheet that shows only the controls that do not fit | NextPlayer (unreleased) | Missing | No overflow sheet found | Medium |
| Drag a text subtitle to a new position | NextPlayer 0.21 | Missing | Captions set top or bottom only (`PlayerSettingsSheet.kt`) | Medium |
| Second (dual) subtitle line | mpv-android | Missing | Not found | Medium: language learners |
| Styled ASS/SSA with authored positions; bitmap subtitles (PGS, VobSub) | NextPlayer 0.21, mpv-android | Partly | W3; desktop mpv draws ASS; Android maps ASS to Media3 text; bitmap subtitles not found | Medium |
| Frame step and A-B loop | mpv (keys) | Missing | Not found | Low |
| Auto frame-rate matching | Just Player, Fladder | Partly | TV: `TvRefreshRateController.kt`; phone `DisplayRates.kt` | Low |
| Tunnelled playback switch; decoder priority | Just Player | Partly | `AndroidCapabilities.kt`; decoder choice in Watch settings | Low |
| Dolby Vision profile 7 played as HDR HEVC | Just Player | Missing | Not found | Low |
| Delete or skip to next after playback; shortcut to the file chooser | Just Player | Missing | Not found | Low |
| MX Player-compatible open intents with speed and background options | NextPlayer 0.20 | Missing | Outgoing external player only (`ExternalPlayer.android.kt`) | Low |
| Speed kept for the session; remember speed per video | NextPlayer 0.20 | Have | Status V30 | Low: done |
| Settings export and import | NextPlayer 0.21, PipePipe 5.6 | Have | Status V39 | Low: done |
| Home-screen shortcuts for saved playlists | NextPlayer 0.20 | Missing | Not found | Low |
| Hide the buffering spinner while seeking | NextPlayer | Missing | Not found | Low |
| "Buffer less after starting playback or seeking" option | PipePipe 5.6 | Missing | Not found | Low |
| Queue progress and total duration for the background queue | NewPipe 0.29.2 | Missing | Shorts pager only | Low |
| Audio ducking through automatic audio-focus handling | NewPipe 0.29.2 | Partly | Focus handled in `VideoPlaybackService.kt`; ducking not verified | Low |
| Player recovers from an error and offers Retry; reload button after a crash | LibreTube (unreleased), FreeTube | Partly | Retry exists on lists; player error retry not found | Medium |
| Cast to another device running the app with remote control | PipePipe 5.6 | Have | Phone remote and Play on TV (`PlayOnTvPage.kt`) | Low: done |
| Stop auto-jump to live position | SmartTube | Have | Status V28 | Low |
| Captions styling in the player; SponsorBlock channel exclusion | FreeTube 0.26 | Have | V25, V5 | Low: done |
| Collapse the playlist while watching; move a video to top or bottom | FreeTube 0.26 | Partly | Move Have (V40); collapse not found | Low |
| "How this was made" / AI disclosure labels | FreeTube 0.26 | Missing | Not found | Low |
| Open YouTube clip links | FreeTube 0.26 | Missing | Not found | Low |
| Stations on channel home; channel tab sort order; open channel by @handle URL | FreeTube, LibreTube | Missing | `ChannelExtras.kt` has Podcasts, Courses, Releases, Posts only | Low |
| Courses tab; comment images; history sort and date filter; scheduled backups | PipePipe 5.6 | Have | V12, V44, V42, V14 | Low: done |

---

# 4. Recommended to bring in now (ranked)

1. **Take the Kotatsu parser bump `9f1b46a9e0` → `8e4b04f3df`** (MangaWorld, DrakeScans, MangaSusuku, Voratoon). Source: Kotatsu-Redo (GPL-3.0). Sketch: change the pinned revision in `manga/build.gradle.kts` and `parser-bundles.yml`, credit in `NOTICE.md`, then run the "Signed Manga parser bundles" workflow; adult sources stay filtered. Touches `manga/build.gradle.kts`, `parser-bundles.yml`, `NOTICE.md`.
2. **Verify the update file's SHA-256 before installing.** Source: BitChord 1.10.1 (GPL-3.0, idea only). Sketch: GitHub's release asset answer carries a `digest`; compare it to the downloaded file's hash before handing it to the installer, refuse and say so on a mismatch; same check on the desktop updater. Touches `app/.../data/AppUpdateChecker.kt`, `UpdateInstallReceiver.kt`, the desktop update code, `AppUpdateInstallTest.kt`.
3. **Swipe sideways on the picture to seek, with a time bubble.** Source: Just Player (Unlicense), NextPlayer (GPL-3.0), mpv-android (MIT). Sketch: add a horizontal drag branch to the fullscreen gesture detector (ignore when the drag starts at an edge or after a vertical start), reuse `SeekPill` and `PlayerScrubber`'s seek commit; add the same to Watch's player and make it a setting under Playback. Touches `video/.../ui/player/PlayerGestures.kt`, `SeekPill.kt`, `WatchPlayerPage.kt`, `VideoSettingsPage.kt`.
4. **Android TV "Continue watching" row on the launcher.** Source: NuvioTV (GPL-3.0), Plezy (GPL-3.0). Sketch: publish Watch's continue-watching items as `WatchNextProgram` entries with `androidx.tvprovider`, update on progress and clear on finish; deep-link back into the title. Touches `tv/` manifest and build file, a new TV worker, `watch/.../WatchHistory.kt`.
5. **Delete wrong lyrics.** Source: SimpMusic 2.7.0 (GPL-3.0). Sketch: a "Remove these lyrics" action in the lyrics menu that deletes the stored copy, records a block for that recording and source in `LyricsStore`, and falls to the next provider. Touches `music/data/lyrics/LyricsRepository.kt`, `LyricsStore`, `ui/player/LyricsOwnSheets.kt`, desktop lyrics menu.
6. **Radio builder.** Source: SimpMusic 2.7.0 (GPL-3.0). Sketch: a Create page where artists, songs and genres are picked, variety and discovery sliders, Start radio seeds the queue from `YtMusicRepository` radio calls plus local ranking, heart saves it. Touches `shared/.../recommendations/MusicCandidateService.kt`, `YtMusicRepository.kt`, the Explore Radio section in `sharedUi`.
7. **Subtitles: drag to reposition and a second subtitle line.** Source: NextPlayer 0.21 (GPL-3.0), mpv-android (MIT). Sketch: a vertical offset set by dragging the caption in the player, saved in the subtitle style; a second track picker that draws a smaller line above or below, mpv `secondary-sid` on desktop, a second text renderer on Android. Touches `video/.../SubtitleOverlay.kt`, `PlayerSettingsSheet.kt`, `watch/.../WatchSubtitleStyle.kt`, `WatchSubtitles.kt`, `DesktopVideoEngine.kt`.
8. **Jellyfin: honour the server's default subtitle and send "stopped" on queue advance.** Source: Jellyfin Android TV 0.20.1 (GPL-2.0, behaviour only). Sketch: read `DefaultSubtitleStreamIndex` when building streams and post a playback-stopped report before the next item starts. Touches `watch/.../plugins/servers/JellyfinPlugin.kt`.
9. **Setting to stop scrolling text.** Source: SimpMusic 2.7.0 (GPL-3.0). Sketch: one switch in Look and colours; `MarqueeText` and the Watch and Video title lines read it and fall back to a single ellipsis line. Touches `shared/.../CosmoLookSettings.kt`, `CosmoLookSettingsRows.kt`, `MarqueeText` users (`LandscapePlayer.kt`).
10. **Home mixes from local history: Deep Cuts, Year Mix and Quick Play.** Source: Mornye (LGPL-3.0, ideas only). Sketch: three new shelf kinds in `DiscoveryFeed` built from Replay data and the local ranker (old favourites not played lately, one year's top songs, nine songs one tap plays with the rest queued). Touches `shared/.../recommendations/DiscoveryFeed.kt`, `LocalRecommendations.kt`, `HomeScreen.kt`.
11. **LRCLIB word-synced "Lyricsfile".** Source: Metrolist nightly (GPL-3.0). Sketch: parse the Lyricsfile body LRCLIB now returns for some songs into word-timed lines through `EnhancedLrc`. Touches `music/data/lyrics/LrcLib.kt`, `EnhancedLrc.kt`.
12. **Manga reader: translucent controls with opacity, and open on the tapped page first.** Source: Tsuki (GPL-3.0), Mihon (Apache-2.0). Sketch: a controls-opacity slider that lets the page show through the bars; request the page the reader opens on before its neighbours. Touches `manga/.../MangaReaderOptions.kt`, `MangaReader.kt`, the page loader.
13. **Two-way mirror of a playlist with YouTube Music.** Source: AETHER 3.1 (GPL-3.0). Sketch: a Sync switch per playlist that diffs adds, removals and renames both ways by video id, reusing the liked-songs sync path. Touches `app/.../MainViewModel.kt`, `YtMusicRepository.kt`, `LocalPlaylistStore.kt`, desktop playlist code.
14. **Smaller wins to pick from:** memory-only torrent cache (NuvioMobile), hearing-test Ear Profile (LastWave Desktop), synced lyrics in the desktop mini player (Metrolist), share-lyrics card shapes (Mornye), adaptive "More" controls sheet for narrow players (NextPlayer), player error Retry (LibreTube).
