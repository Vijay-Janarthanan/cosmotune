# Cosmotune for LG webOS TV

A packaged LG TV app with the Orbit TV layout, Cosmotune launcher art, Archivo and Hanken Grotesk. Target **webOS TV 22 and newer**. The oldest target uses [Chromium 87](https://webostv.developer.lge.com/develop/specifications/web-api-and-web-engine) and [Node 12.21](https://webostv.developer.lge.com/develop/guides/js-service-basics). The layout scales between 1280 × 720 and 1920 × 1080.

## What works

- **Home, Music and Video** offer public YouTube performances, videos and topic shelves. Music keeps the full YouTube video visible.
- **Search** accepts a query, YouTube watch or short link, or a video ID prefixed with `id:`. There is no account setup or external playback handoff. Some videos require verification, disallow embedding or are unavailable in a region. The app reports a failure and offers Retry and Back.
- **Live TV** lists public HTTPS HLS channels by category from [iptv-org](https://github.com/iptv-org/iptv). Search within the selected category. Each result set shows up to 72 channels. Playback depends on the broadcaster and [LG's native HLS support](https://webostv.developer.lge.com/develop/specifications/streaming-protocol-drm).
- **Radio** browses and searches [Radio Browser](https://www.radio-browser.info/) and plays HTTPS streams with the TV audio element.
- **My list** keeps up to 120 saved items and 32 resumable videos on the TV. Settings offers Dynamic artwork, Pure black and Midnight, plus a way to clear watch history. If local storage is unavailable, the current session keeps these changes in memory.

This first TV package omits Android TV features such as profiles, phone pairing, programme guides, downloads, plugins and cloud sync. It contains no Android runtime or browser extension.

## Controls

| Remote | Action |
| --- | --- |
| Arrows and OK | Move between rows and tiles, open a tab or start playback. Select a text field with OK for the [TV keyboard](https://webostv.developer.lge.com/develop/guides/virtual-keyboard). |
| OK while watching | Play or pause. The pointer can also use the embedded controls. |
| Left and Right | Seek 10 seconds on demand. Live channels and radio have no seek controls. |
| Down while watching | Focus the action row. Choose Back, Play or Pause, Restart for on-demand video, or My list. Up returns to the picture. |
| Play, Pause, Stop, Rewind, Fast-forward | Conventional [remote media keys](https://webostv.developer.lge.com/develop/guides/magic-remote) also work. Stop returns to the catalogue. |
| Back | Leave playback, dismiss editing or a dialog, return to Home, then confirm exit from the top row. |

The app pauses when hidden. When the TV blocks autoplay, select Play or the embedded player’s own play button.

## Install the release on your TV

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
npm exec --yes --package=@webos-tools/cli@3.2.6 -- ares-package -i build/webos/com.cosmotune.webos_1.0.53_all.ipk
```

The [LG CLI](https://webostv.developer.lge.com/develop/tools/cli-dev-guide) should report application `com.cosmotune.webos` and service `com.cosmotune.webos.service` at the same version. Keep `app/appinfo.json` and `service/package.json` in step at release time. The two launcher PNGs are resampled from `app/src/main/ic_launcher-playstore.png` at [LG's required sizes](https://webostv.developer.lge.com/develop/getting-started/app-resources).

For a TV with [Developer Mode and device pairing](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app) already set up, replace `my-tv` with the LG CLI device name.

```sh
npm exec --yes --package=@webos-tools/cli@3.2.6 -- ares-install -d my-tv build/webos/com.cosmotune.webos_1.0.53_all.ipk
npm exec --yes --package=@webos-tools/cli@3.2.6 -- ares-launch -d my-tv com.cosmotune.webos
```

## Playback and data flow

The packaged page uses the TV's service bridge to call two methods of its bundled [JavaScript service](https://webostv.developer.lge.com/develop/guides/js-service-usage). It requests no protected system APIs. The app uses [manual Back handling](https://webostv.developer.lge.com/develop/guides/back-button) and an exit confirmation.

1. `browse` reads only the configured public metadata sources with bounded HTTPS requests. YouTube search reads the public results page, with the same source and terms caveats as [Cosmotune Video mode](../README.md). A shared video link uses YouTube oEmbed for its title. Search terms go to the relevant directory. The renderer loads artwork from its publisher. Radio and TV streams go directly from the provider to the TV. Recent catalogue responses are reused briefly in memory.
2. `player` serves a single HTML document on an ephemeral IPv4 loopback port. The browser supplies a real HTTP referrer from this origin, since a packaged `file://` page normally sends none. The only accepted request is a GET to a random, single-use path with the expected Host header. The listener closes after serving the document or after 4.5 seconds. It serves no media, account data, filesystem paths or generic proxy. Playback continues independently when [the service idles out](https://webostv.developer.lge.com/develop/guides/js-service-faq).
3. That document loads the [YouTube IFrame Player API](https://developers.google.com/youtube/iframe_api_reference). It uses the actual loopback origin and supplies the installed app ID as the widget referrer in [YouTube's app identity format](https://developers.google.com/youtube/terms/required-minimum-functionality). The sandboxed player has its own visible viewport. Cosmotune’s controls sit below it. The app checks the sending window and origin before accepting playback events. YouTube receives normal embedded-player requests and determines availability.

## Verification

The Node suite runs offline. To run the optional browser test with a local Chrome installation, prepare the fonts first and run the following commands. This test sends real public searches, plays media and writes screenshots and a log to the supplied directory.

```sh
npm install --prefix webos --no-save --package-lock=false playwright-core@1.66.1
node webos/test/browser.cjs build/webos-smoke
```

The browser test opens the packaged HTML in a fresh profile and substitutes the LG device bus with direct calls to the service implementation. It checks directional navigation, a real public YouTube result, pause and seek, the hidden control row, saved items and resume after reload, pointer handoff, simulated visibility changes, an interrupted IFrame API load and retry, public directories, streaming radio, themes, history and exit. HLS availability is logged separately. Public results and station availability can change.

Before claiming device support, verify on an LG TV that the packaged service starts over Luna, the TV keyboard opens and dismisses correctly, Magic Remote and [Back](https://webostv.developer.lge.com/develop/guides/back-button) work after a player click, live TV produces picture and sound, and switching to Home suspends playback. Desktop browser checks do not certify LG hardware, store approval or universal YouTube availability.
