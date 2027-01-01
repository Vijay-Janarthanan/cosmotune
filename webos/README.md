# Cosmotune for LG webOS TV

A packaged LG TV app with the Orbit TV layout, Cosmotune launcher art, Archivo and Hanken Grotesk. Target **webOS TV 22 and newer**. The oldest target uses [Chromium 87](https://webostv.developer.lge.com/develop/specifications/web-api-and-web-engine) and [Node 12.21](https://webostv.developer.lge.com/develop/guides/js-service-basics). The layout scales between 1280 × 720 and 1920 × 1080.

## What works

Use the left rail for **Music**, **Video**, **Watch**, **Podio**, **Read** and **Manga**. Home brings together live sessions, unfinished titles and videos. Use the arrows beside a featured title to browse the provider’s results. The title, artwork, progress and My list button follow the selection.

- **Home, Music and Video** offer public YouTube performances, videos and topic shelves. Music keeps the full YouTube video visible. Video keeps the featured thumbnail clear of titles and controls and falls back to a smaller image when high-resolution artwork is missing.
- **Search** accepts a query, YouTube watch or short link, or a video ID prefixed with `id:`. There is no account setup or external playback handoff. Some videos require verification, disallow embedding or are unavailable in a region. The app reports a failure and offers Retry and Back.
- **Watch** searches [Internet Archive](https://archive.org/developers/metadata-schema/index.html) film collections and Classic TV. Pick a series or enter its name, open an episode and choose Play. For multi-episode uploads, choose a specific MP4. Choose source counts the compatible files and shows resolution, codec and size when available. More sources opens installed Stremio catalogues.
- **Live TV** lists up to 72 public HTTPS HLS channels per category search from [iptv-org](https://github.com/iptv-org/iptv). Programme guide shows current and upcoming shows in the TV’s local time for India, the US, UK, Australia, Canada, France, Germany and Brazil. It matches up to 60 streaming channels per country by name to [epg.pw](https://epg.pw/xmltv.html) listings. Ambiguous or missing listings stay out of the guide. The regular channel directory remains available. Playback depends on the broadcaster and [LG's native HLS support](https://webostv.developer.lge.com/develop/specifications/streaming-protocol-drm).
- **Radio** searches [Radio Browser](https://www.radio-browser.info/) and plays HTTPS streams. Radio schedules offers [Sveriges Radio](https://api.sr.se/api/v2/channels?format=json) P1, P2 and P3, [NTS](https://www.nts.live/api/v2/live) 1 and 2, BBC World Service and BBC Radio 1 and 2. The player also checks the broadcaster's schedule for recognised BBC, NTS and SR directory streams, including regional P4 services. Missing listings never prevent listening.
- **Podcasts** uses the [Apple search and lookup API](https://performance-partners.apple.com/search-api) to find shows and publisher-provided HTTPS audio. Save a show, play an episode or add up to 40 episodes to the local queue. Play first moves an episode to the front. Next skips the current episode. Finished episodes leave the queue automatically.
- **Read** searches the [Project Gutenberg OPDS feed](https://www.gutenberg.org/ebooks/offline_catalogs.html). Choose an available UTF-8 plain text edition up to 5 MiB. **Manga** opens historical Japanese scans including Hokusai Manga from the [Internet Archive Japanese rare books collection](https://archive.org/details/japaneserarebooks). The TV remembers a text position or scan number for up to 32 books and volumes.
- **My list** keeps up to 120 saved items and 32 resumable videos or podcast episodes. Settings offers Dynamic artwork, Pure black and Midnight. Clear watch history also clears listening and reading positions on the TV. When local storage is unavailable, changes last for the session.

## Downloads and plugins

Go to **Settings → Plugins → Web novels** or **Read → Web novels** to add a compatible [iReader provider](https://ireaderorg.netlify.app/sources). Choose **Browse**, then **Chapters** and **Read**. The TV supports NovelFull, AllNovelFull, NovelHall, Chireads and WuxiaWorldSite. Each site controls which titles and chapters are publicly listed. Zoom, progress, My list and downloads use the TV's regular text reader. Removing a provider keeps downloaded chapters.

Open **My list → Downloads** or **Settings → Downloads** to play, read or remove completed downloads. Choose Download in the book reader or beside a podcast episode. Books retain their Gutenberg notices. For audio, supported publisher CDNs must allow the TV app to read the file with CORS. Episodes have a 96 MiB limit. The TV’s IndexedDB quota may be lower. Keep the app open during transfers. Only completed files are stored. Downloading YouTube, Archive video, live streams and manga scans is unsupported.

**Podcast queue → Schedule downloads** saves the episodes in the queue at the chosen TV time. Select **Once** or **Daily**, adjust the hours and minutes with OK, then choose **Save schedule**. The TV checks the current queue at each run and skips saved files. Closing the app, going offline or disabling Apple Podcasts defers the run until the app is open, connected and the provider is on. The schedule and its latest result appear in **Downloads** and **Podcast queue**. Choose **Cancel schedule** in the editor to stop future transfers and keep completed files.

**Episode download format** in **Settings** and **Downloads** controls both manual and scheduled downloads. **Original** saves the publisher's audio. **AAC only** accepts AAC verified inside an M4A file or in an ADTS stream and skips other formats. The TV keeps the published audio bytes and leaves playback preferences and previously saved files alone.

Open **Settings → Plugins** to switch providers on or off. Watch sources can install up to eight public Stremio manifests. Cinemeta and Public Domain Movies offer catalogues. You can also enter an HTTPS URL ending in `/manifest.json` at a public GitHub Pages site, Vercel, Render or Netlify app. Only unconfigured manifests on the supported hosts are accepted. Leave out credentials, parameters and private keys. The TV asks before contacting the provider.

The renderer reads JSON directly with CORS and credentials omitted. A provider sees its catalogue requests, search terms and titles you open. No third-party script, Android extension, torrent engine or arbitrary URL proxy runs in the service. The TV uses the first compatible film and series catalogues, displays up to 32 matches and lists up to 100 episodes. Playback needs a public HTTPS MP4 or HLS file from a [supported origin](app/addons.js), without custom headers or query parameters. Sources with only torrent links, protected URLs or metadata may have no playable video. **Find on Internet Archive** searches separately for an available copy.

## Discovery and pairing

Open **Watch → Live TV** for channels and the programme guide. Open **Podio → Live radio** for stations and radio schedules. Podio, Read and Manga lead with an unfinished episode, book or volume when available. Choose Saved for your local titles.

Choose **Language** in Music to change the public catalogue on this TV. **Undo** restores the previous selection. In Video, unfinished videos come first, followed by saved videos and new uploads. Choose **Manage channels** in Video or beneath YouTube search results to group channels on the TV. Use **Off** to remove one. Each group follows up to six public YouTube channel feeds, independently of your Google subscriptions.

Open **Settings → Phone & account → Pair for auto sync** on the TV. On Android, open **Settings → General → Account & sync → Pair LG TV**. Scan and match the code, choose a shelf or **Receive only**, then select **Pair & sync**. While both apps are open on the same private network, the TV refreshes **My list** and the phone imports saved YouTube videos into the **LG TV** playlist. Choose **Disconnect phone** to remove the shared shelf and stop reconnecting. For a single transfer use **Pair Android phone** and **Sync once**. [Full pairing guide](../docs/LG_TV_SYNC.md)

## Controls

| Remote | Action |
| --- | --- |
| Arrows and OK | Move up or down the rail. Right or OK opens a mode. Left from the first control returns to the rail. Select a text field with OK for the [TV keyboard](https://webostv.developer.lge.com/develop/guides/virtual-keyboard). |
| OK while watching | Play or pause. The pointer can also use the embedded controls. |
| Right from a Continue watching tile, then OK | Open **More options**. **Remove from Continue watching** clears the resume point. **Mark as completed** also labels the title as completed on this TV. Both keep saved items in My list. |
| Left and Right | Seek 10 seconds on demand. Live channels and radio have no seek controls. |
| Down while watching | Focus the action row. Choose Back, Play or Pause, Restart, My list or Pure Audio for on-demand titles. Up returns to the picture. |
| Play, Pause, Stop, Rewind, Fast-forward | Conventional [remote media keys](https://webostv.developer.lge.com/develop/guides/magic-remote) also work. Stop returns to the catalogue. |
| Left and Right while reading | Turn pages. OK also advances. Rewind and Fast-forward jump about 10% of the volume. Down selects the toolbar with Back, Previous, Next, Zoom, My list and available downloads. Scroll enlarged scans with Up and Down. |
| Back | Leave playback or reading, dismiss editing or a dialog, return to the previous shelf, then Home and confirm exit from the rail. |

**Settings → Playback** offers a saved speed and **Pure Audio**. Pure Audio switches on-demand playback to 1×. Turning it off restores the previous speed where the player supports it. The webOS app uses direct audio and video playback without additional Cosmotune effects or crossfade. The TV's own sound settings stay in effect.

The app pauses when hidden. When the TV blocks autoplay, select Play or the embedded player’s own play button. A dropped connection or a prolonged interruption during playback triggers one automatic reconnection. On-demand titles resume from the last known position. Retry remains available if reconnection fails.

## Install the release on your TV

Choose **Settings → Check for updates** to compare this TV’s installed version with the latest published Cosmotune release on GitHub. The TV requests release notes only when you ask. If a newer LG package is available, the QR code opens the official release on your phone. Installation is manual.

1. Download [Cosmotune-webOS.ipk](https://github.com/Vijay-Janarthanan/cosmotune/releases/latest/download/Cosmotune-webOS.ipk) to a computer on the same network as your TV.
2. Follow [LG’s Developer Mode guide](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app) to sign in to the Developer Mode app, switch on Dev Mode, restart the TV and turn on Key Server. This account is for installation. You can use Cosmotune without signing in to YouTube.
3. Pair the computer with the TV in the [LG CLI](https://webostv.developer.lge.com/develop/tools/cli-dev-guide). In the download directory, replace `my-tv` with the name you gave your TV and run the following commands.

```sh
ares-install -d my-tv Cosmotune-webOS.ipk
ares-launch -d my-tv com.cosmotune.webos
```

Extend the Developer Mode session before it expires. When Developer Mode is disabled, the TV removes development apps.

## Build and inspect

Use Node 22 on the build machine. Run from the repository root in a writable checkout. The preparation step copies both existing font files and their OFL texts from the shared resources. The package needs **both** directories.

```sh
node webos/prepare.cjs
node --test webos/test/*.test.cjs
npm exec --yes --package=@webos-tools/cli@3.2.6 -- ares-package --no-minify -o build/webos webos/app webos/service
npm exec --yes --package=@webos-tools/cli@3.2.6 -- ares-package -i build/webos/com.cosmotune.webos_1.0.60_all.ipk
```

The [LG CLI](https://webostv.developer.lge.com/develop/tools/cli-dev-guide) should report application `com.cosmotune.webos` and service `com.cosmotune.webos.service` at the same version. Keep `app/appinfo.json` and `service/package.json` in step at release time. The two launcher PNGs are resampled from `app/src/main/ic_launcher-playstore.png` at [LG's required sizes](https://webostv.developer.lge.com/develop/getting-started/app-resources).

For a TV with [Developer Mode and device pairing](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app) already set up, replace `my-tv` with the LG CLI device name.

```sh
npm exec --yes --package=@webos-tools/cli@3.2.6 -- ares-install -d my-tv build/webos/com.cosmotune.webos_1.0.60_all.ipk
npm exec --yes --package=@webos-tools/cli@3.2.6 -- ares-launch -d my-tv com.cosmotune.webos
```

## Playback and data flow

The packaged page uses the TV's service bridge to call its bundled [JavaScript service](https://webostv.developer.lge.com/develop/guides/js-service-usage). It requests no protected system APIs. The app uses [manual Back handling](https://webostv.developer.lge.com/develop/guides/back-button) and an exit confirmation.

1. `browse` reads only the configured public metadata sources with bounded HTTPS requests. YouTube search reads the public results page, with the same source and terms caveats as [Cosmotune Video mode](../README.md). A shared video link uses YouTube oEmbed for its title. Search terms go to the relevant directory. The renderer loads artwork from its publisher. Radio and TV streams go directly from the provider to the TV. Recent catalogue responses are reused briefly in memory.
2. `player` serves a single HTML document on an ephemeral IPv4 loopback port. The browser supplies a real HTTP referrer from this origin, since a packaged `file://` page normally sends none. The only accepted request is a GET to a random, single-use path with the expected Host header. The listener closes after serving the document or after 4.5 seconds. It serves no media, account data, filesystem paths or generic proxy. Playback continues independently when [the service idles out](https://webostv.developer.lge.com/develop/guides/js-service-faq).
3. That document loads the [YouTube IFrame Player API](https://developers.google.com/youtube/iframe_api_reference). It uses the actual loopback origin and supplies the installed app ID as the widget referrer in [YouTube's app identity format](https://developers.google.com/youtube/terms/required-minimum-functionality). The sandboxed player has its own visible viewport. Cosmotune’s controls sit below it. The app checks the sending window and origin before accepting playback events. YouTube receives normal embedded-player requests and determines availability.

4. `text` reads an edition by numeric Gutenberg ID or a chapter by a validated provider key and path in bounded chunks. A single edition stays in service memory between reads. Downloaded books and audio stay on the TV. Stream, artwork and scan requests go directly to the publisher. Schedule lookups use a station identifier or region code.
5. `link` handles user-initiated phone pairing. The bundled QR code generator runs locally.

For Gutenberg HTTPS connections on Node versions below 18, the service supplements the old bundled roots with [SSL.com TLS RSA Root CA 2022](https://www.ssl.com/repository/). The public PEM comes from [Node’s Mozilla CA bundle](https://nodejs.org/download/release/latest-v22.x/docs/api/tls.html#tlsrootcertificates). An offline test compares it to the issuer's published SHA-256 fingerprint. Chain and hostname verification stay enabled.

## Verification

The Node suite runs offline. To run the optional browser tests with a local Chrome installation, prepare the fonts first. The navigation test uses offline fixtures to check focus, Back, search races and the Watch header at three TV sizes. The browser and catalogue tests send real public searches, play media and save screenshots and logs.

```sh
npm install --prefix webos --no-save --package-lock=false playwright-core@1.66.1
node webos/test/navigation-remote.cjs
node webos/test/browser.cjs build/webos-smoke
node webos/test/catalogues.cjs build/webos-catalogues
```

The browser test opens the packaged HTML in a fresh profile and substitutes the LG device bus with direct calls to the service implementation. It checks directional navigation, a real public YouTube result, pause and seek, the hidden control row, saved items and resume after reload, pointer handoff, simulated visibility changes, an interrupted IFrame API load and retry, public directories, streaming radio, themes, history and exit. HLS availability is logged separately. Public results and station availability can change.

The catalogue suite checks the six modes at both TV resolutions, language and channel groups, film and episode playback, podcast search, queue, offline playback and reading, download removal, scan navigation, guides and broadcaster streams, provider switching, Stremio, manual updates and phone pairing with a loopback test peer. The audio check advances the test clock to exercise a real scheduled podcast download, offline AAC playback and Pure Audio. Set `COSMOTUNE_WEBOS_SECTION` to `modes`, `discovery`, `watch`, `podcasts`, `novels`, `read`, `manga`, `guide`, `radio`, `pairing`, `addons`, `updates`, `plugins` or `audio` to rerun one group.

On an LG TV verify that the packaged service starts over Luna, the TV keyboard opens and dismisses correctly, Magic Remote and [Back](https://webostv.developer.lge.com/develop/guides/back-button) work after a player click, live TV produces picture and sound, downloads survive relaunch, the Android phone connects to the TV, and switching to Home suspends playback. Desktop browser checks do not certify LG hardware, store approval or universal YouTube availability.
