# Cosmotune upstream and product references

Use this index when checking what changed upstream. Start with the [last revision snapshot](UPSTREAM_SNAPSHOT_2026-12-17.json) and the [review of those revisions](UPSTREAM_REVIEW_2026-12-17.md). Preserve earlier snapshots. Record a new baseline when reviewing a repository for the first time. [UPSTREAM.md](../UPSTREAM.md) records the merge point for the original project.

## 1.0.57 design and updates

The [six-mode design survey](UPSTREAM_DESIGN_2026-12-21.md) informed the native screens. Music keeps its orbital artwork. Watch uses the actual stream list for counts. Podio, Read and Manga use saved progress or available catalogue entries. The mockup's sample titles and viewing positions stay outside the app.

The [December 22 post](https://x.com/cyplux_lukas/status/2135079744911904921) covers [K007-K’s BitChord for iOS 1.7.0](https://github.com/K007-K/BitChord/releases/tag/v1.7.0). Its [update service](https://github.com/K007-K/BitChord/blob/v1.7.0/App/BitChord/Services/AppUpdateService.swift) and [updater screen](https://github.com/K007-K/BitChord/blob/v1.7.0/App/BitChord/Features/Settings/UpdaterScreen.swift) use the latest release, show a summary and verify a downloaded IPA. The [Android project](https://github.com/kushagrasinghx/BitChord/releases/tag/v1.11.1) has a separate release sequence.

Cosmotune 1.0.57 adds an explicit check alongside scheduled checks. A network error offers a retry. Existing Android and desktop installers keep their confirmation and verification steps. LG shows IPK guidance.

For later comparison, test the iOS switch that saves effect settings before playing at normal speed, its independent AAC download choice, scheduled Drive backups and playlist downloads, and how transitions reset audio filters. Cosmotune already offers HTTP and SOCKS proxy settings and scheduled folder backups. The iOS appearance options are useful references for contrast. This release retains Orbit.

## New references for 1.0.56

The [design review and revision table](UPSTREAM_DESIGN_2026-12-21.md) compare 38 repositories and record the six-mode prototype and the separate native trial.

Read the [Exhale, Lume TV and Joi Tunes comparison](UPSTREAM_REVIEW_2026-12-21.md) for the platform differences and proposed checks.

| Reference | What to revisit | Cosmotune decision |
| --- | --- | --- |
| [Exhale](https://github.com/ozyern/exhale) · [1.0.703](https://github.com/ozyern/exhale/releases/tag/v1.0.703) · [reviewed revision](https://github.com/ozyern/exhale/commit/c4f2fa8e096aecb06402b4a6721481fe9ed9b787) | Built-in desktop sources, Android catalogue matching, extension priority and stall recovery. | Keep recording and decoder checks. Consider open catalogues and more detailed reasons for staying on the current stream. |
| [Lume TV Player](https://lume-tv-be0.pages.dev/#como-instalar) | Device-specific setup, audio-language ranking, subtitles, guide and connection tests. | Prioritise the real audio track language, clarify APK choices and protect accessibility captions. |
| [Joi Tunes](https://apps.apple.com/us/app/joi-tunes-music-library/id6740175148) · [Chris Yates's examples](https://x.com/chrisyatesdev/status/2134516516464824399) | Album-specific palettes, full artwork and custom artist banners. | Try a cover-derived background and latest release card within our existing pages. |
| [Lumora for music](https://github.com/OTAKUWeBer/lumora) · [2.1.3](https://github.com/OTAKUWeBer/lumora/releases/tag/v2.1.3) | [Play request handling](https://github.com/OTAKUWeBer/lumora/commit/b3a1a55f7d14979c8979d00ed583ef1a453c0a2b) when the queue changes while a song loads. | Android now checks the player, recording and recovery attempt before applying a delayed retry. Test switching A → B → A as well as changing the provider of A. |
| [OMG+](https://omgp.netlify.app/) · [creator's three screenshots](https://x.com/omgplusapp/status/2134664241491702201) | [Home](https://pbs.twimg.com/media/HZ_ZzPQXAAAgAES.jpg?name=orig) gives one film the primary action. [Sources](https://pbs.twimg.com/media/HZ_ZzlCXAAACDPg.jpg?name=orig) groups 12 streams by quality. [Playback](https://pbs.twimg.com/media/HZ_Zz-FWYAAsB-O.jpg?name=orig) leaves the picture and captions clear. | Music video choices now show duration once and put the timing warning first. Next, add counts to Watch's existing quality menu, keep Continue Watching near the top and remove the duplicate episode heading in wide playback. |
| [HearHear: Concert Diary](https://apps.apple.com/in/app/hearhear-concert-diary/id6795585507) · Encore Concerts | [Stats](https://is1-ssl.mzstatic.com/image/thumb/PurpleSource221/v4/14/c8/c2/14c8c2a1-3cb2-241c-3698-871b9aa12c4f/01-build-your-life-in-concerts.jpg/320x480bb.jpg) aligns yearly and lifetime totals. [iPad Explore](https://is1-ssl.mzstatic.com/image/thumb/PurpleSource211/v4/54/67/b3/5467b3ab-c5ce-fb17-6204-ae1646306a01/02-picks-from-people-who-cover-your-city.jpeg/360x480bb.jpg) gives search a full row above poster shelves. | Try comparison columns in Replay, dated rows in History and a selected-day list beside the calendar on wide screens. Keep Cosmotune's typography, colour and focus treatment. |
| [HearHere: Podcast Player](https://apps.apple.com/in/app/hearhere-podcast-player/id6757205275) | The earlier spelling belongs to a separate podcast app. | Review Podio's discovery, saved episodes and queue controls separately. |

The design observations above come from public listings and screenshots. They establish layout only. Check real playback, touch targets, keyboard, remote focus, screen readers and large text in Cosmotune before adopting a change.

## Source repositories

| Area | Repositories to check |
| --- | --- |
| Music players | [BitChord](https://github.com/kushagrasinghx/BitChord) · [BitChord PC](https://github.com/TeamBitChord/BitChord-PC) · [LastWave Desktop](https://github.com/Clash-Projects/LastWave-Desktop) · [LastWave Native](https://github.com/Clash-Projects/LastWave-Native) · [Laya](https://github.com/impin2rex/Laya) · [AETHER](https://github.com/GHOSTxASR/AETHER) |
| Provider hosts | [Lokal Desktop](https://github.com/lokal-music/desktop) · [Lokal Mobile](https://github.com/lokal-music/mobile) · [Mornye](https://github.com/mornyeapp/Mornye) · [Mornye Extension](https://github.com/mornyeapp/Mornye-Extension) |
| Music discovery and metadata | [Dotify](https://github.com/AsHfIEXE/Dotify) · [audimo](https://github.com/audaro/audimo) · [Mochy Music](https://github.com/realidkroo/Mochy-Music) · [votify](https://github.com/glomatico/votify) |
| Video and visuals | [OpenCanvas](https://github.com/Vijay-Janarthanan/OpenCanvas) · [NewPipe](https://github.com/TeamNewPipe/NewPipe) · [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) · [LibreTube](https://github.com/libre-tube/LibreTube) |
| Watch | [Euthopiar](https://github.com/TheARCreactorGUY/Euthopiar) (also called Euthopiar-) · [Stremio](https://github.com/Stremio) · [Nuvio TV](https://github.com/NuvioMedia/NuvioTV) · [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile) |
| Other apps called Lumora | [Lumora IPTV](https://github.com/LumoraPlayer/Lumora) · [Lumora desktop](https://github.com/Shehaniroshana/Lumora) |
| Books and manga | [Tsuki](https://github.com/TsukiAndroid/Tsuki) · [Mihon](https://github.com/mihonapp/mihon) · [Kotatsu parsers](https://github.com/Kotatsu-Redo/kotatsu-parsers-redo) · [Paperback tools](https://github.com/Paperback-iOS/paperback-toolchain) · [IReader sources](https://ireaderorg.netlify.app/sources) |
| Podcasts | [AntennaPod](https://github.com/AntennaPod/AntennaPod) · [gPodder](https://github.com/gpodder/gpodder) · [Podgrab](https://github.com/akhilrex/podgrab) · [anypod](https://github.com/thurstonsand/anypod) · [spotifeed](https://github.com/timdorr/spotifeed) · [podpull](https://github.com/xiaoleiy/podpull) · [p-fm-bot](https://github.com/Doctorstra/p-fm-bot) |

## Services and comparisons

- Check [Famelack](https://famelack.com/) for TV, radio and webcam discovery, [Radio Garden](https://radio.garden/) for browsing by location, [Plex](https://www.plex.tv/) for its official player and [FrameXTV](https://framextv.pro/) for catalogue layout.
- Compare playback, metadata and account recovery across Spotify Web, YouTube Music, JioSaavn, Amazon Music, Apple Music, Tidal, Deezer and Qobuz. Track package version, catalogue match, stream availability and actual decoding separately. Keep configured add-on URLs, cookies and verification links out of the repository. Soundfean, CNCVerse and Torrentio are add-on references.
- Cross-check ONION and Yambda against the [recommendation research](LOCAL_RECOMMENDATIONS_RESEARCH.md) when refreshing the local model.

Use the relevant project's licence and import ledger for any code reuse. A listing here is a review lead. Only a recorded import or an implementation with tests should be counted as shipped.
