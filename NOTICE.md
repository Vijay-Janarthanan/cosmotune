# Notice

Cosmotune is free software under the GNU General Public License, version 3 (see `LICENSE`).

Desktop embedded playback uses [Swing WebView](https://github.com/webliteca/swingwebview)
(`ca.weblite:webview:1.16.0`, MIT). The [license](desktopApp/src/main/resources/licenses/swingwebview.txt) ships with the desktop app.

Optional AI karaoke adapts the MDX separator and mixed-radix FFT from
[Laya v1.9.9](https://github.com/impin2rex/Laya/tree/v1.9.9), by impin2rex and contributors
(GPLv3). It uses the [UVR-MDX-NET 9482](https://github.com/Anjok07/ultimatevocalremovergui)
vocal model by Kim / Anjok07, downloaded separately on request.

It started as a fork of **BitChord** by kushagrasinghx and its contributors,
https://github.com/kushagrasinghx/BitChord, also GPLv3, and much of its playback engine is still
theirs. The full history of that code is in BitChord's repository. Changes made for Cosmotune are listed
in `FORK.md`; the last BitChord commit we have taken is in `UPSTREAM.md`.

Cosmotune is not affiliated with, endorsed by, or connected to BitChord, YouTube or Google.

Third-party components keep their own licences. The desktop app's licence screen lists them, and for code that is part
of this tree the licence text is in the `licenses/` folder or next to the code.

Offline Korean romanisation rules and the 39-model measured-headphone catalogue are adapted from
AETHER by GHOSTxASR and contributors, GPLv3, revision fd019594548e52be06f6339bb758ff5661f15f3d.
The catalogue retains measurement-author attribution. See `licenses/AETHER-LICENSE.txt` and
`docs/AETHER_EUTHOPIAR_INTEGRATION.md`. Desktop script transliteration uses Unicode ICU4J;
Android uses its system ICU implementation. The rule that keeps writers' credits at the head of a
lyrics file from showing as sung lines (`LyricTitleHeader.isCredit`) is adapted from AETHER 3.0.0,
GPLv3, revision 0117c6eb0deaca03a045d4feb2fdfc1bca90d046; see
`docs/UPSTREAM_IMPLEMENTATION_2026-11-21.md`.

The onset comparison used to line a better copy of a song up with the one playing
(`shared/src/jvmSharedMain/kotlin/com/cosmotune/audio/AcousticAlignment.kt`) follows AETHER's
`SoundAlignment`, which AETHER credits as a port from PODIUM, GPLv3, at the same AETHER revision. It
is written afresh against Cosmotune's own decoders and is switched off by default.

The Watch JavaScript runtime bundles CryptoJS 4.2.0 (MIT, `providers/third-party/LICENSE.crypto-js`).
Watch features modelled on Euthopiar (Trakt and Simkl sync, Nuvio script plugins, profiles, casting,
debrid, download checks) were implemented independently from the services' public documentation; no
Euthopiar source is included, as its repository carries no licence.
Watch's intro, recap and credits skips for films and series read the free TheIntroDB (theintrodb.org) and IntroDB
(introdb.app) APIs, the idea taken from CloudStream (GPLv3); server markers use Jellyfin's media segments and Plex's
markers from their public APIs. The torrent downloads, sharing, network binding and play-through queue follow ideas
from torlink (https://github.com/baairon/torlink, MIT); none of its code, and none of its torrent search sources, is
included.
Watch's anime filler and recap marks and its MyAnimeList season matches read the free Jikan API (api.jikan.moe, data
from MyAnimeList); the AniList and MyAnimeList list updates use those services' public APIs. Both ideas come from
CloudStream (GPLv3) and Aniyomi (Apache-2.0); the code is Cosmotune's own.

The Android TV and browser companion ports include code from the same GPLv3 upstream at
https://github.com/kushagrasinghx/BitChord/tree/edc1e6f36febf71a118e649411d2fc21b70ead45.
Original source hashes, file links and adaptations are recorded in `tv/UPSTREAM_IMPORT.json` and
`web/UPSTREAM_IMPORT.json`. The browser helper has a separate Cosmotune identity; the original extra fonts,
icons and development extension key were not imported. Browser release archives include their installed
third-party package notices and licence texts; `tools/package-web.py` produces them with the packages. Three of the
browser player's YouTube playback files (`web/app/src/playback/youtube/botguard.ts`, `shakaHelpers.ts` and
`ShakaPlayerAdapter.ts`) are ported from LuanRT's googlevideo example and Kira (https://github.com/LuanRT/googlevideo,
https://github.com/LuanRT/kira, MIT License, copyright LuanRT); each file's header names its source.

## OpenCanvas

Cosmotune includes the OpenCanvas engine by Vijay Janarthanan (https://github.com/Vijay-Janarthanan/OpenCanvas),
which finds a song's music video and lines it up with the song. OpenCanvas is under the Apache License, version 2.0
(https://www.apache.org/licenses/LICENSE-2.0); its licence file and notice are in `licenses/OpenCanvas-LICENSE.txt`
and `licenses/OpenCanvas-NOTICE.txt`. The engine is in
`shared/src/jvmSharedMain/kotlin/com/cosmotune/music/data/canvas/opencanvas/`; its files are kept exactly as in
OpenCanvas's own repository, so that changes can be merged, which is why they carry no licence header; this notice
and the files in `licenses/` stand in for one. Apache-licensed code may be combined into a GPLv3 work, and the combined work,
Cosmotune, is distributed under the GPLv3.

OpenCanvas subject framing also includes the YuNet model from OpenCV Zoo (MIT) and YOLOX-Nano from
Megvii-BaseDetection/YOLOX (Apache-2.0). Their upstream licence texts are retained in
`licenses/OpenCanvas-YuNet-LICENSE.txt` and `licenses/OpenCanvas-YOLOX-LICENSE.txt`, with exact model
sources and SHA-256 values in `shared/src/jvmSharedMain/resources/models/PROVENANCE.md`.

## Material Color Utilities

Cosmotune picks the main colour of a cover with MaterialKolor's Kotlin port of Google's Material Color Utilities
(`com.materialkolor:material-color-utilities`, https://github.com/jordond/materialkolor). The library's POM names the MIT
licence (copyright 2025 Jordon de Hoog), and its README puts the module `material-color-utilities`, which is Google's code
(https://github.com/material-foundation/material-color-utilities) converted to Kotlin, under the Apache License, version 2.0
(copyright 2021 Google LLC). Both licence texts are in `licenses/`: `MaterialKolor-LICENSE.txt` and
`MaterialColorUtilities-LICENSE.txt`. Both licences may be combined into a GPLv3 work.

## Archivo and Hanken Grotesk

The new look sets its titles in **Archivo** (copyright 2020 The Archivo Project Authors, https://github.com/Omnibus-Type/Archivo) and its
text in **Hanken Grotesk** (copyright 2021 The Hanken Grotesk Project Authors, https://github.com/marcologous/hanken-grotesk). Both are
variable fonts under the SIL Open Font License, version 1.1, bundled unmodified, exactly as published in the Google Fonts repository
(https://github.com/google/fonts, `ofl/archivo` and `ofl/hankengrotesk`); they are in `sharedUi/src/commonMain/composeResources/font/`, and the watch app carries the same Hanken Grotesk file as
`wearos/src/main/res/font/hanken_grotesk.ttf`.
The licence texts are in `licenses/Archivo-OFL.txt` and `licenses/HankenGrotesk-OFL.txt`. The fonts stay under the OFL; they are
not sold on their own, and the combined program, Cosmotune, is distributed under the GPLv3.

## Instrument Serif

The title art's italic serif voice (for acoustic, jazz and classical albums) is set in **Instrument Serif Italic** (copyright 2022
The Instrument Serif Project Authors, https://github.com/Instrument/instrument-serif), under the SIL Open Font License, version
1.1, bundled unmodified, exactly as published in the Google Fonts repository (https://github.com/google/fonts, `ofl/instrumentserif`).
It is `sharedUi/src/commonMain/composeResources/font/instrument_serif_italic.ttf`; the licence text is in
`licenses/InstrumentSerif-OFL.txt`. Like Archivo and Hanken Grotesk, it stays under the OFL and is not sold on its own.

## Revamped interface: Prism, YTXTube and Lokal

The revamped interface (2026) adapts ideas from three other open-source players. No code was copied verbatim; where a
technique was followed closely, the file's comment names its source.

- **Prism** (GPLv3, the same licence as Cosmotune): the mini player docked inside the navigation bar's surface, with the played
  share tinting the card and swipe gestures (`sharedUi/.../ui/shell/CosmoBottomChrome.kt`), and the artwork backdrop held to a
  luminance its text keeps 4.5:1 on (`sharedUi/.../ui/theme/AmbientBackground.kt`, `readableBehind`), and the order of the signed
  player clients with its notes on which of them broke (`shared/.../video/signed/SignedPlayerClient.kt`).
- **YTXTube** (GPLv3): the glass dock with one sliding selection pill and its capability fallback (no blur on weak devices,
  short fades under reduced motion), the full-width video cards and the watch page's single row of pill actions. Its
  `PlayerFallback`, `CommentFeed` and `CommentPosting` are what the signed player clients and the comment shapes were checked against
  (`shared/.../video/signed`, `shared/.../video/account/InnerTubeComments.kt`).
- **Lokal** (MIT): the quality tiers, their colours and
  the full-resolution labels ("FLAC · 24/96", no bit depth for lossy streams, "Atmos available" kept apart from verified
  playback) in `sharedUi/.../ui/nowplaying/QualityBadge.kt`, and the signal path in the audio details sheet. Lokal's
  copyright and MIT permission notice are kept in `licenses/Lokal-LICENSE.txt`.

The revamped Manga and Read modes (`manga/.../manga/ui`, `manga/.../reading/ui`) follow the layouts of these readers, with
no code, assets or copy taken from them:

- **Mihon** (Apache-2.0): the 2:3 library grid with its unread badge, Updates grouped by day, the reader's tap zones and its
  top and bottom chrome with the page slider.
- **Kotatsu** and **Tsuki** (GPLv3): the series header (cover beside the title, status and source, one Continue button), the
  filter chips and the reading-mode sheet, and the tablet layout with the tabs on a rail.
- Manga features modelled on **Mihon** and **Komikku** (Apache-2.0) and **Kotatsu** (GPLv3), with Cosmotune's own code:
  reading Mihon/Tachiyomi backups (`MihonBackup.kt` uses the field numbers of Mihon's backup models), moving a series to
  another source (Mihon's migration, Kotatsu's alternatives), reading-list tracking (MangaUpdates, Komga read marks), the
  download queue and its automatic rules, the reader's crop borders, two-page spreads, colour filters and tap-zone layouts,
  library filters and incognito, Komikku's Feed and suggestions, and Kotatsu's Explore top lists.
- **Suwayomi-Server** (MPL-2.0): Cosmotune talks to a listener's own server through its public GraphQL API (`SuwayomiSource.kt`);
  no Suwayomi code is included.
- **Librum** (GPLv3), **Kavita** (GPLv3) and **Booklore** (AGPL-3.0): the book library grid, the book page with its actions
  under the header, the typography settings and the Home shelves (continue reading, recently added, discover).

## Mochy Music

Several smaller features are ported from or follow **Mochy Music** by realidkroo and its contributors
(https://github.com/realidkroo/Mochy-Music, GPL-3.0, the same licence as Cosmotune), at revision
`8dd8f3b0` (6 November 2026). Mochy's files carry no copyright header of their own; each ported Cosmotune file names
its Mochy source in its comment, and the list below is kept up to date with `UPSTREAM.md`:

- The YouTube caption track as the last lyrics source: the track choice and the timed-text parsing of Mochy's
  `YouTubeCaptionsLyricsProvider.kt` and `providers/innertube/Captions.kt`
  (`shared/.../music/data/lyrics/YouTubeCaptionLyrics.kt`).
- The listener's proxy and offline mode, after Mochy's `utils/AppProxy.kt` and `utils/OfflineMode.kt`
  (`shared/.../music/data/NetworkPolicy.kt`, `shared/.../settings/ExtrasSettings.kt`).
- "About this album" from Wikipedia, after Mochy's `utils/Wikipedia.kt` (`shared/.../music/data/about/WikipediaAbout.kt`).
  The summaries are Wikipedia's text under CC BY-SA 4.0, read over the network and credited where they are shown.
- Lyrics auto offset: Mochy's `lyrics/VocalActivity.kt`, `lyrics/LyricsAligner.kt` and `lyrics/Fft.kt`, ported with
  their algorithm unchanged (float input instead of 16-bit, Cosmotune's lyric lines instead of Mochy's), and the thresholds of
  its `lyrics/LyricsAutoSync.kt` (`shared/.../lyrics/autosync/`). Those files' headers name their source.
- Spatial audio: the bs2b crossfeed and Brown and Duda's spherical-head renderer of Mochy's `eq/audio/SpatialAudioProcessor.kt`
  (virtual speakers, binaural surround, mono), in `shared/.../audio/SpatialDsp.kt`, which names its source. bs2b is Boris
  Mikhaylov's Bauer stereophonic-to-binaural filter (https://bs2b.sourceforge.net/); only its published coefficients are used.
- Song recognition: Mochy's `recognition/ShazamSignatureGenerator.kt` (ported, `shared/.../music/data/recognition/`) and the
  request and answer of its `providers/shazamkit/.../Shazam.kt`. The signature format is Shazam's, as worked out by the
  SongRec project (https://github.com/marin-m/SongRec, GPL-3.0). It is sent to Shazam's unofficial endpoint, only when the
  listener has turned the feature on; Cosmotune is not affiliated with Shazam or Apple.
- Apple Music and Deezer playlist links: the page and API readers of Mochy's `importer/LinkImporter.kt`
  (`shared/.../music/data/spotify/PlaylistLinkImport.kt`); the matching is Cosmotune's own `TrackMatcher`.
- DLNA / UPnP casting: the SSDP search and description reading of Mochy's `foss/cast/CastDiscovery.kt` and its
  `foss/cast/DlnaRenderer.kt` (SOAP control, polling, DIDL-Lite), ported to plain JVM code in
  `shared/.../music/data/cast/dlna/`; the media relay that serves the song to the renderer is Cosmotune's own.

Mochy's lyrics video export, its USB DAC driver and its player styles were studied but not copied: the lyrics video
(`shared/.../lyrics/video/`, the phone's `LyricsVideoExport.kt`, the desktop's `DesktopLyricsVideo.kt`) is Cosmotune's own,
and what a userspace USB DAC output would need is written down in `docs/PENDING_WORK.md`.

## Video mode

Video mode, the second mode of the profile drawer, reads a video site's public pages without an account and plays what it
finds. It uses the libraries and the data below.

### Flupke and Kwik

The desktop app asks YouTube for videos over HTTP/3 with Flupke 0.9.6 (https://github.com/ptrd/flupke, `tech.kwik:flupke`), which runs on
Kwik 0.12.3, Agent15 4.0 and QPACK 2.1, all by Peter Doornbosch, LGPL-3.0, unmodified. They bring HKDF by Patrick Favre-Bulle
(`at.favre.lib:hkdf` 2.0.0, Apache-2.0) and SipHash by Isaac Whitfield (`com.io7m.repackage.io.whitfin` 2.0.1, MIT).

### NewPipeExtractor

Video mode finds videos, channels, playlists, comments and streams with NewPipeExtractor
(https://github.com/TeamNewPipe/NewPipeExtractor), version v0.27.2, by the NewPipe team and its contributors. Music already used
it to find a song's stream; there is one copy of it in the app, and both modes use it. It is licensed GPL-3.0-or-later: the licence
file is the GNU General Public License, version 3, and the source headers allow version 3 or any later version. It is combined into
Cosmotune, which is distributed under the GPLv3. Its source is at the address above, at the tag v0.27.2.

### libmpv

The desktop app plays video with libmpv (https://mpv.io/). Cosmotune does not build it: it takes it, unchanged, from the runtime
packages of the mediamp project (`org.openani.mediamp:mediamp-mpv-runtime-<platform>`, version 0.5.1,
https://github.com/open-ani/mediamp, Apache-2.0) on Maven Central. In those packages libmpv is LGPL-2.1-or-later on Windows and
macOS and GPL-3.0 on Linux. They also carry the libraries libmpv is built from (FFmpeg, libass, libplacebo, FreeType, HarfBuzz,
OpenSSL and others), each under its own licence. The first time a video is played on the desktop the app copies the libraries into
its cache folder (`<cache>/cosmotune/mpv/<version>/`) and loads libmpv from there as a separate shared library; it is not linked
into the app's own code. The GPLv3 of Cosmotune allows combining with LGPL-2.1-or-later and GPL-3.0 code.

### SponsorBlock, DeArrow and Return YouTube Dislike

Uses SponsorBlock data from https://sponsor.ajay.app/ under CC BY-NC-SA 4.0 (https://creativecommons.org/licenses/by-nc-sa/4.0/).
The segments are the work of SponsorBlock's contributors; Video mode asks for them with the first four characters of a hash of the
video id, and skips, mutes or marks what they describe. SponsorBlock is by Ajay Ramachandran.

Uses DeArrow data from https://sponsor.ajay.app/ under CC BY-NC-SA 4.0 (https://creativecommons.org/licenses/by-nc-sa/4.0/). The
titles and thumbnails (the thumbnails come from https://dearrow-thumb.ajay.app/) are the work of DeArrow's contributors. DeArrow is
by Ajay Ramachandran; its site is https://dearrow.ajay.app/.

Dislike counts come from Return YouTube Dislike (https://returnyoutubedislike.com/): archived counts and an estimate made from the
votes of its users, read from its public API (https://returnyoutubedislikeapi.com/) within the limits it states.

CC BY-NC-SA 4.0 lets the data be shared with credit, for non-commercial use, under the same licence. Cosmotune is free and shows
no ads. The data is not code and is not combined into the program: it is read over the network and shown. Video settings credit the
three services, and each of them can be switched off there; Video mode works without them.

### Test files

Video mode's importer tests read the files in `shared/src/jvmTest/resources/video/importers/`, which were written for Cosmotune.
One optional test, `ThirdPartyFixturesTest`, also reads the files that NewPipe and NewPipeExtractor keep for their own tests
(GPL-3.0, by the NewPipe team and its contributors); those files are not part of this repository. A copy placed in
`shared/src/jvmTest/resources/video/importers/` stays under GPL-3.0, with its authors' notices, as Cosmotune is.

## Manga source parsers

Manga mode uses the GPL-3.0 Kotatsu parser fork at
https://github.com/Kotatsu-Redo/kotatsu-parsers-redo/tree/895f1329fc,
published as `com.github.Kotatsu-Redo:kotatsu-parsers-redo:895f1329fc`. Copyright belongs to its upstream
authors and contributors. The parser architecture was reviewed through the GPL-3.0 Tsuki project at
https://github.com/TsukiAndroid/Tsuki/tree/89b8d9cf6bb53303f340505f46c2ad2c1c8ac5b7.
Cosmotune's shared adapter, stores and reader are implemented in this repository's `manga/` module.
The Android source API also incorporates Mihon source-api at revision
`d001e6f210e6a077a30dd9a1392573a3225bba2f`, under Apache-2.0. Its original
licence is preserved in `manga/third-party/LICENSE.mihon`; source hashes and changes are recorded
in `MIHON_SOURCE_API.json`. Tsuki-derived compatibility files retain their GPL-3.0 provenance.
Source websites and their comics retain their own rights and availability; no comics are bundled.

On Android the Mihon bridge also needs the runtime libraries that Mihon extensions are built against:
Injekt (`uy.kohesive.injekt:injekt-core:1.16.1`, https://github.com/kohesive/injekt, MIT, by Jayson Minard),
RxJava (`io.reactivex:rxjava:1.3.8`, https://github.com/ReactiveX/RxJava, Apache-2.0) and RxAndroid
(`io.reactivex:rxandroid:1.2.1`, https://github.com/ReactiveX/RxAndroid, Apache-2.0), and xmlutil
(`io.github.pdvrieze.xmlutil:core-android` and `serialization`, version 1.0.2, https://github.com/pdvrieze/xmlutil,
Apache-2.0, by Paul de Vrieze). MIT and Apache-2.0 code may be combined into a GPLv3 work.

## JSON-java and AndroidSVG

On the desktop, the artist page lookups (Apple Music artwork and artist signatures) and the Manga parsers read JSON with
JSON-java (`org.json:json:20240303`, https://github.com/stleary/JSON-java), whose POM names its licence as Public Domain.
It is bundled unmodified; the Android and TV builds use the platform's own `org.json` instead.

Artist signatures in SVG are drawn with Coil's SVG module (`io.coil-kt.coil3:coil-svg:3.0.4`, Apache-2.0), which on Android
uses AndroidSVG (`com.caverock:androidsvg-aar:1.4`, https://github.com/BigBadaboom/androidsvg, by Paul LeBeau); its POM
names the Apache License, version 2.0.

## Watch installer

The phone and TV apps install and update the Wear OS app over the watch's wireless debugging with libadb-android
(`com.github.MuntashirAkon:libadb-android:3.1.1`, https://github.com/MuntashirAkon/libadb-android, by Muntashir
Al-Islam). Its POM names no licence; its README states that it is dual licensed under GPL-3.0-or-later or Apache-2.0, and
Cosmotune uses it under either, both being compatible with the GPLv3. It brings spake2-android
(`com.github.MuntashirAkon.spake2-java:spake2-android:2.2.1`, https://github.com/MuntashirAkon/spake2-java), whose POM
names the GNU Lesser General Public License, version 3.0, for the pairing code exchange. The apps also bundle Conscrypt
(`org.conscrypt:conscrypt-android:2.5.3`, https://github.com/google/conscrypt, Apache-2.0), which libadb-android uses for the
TLS of its pairing and connection, and Bouncy Castle (`org.bouncycastle:bcpkix-jdk18on:1.85` with its `bcprov` and `bcutil` modules,
https://www.bouncycastle.org, under the Bouncy Castle Licence, an MIT-style licence), with which the phone makes the
certificate it pairs with. The `bcprov-jdk15to18` that libadb-android asks for is left out, so that only one copy of Bouncy
Castle is bundled. LGPL-3.0, Apache-2.0 and MIT-style code may be combined into a GPLv3 work.

## Provider package compatibility

The provider runtime adapts the guest-only compatibility factory from Lokal at revision
`3199796ef90743a5abbac6ffc96495beec855a4e`, copyright (c) 2026 sipbuu, under MIT.
The licence and original source hash are preserved in `providers/third-party/`.
Cosmotune implements its own Kotlin host and platform script-engine bindings. Provider packages
remain separate software with their own licences, authentication and availability requirements.

Android extension networking also uses the Apache-2.0 OkHttp Brotli/Zstandard modules at 5.3.2,
Google's MIT-licensed Java Brotli decoder, and Apache-2.0 Square zstd-kmp 0.4.0 (with its Zstandard native decoder).
Their upstream projects are https://github.com/square/okhttp, https://github.com/google/brotli,
https://github.com/square/zstd-kmp and https://github.com/facebook/zstd.
The Zstandard source provides the BSD-3-Clause licence option. No external manga extension APK is redistributed.

## Optional browser Automix

The separate browser companion ports AutoMix by David Finnegan (AGPL-3.0-only), via
https://github.com/kushagrasinghx/BitChord/tree/04a4a83889bb8fa5bd6ee6f6097f0c6608671d68/web/app/src/playback/automix.
Original copyright lines, AGPL text and notices are retained under `licenses/automix-web/` and in the subsystem.
The AGPL engine is combined with the GPLv3 application under AGPLv3 section 13; the Settings explanation links
Cosmotune's complete modified engine source. Source delivery must retain that link and the corresponding source.
The optional Beat This! and Open-Unmix UMXHQ weights are MIT licensed; exact hashes, delivery sizes and
licence texts are recorded in `licenses/automix-web/models.json`. UMXHQ is used, not UMXL.
The browser also uses essentia.js 0.1.3 (AGPL-3.0), idb 8.0.4 (ISC), onnxruntime-web 1.30.0 (MIT), and
signalsmith-stretch 1.3.2 (MIT), retaining the packages' notices. This feature adds no browser engine or analysis
weights to the native installers. See `web/docs/automix.md` for storage and validation limits.

## Live directories and programme data

- TV, radio and webcam directory data from [Famelack](https://famelack.com/) and [famelack-data](https://github.com/famelack/famelack-data), copyright 2026 Famelack LLC. The [MIT licence](shared/src/jvmSharedMain/resources/famelack/LICENSE.txt) and revision of the bundled category index ship with the app. The licence covers the directory data. Rights to individual broadcasts and logos remain with their owners.
- Regional programme listings from [EPG.pw](https://epg.pw/xmltv.html) are requested at runtime for supported countries. Listings can be incomplete or delayed.

## Podio map and station page data

- Satellite imagery on the radio map: NASA Global Imagery Browse Services (GIBS), Blue Marble. NASA imagery is public domain; the service needs no account.
- Weather and local time on a station page: Open-Meteo.com, licensed CC BY 4.0.
- "Known around here": article titles, opening sentences and pictures from Wikipedia and Wikimedia Commons, text licensed CC BY-SA 4.0; each card opens the article, which names its authors.
- Stations: Radio Browser (community directory). A few stations that publish their own stream address are bundled in `shared/src/jvmSharedMain/resources/podio/extra-stations.json`, each taken from the station's own website.


## November 2026 upstream integration

Reviewed revisions and attribution are recorded in `docs/UPSTREAM_SNAPSHOT_2026-11-16.json` and the associated implementation records. LastWave Native, AETHER, Lokal, Kotatsu-Redo and the podcast reference projects supplied reviewed behavior and compatible integration work under their recorded licenses. The Manga runtime dependency is Kotatsu-Redo `8e4b04f3df0c49ac7bc3fea8202c9c7e81a4e626`; signed parser publications include its source revision and license. Existing notices and dependency licenses remain applicable.

Playback recovery (`shared/.../playback/recovery/`) follows reviewed behavior from two GPL-3.0 projects, written again for Cosmotune rather than copied: Metrolist (waiting out a lost network on a 1 s to 10 s backoff for up to two minutes; the 12-second progress watchdog) and LastWave Native `c3594b90a6` (stopping at the end of the queue when the last song fails; a new shuffle order for every repeat-all round).

Equaliser preset import and export (`shared/.../music/playback/EqPresetText.kt`) and typed-in band values follow the idea and the AutoEQ text format of LastWave Native `1398814bc7` (GPL-3.0), written again for Cosmotune's seven fixed bands rather than copied. Chapter times read from podcast show notes (`TimestampLines.kt`) follow the idea in gpodder `65a5fd6055` (GPL-3.0), and one-line transcript cues follow anypod `643ed036cf` (MIT); both are independent code. Podcasting 2.0 transcript and chapter formats, Podlove Simple Chapters and ID3 CHAP frames are implemented from their public specifications.

Euthopiar has no repository license at the reviewed revision: Cosmotune's Watch batch, layout and add-on behavior is independently implemented, without importing its source. The macOS MediaPlayer bridge is also original; unlicensed LastWave Desktop bridge source was not copied. AETHER Constellations and ContinuousLine modes are excluded by product choice.

## Read document engines and catalogues

Desktop PDF pages use Apache PDFBox 3.0.7 (including FontBox and pdfbox-io), licensed under Apache-2.0: https://pdfbox.apache.org/ . Its unmodified dependency jars retain upstream META-INF licence/notices. Android PDF rendering uses the operating system PdfRenderer API. Desktop EPUB rendering uses the existing OpenJFX 21.0.10 WebKit runtime with javafx-swing; Android uses the system WebView. OpenJFX is distributed under GPLv2 with the Classpath Exception: https://openjfx.io/ . EPUB markup is parsed with the existing Jsoup dependency (MIT).

Book discovery identifies Open Library as its metadata/trending provider and the official Project Gutenberg OPDS catalogue as its public-domain transport: https://openlibrary.org/developers/api and https://www.gutenberg.org/ebooks/offline_catalogs.html . User-configured OPDS servers and individual publications retain their own access conditions and rights. No book catalogue or commercial book content is bundled in the app. Paperback's public toolchain was reviewed for compatibility; its source/runtime is not incorporated.

Book formats Read converts on import (`manga/.../reading/data/ReadingConvert*.kt`, `ReadingMobi.kt`) are read from their public descriptions (MobileRead wiki for MOBI/PalmDOC and KF8, the FictionBook 2 schema, Office Open XML, the RTF 1.9 specification, RFC 2557 for saved web pages). The HUFF/CDIC decompressor follows calibre's `ebooks/mobi/huffcdic.py` (Kovid Goyal, GPL-3.0), written again in Kotlin. StarDict dictionaries are read from the StarDict file-format description. Look-ups use Wiktionary and Wikipedia (text CC BY-SA 4.0, credited in the sheet) and the MyMemory translation API (keyless free tier).

CHM help books are unpacked with the CHM reader of Apache Tika 3.3.1 (`org.apache.tika.parser.microsoft.chm`, with Tika's two exception classes), licensed under Apache-2.0: https://tika.apache.org/ . Only those classes are taken from the released jars (unchanged) and packed by the build with Tika's licence and notice files; the rest of Tika is not included. It uses Apache Commons IO (Apache-2.0) and the SLF4J API (MIT). The CHM file in the tests, `manga/src/jvmTest/resources/chm/testChm.chm`, is Apache Tika's test document `testChm.chm` (from `tika-parsers/.../test-documents`, Copyright The Apache Software Foundation, Apache-2.0), kept unchanged.

Read's Listen shelf talks to the listener's own Audiobookshelf server through its public REST API (https://api.audiobookshelf.org/), written for Cosmotune; Audiobookshelf (GPL-3.0) code is not included. LibriVox recordings (public domain, https://librivox.org/) are listed and streamed from the Internet Archive's public search and download addresses. Audiobook chapters and tags are read from the MP4 (Nero chpl and QuickTime chapter track) and ID3v2/Xing layouts as publicly described.

Read's Nearby sends and receives books with the LocalSend protocol v2 (https://github.com/localsend/protocol, MIT), so it finds Cosmotune on other devices and the LocalSend apps; the code is written for Cosmotune and no LocalSend code is included.

Read's calibre connection speaks calibre's wireless device (smart device app) protocol as calibre documents and implements it; calibre (GPL-3.0, https://calibre-ebook.com/) code is not included.

Recorded narration in EPUB books (listening along) is read from the W3C EPUB 3 Media Overlays specification; matching a book's chapters to an audiobook's is Cosmotune's own.

Read's Hardcover sync uses Hardcover's public GraphQL API (https://docs.hardcover.app/api/getting-started/) with the reader's own API key; no Hardcover code is included.

## BitChord 1.10 (November 2026)

These are adapted from BitChord 1.10 by kushagrasinghx and its contributors (GPL-3.0), tag commit `7448b92e03`, written against
Cosmotune's own code and look: the Best part curve reading (`shared/.../data/bestpart/BestPart.kt`, from `66ba6a0e9f`), the song
credits reader (`shared/.../data/credits/SongCredits.kt`, from `5d3597f6c1`), the Radio grouping of "Mixed for you"
(`shared/.../data/radio/MixGroups.kt`, from `e7d10c0e3b`), the sleep timer's fade curve (`SleepFade.kt`, from `d4817fccce`),
Find a playlist (`sharedUi/.../ui/sheets/PlaylistFind.kt`, from `1b637f66f4`), accent folding in the track matcher (`c61fa96c05`,
`7f15a6fec6`), appended playlist pages (`888dd735a7`), the notification's reserved Back and Next slots (`4a22733653`), the Quick
Settings tile (`9ffffa6261`), YouTube Premium's Opus ask (`a2d886e693`), remote-speaker listening in Replay (`ffe87cbd38`) and the
imported-playlist edits (`fee962bf28`). Their tests are adapted the same way.

## Music ideas from other players (November 2026)

These follow ideas seen in other players and are written for Cosmotune without taking their code: playlist folders in Library
(`PlaylistFolders.kt`, the idea from OuterTune, GPL-3.0); reading MusicBrainz and AcoustID ids from a song file's tags (`TrackIdentifiers.kt`,
OuterTune) and the MusicBrainz part of Song info (`RecordingFacts.kt`, the idea from Kreate, GPL-3.0); the lyrics home-screen widget
(`LyricWidget.kt`, the idea from Gramophone, GPL-3.0); ratings, moods and tags with their own pages (`SongTags.kt`, the idea from Namida, whose
code may not be used); Now playing for other apps, a webhook and the music broadcasts (`NowPlayingOut.kt`, the idea from Namida) and
the now-playing file for OBS (th-ch YouTube Music, MIT); DNS over HTTPS (`PrivateDns.kt`, the idea from RiMusic and Kreate, GPL-3.0); from Kreate
as well, the history by days, weeks or months with source chips, Replay's weekday chart and time per source (`ListeningActivity.kt`),
and the sleep timer button on the notification (`SleepButtonCycle.kt`); sharing a local song's file itself (`LocalFileShare.kt`, Kreate);
AIFF on the phone (`AiffExtractor.kt`, written from Apple's AIFF and AIFF-C specifications) and AIFF and DSD in the desktop library
(the idea from LastWave, GPL-3.0); each album and playlist page keeping its own order (`ListOrders.kt`, the idea from AETHER, GPL-3.0).
Share links from the listener's own Subsonic server use the OpenSubsonic `createShare` call (the idea from Kreate, GPL-3.0); the fidelity
score, stream stops and output clock in Audio details (`PlaybackHealth.kt`) follow LastWave's output screen (GPL-3.0); moving a music
video's picture against the sound (`VideoTimings.kt`) and the kept download history with its finished notice (`DownloadHistory.kt`) follow
Lokal (MIT); the WebDAV copy of automatic backups (`WebDavBackup.kt`) and Restore lost likes (`LostLikes.kt`) follow Mochy (GPL-3.0); the
shortcuts in any app (`GlobalShortcuts.kt`), the remote's live WebSocket (`LanRemoteLive.kt`), skipping the parts of music videos that are
not the song with SponsorBlock's data (`MusicSkips.kt`), the volume steps and the song notices follow th-ch's YouTube Music (MIT). All are
written for Cosmotune without taking their code.

## From the 30 November round (Android TV, manga reader, playlist sync)

The Android TV home screen row for Continue watching follows NuvioTV and Plezy (GPL-3.0; the idea only), `tv/.../data/watchnext/`. The manga reader's see-through controls follow Tsuki (GPL-3.0) and loading the opened page before its neighbours follows Mihon (Apache-2.0), `MangaReaderLoading.kt` and `MangaRepository.expedite`. Keeping a playlist in sync with YouTube Music both ways by video id (`shared/.../data/ytsync/`) follows AETHER 3.1 (GPL-3.0). All are written for Cosmotune without taking their code.

The [8 December ports](docs/UPSTREAM_REVIEW_2026-12-08.md) adapt behaviors from BitChord and LastWave Native (GPL-3.0), Mihon (Apache-2.0), and AntennaPod (GPL-3.0). Device-sync indexing follows ideas from Lokal Desktop (MIT) and Lokal Mobile (GPL-3.0). Watch's resolution handling was independently implemented from the behavior described in Euthopiar's release notes.

Removing wrong lyrics (`LyricsBlocks`), the Radio builder (`RadioBuilder`, `MakeRadioPage`) and the setting that stops scrolling titles follow reviewed behavior from SimpMusic 2.7.0 (GPL-3.0), and the line being sung in the desktop mini player from Metrolist (GPL-3.0); all are written again for Cosmotune rather than copied. Home's Deep Cuts, Year Mix and Quick Play (`HomeMixes`) take their idea from Mornye (LGPL-3.0, Flutter and Rust); no code is shared.

## From the 14 December round

YouTube playback uses the Metrolist team's innertubex library (`com.github.MetrolistGroup.innertubex`, version 0.14.0, https://github.com/MetrolistGroup/innertubex, GPL-3.0), unmodified. The checks on where a Spotify page may lead, on which apps may control playback (`ControllerAccess.kt`) and on where a WebDAV sign-in may be sent, and the way long songs are read for Automix (`PiecewiseResampler.kt`), are adapted from BitChord (GPL-3.0). Remembering what Up next has already offered (`AutoplayMemory.kt`) takes its idea from Metrolist and LastWave Native (both GPL-3.0); it is written for Cosmotune without taking their code.
