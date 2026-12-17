# Upstream review for Cosmotune 1.0.46

Reviewed against [1.0.45](https://github.com/Vijay-Janarthanan/cosmotune/releases/tag/v1.0.45). The [revision snapshot](UPSTREAM_SNAPSHOT_2026-12-17.json) compares the 24 projects tracked on December 8 and adds [Laya](https://github.com/impin2rex/Laya) and [BitChord PC](https://github.com/TeamBitChord/BitChord-PC). Sixteen tracked branches advanced. Seven were unchanged and Dotify was unavailable. The counts include automation, merges and changes specific to other platforms.

| Upstream | Cosmotune behavior |
| --- | --- |
| BitChord and BitChord PC | Check room membership when receiving commands, close a departing socket, and move or remove the intended instance of a repeated track. Isolate Android Auto results by profile. The self-hosted Go server needs a separate deployment. |
| Laya | Preview songs from Music Home, edit a connected Spotify library with granted permissions, and open listening rooms on TV. An optional vocal model downloads on demand and is checked by size and SHA-256. The bundled offline beat analyser remains available. |
| Lokal desktop and mobile | Fresh shuffle spaces artists and delays recently skipped songs. Visibility on Home is independent of playback. The paired browser remote can show timed lyrics and hand off supported tracks. |
| Mornye Extension | Page playlist metadata across the JavaScript boundary in batches of 100, preserve repeats and order, and bound total size. Test with a playlist larger than 2 MiB, including a repeat. Provider accounts and catalogue availability vary. |
| LastWave and Mochy Music | Keep the current replacement-upload resolver and paired library exchange, including opt-in local files. Separate cached stream quality and premium choices, tighten JioSaavn duration matching and expose USB controls for compatible devices. |
| AETHER | Bound retained Automix analysis data. |
| Tsuki, Mihon and Kotatsu | Filter and pin sources, improve chapter and archive handling, and move parser updates to the matching API version. Existing signed bundles still have to pass the installed API and signature checks. |
| Euthopiar and NewPipe | Improve brightness, subtitles, downloaded-video seeking and Shorts metadata. Keep the stable extractor dependency. |
| AntennaPod and gPodder | Respect queue lock changes during loading and recover episode shelves when a YouTube channel lacks a videos tab. |
| OpenCanvas and Anypod | Reviewed documentation and dependency changes. The bundled OpenCanvas source remains pinned. |

## Release boundaries

The phone uses Android's USB audio driver. Direct userspace DSD and DoP output on Android are outside this release. USB volume depends on the DAC exposing a supported control and the user granting access. Bluetooth codecs and bit-perfect routes depend on the operating system and connected device. Hardware checks require the corresponding device.

The [official downloads](https://cosmotune.shutterisland.in/download.html) follow the latest stable release for supported targets. Intel Macs use [1.0.43](https://github.com/Vijay-Janarthanan/cosmotune/releases/tag/v1.0.43).

## Reproducible checks

- ProviderScriptSessionTest exercises paged metadata, the album fallback and the playlist size limit. ProviderPackagesInteractionTest checks a repeated row in the player and the saved playlist.
- LibrarySyncTest pairs a client with a loopback server, exchanges 2,000-entry fixtures for three provider namespaces and opens the receiving journal again. It uses synthetic metadata and no account credentials.
- RoomEngineTest checks playing, moving and removing individual copies. The Go tests check the socket on leave and protect the played portion of the queue.
- The optional separation model was checked on Windows with an 11-second synthetic speech and stereo backing clip. Measured speech fell by 24 dB and the backing by 0.09 dB. Results depend on the mix and hardware.
