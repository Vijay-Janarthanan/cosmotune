# Cosmotune release plan

**1.0.60 · Release verification · 1 January 2027**

[Release notes](releases/1.0.60.md) · [GitHub release builds](https://github.com/Vijay-Janarthanan/cosmotune/actions/workflows/release.yml) · [Published packages](https://github.com/Vijay-Janarthanan/cosmotune/releases)

This page records local verification and known limitations. The release workflow publishes the packages after its required jobs pass. [Pending work](PENDING_WORK.md) and the [feature tracker](../FEATURE_TRACKER.md) retain older reviews.

## Baseline and scope

The release is based on [1.0.59](https://github.com/Vijay-Janarthanan/cosmotune/releases/tag/v1.0.59), commit `80c11ea06`. Before tagging, GitHub main matched this revision and no 1.0.60 tag or draft existed.

The pre-review inventory contains **355 paths** including 270 modified and 85 untracked, before these three documentation edits. It includes 90 test files. The local audit records the path, change type and digest of each file. A diff of tracked files alone would omit source, tests and a verification tool. Review the untracked list before preparing a candidate. Keep profiles, credentials, provider binaries, temporary media and probe output out of the release.

The stabilization pass covers **516 paths** including 424 tracked changes and 92 untracked files. It retains all 391 paths from the original freeze. The three additional untracked files are the Android startup helper, its lifecycle tests and the native timing test clock. The local sorted file digest excluding Markdown is `C7A9493308B87860F33681BF4C3F7EABF8590E83D200C8F41D6D022E84432C93`. Pair it with the base commit above. The table below describes the original 355-path review.

| Area | Paths | Review focus |
| --- | ---: | --- |
| Phone and desktop | 80 | Artist, search, Back and mode routing, playback ownership, source switching, audio devices and desktop seeks |
| Shared services and UI | 105 | Queue, history and lyrics, listening tools, artwork, alerts, Podio navigation and one active player |
| Music sources | 35 | Catalogue revision, matching, sign-in lifetime, transfer handling and fallback messages |
| Read and Manga | 49 | Search, editions, reading state, recorded narration, vocabulary, tracking and backup |
| Video and Watch | 30 | Player return, readable previews, stream preferences, episodes and premieres |
| Android TV and LG webOS | 41 | Remote focus, navigation, saved playback, guide, public catalogue and pairing |
| UI tests, build, docs and workflow | 15 | Interaction coverage, native packaging, helper versions, imports and optional model downloads |

## Freeze decision

**Feature freeze.** Keep the version at 1.0.60 through verification. If any code changes, record the affected tests and rerun them against the new inventory.

| Gate | State | Evidence and next action |
| --- | --- | --- |
| R1 · Candidate | Reviewed | The stabilization inventory includes all original paths. The local audit found no release artifacts or credentials among the 92 added files. |
| R2 · Dependencies | Lockfiles updated | The two lockfiles clear all eight reported ranges. Both local development audits reported zero vulnerabilities. GitHub evaluates the default branch separately. |
| R3 · Read and Listen | Fixes tested locally | See [reader checks](#reader-checks). One publisher requires a browser check. Full catalogue availability and physical device playback remain unconfirmed. |
| R4 · Playback | Live verification blocked | The eight reviewed bundles matched their digests. Six saved provider sessions require verification. The other two report ready. A ready flag cannot establish live audio, continuity or sound quality. |
| R5 · Platforms | Partial | See [platform results](#platform-results). Physical devices and native installers remain outstanding. No hardware exception has been assumed. |
| R6 · Build | Version checks passed | Checks cover the apps, web helper, provider literals and LG service. Android uses code 66 for all three targets. The release workflow builds the tagged revision. |
| R7 · Publication | Approved | Verify signatures, checksums, clean install, upgrade and the asset list. Keep the tag at 1.0.60 if the build fails. |

## Dependency review

| Open alerts on the base revision | Local resolution |
| --- | --- |
| [#80–85](https://github.com/Vijay-Janarthanan/cosmotune/security/dependabot) · web feed parsing and node filtering | Both dependency paths in the [web lockfile](../web/pnpm-lock.yaml) resolve domutils 4.1.2. Only htmlparser2 10 needs an explicit override. The fix covers [feed parsing](https://github.com/advisories/GHSA-67qx-9g9r-35qr) and [node filtering](https://github.com/advisories/GHSA-42h4-gpjh-8xhf). |
| #79 and #86 · Firebase development tools | The [Firebase lockfile](../firebase/package-lock.json) resolves Hono 4.13.28 and minimatch 11.0.31. |

The wider local audits also identified ws, js-yaml, tar and glob. The fixes use ws 8.23.4, js-yaml 4.3.3, tar 8.2.3 and glob 15.0.20. Recheck the glob override with the next Firebase Tools update. All four consumers passed compatibility checks. Both frozen installs, web type checks, 197 web tests, 18 Firebase emulator tests, the site build and both browser packages passed. The two helper archives matched the embedded copies. Ten additional checks in a fresh Chromium profile covered the installed helper, popup, local app launch, connection after reload and Settings. Firefox installation and account sign-in remain untested.

## Reader checks

- Search checks up to two more pages when a provider returns unusable results and preserves the provider offset. An eligible empty title search can fall back to the community index. Edition comparisons weigh credits, secondary works and short scans. Bytes alone do not establish a complete book. An explicit title and author can match a separate creator field.
- Saved editions are distinguished by source, publication and file. Restricted files are checked again before transfer. Changing edition, restoring a note and reopening an audiobook must retain the correct copy's own progress.
- On phone and desktop an audiobook that does not advance within 15 seconds offers a fresh attempt or another recording when one is available. A loaded queue or initial seek alone does not prove progress. The alternate picker checks identity, title and duration. Device files and private server titles stay local. Unsupported hosts do not display these controls.
- The reading viewport ends above its player dock. The alternative edition action stayed reachable in the interaction tests. Live metadata returned seven distinct series results, two recordings of the same volume and one distinct alternate. Two previously empty title-plus-author searches each returned a matching book.
- Three of four live catalogue checks passed, including a colour EPUB and open textbooks. Standard Ebooks sent a human verification page on both runs. The fallback test confirmed it offers the publisher link and leaves the verification page out of the library.
- A public, 12-part LibriVox audiobook played through the muted Windows player. Pause and resume worked. A seek to 63:36 of a 65:06 chapter advanced to 63:37.500. After reopening at that saved point, playback reached 63:39.010. This checks position and decoding. The run did not measure listening quality.
- The previous Windows audit checked seven selected ebooks and seven recordings. One book required another edition, one recording required an alternate and another needed a retry. Those earlier checks do not establish that every current listing is complete or licensed. Three of six newer titles had long texts and sampled synthesized speech. No recorded narration was confirmed for those six. Do not advertise specific titles, availability or rights based on a community listing.

## Music and Video

The download manager was treating a saved failure as a transfer in progress. A provider verification error could also stop an automatic lookup before the next source ran. Failed downloads now show a retry action that preserves the selected rendition. Active downloads show bytes when the size is unknown. A provider with no usable match can be skipped during automatic lookup. An explicit provider choice stays with that provider. A background download leaves the playback comparison alone.

The desktop manager was tested against an isolated source returning a verification challenge and a second source offering an [open recording](https://commons.wikimedia.org/wiki/File:Goldberg_Variations_BWV_988_01_Aria.flac). It saved 81,737,255 bytes with no partial file. An independent decode completed all 299.52 seconds of stereo 24-bit, 96 kHz FLAC. This exercises the download path separately from sign-in at any commercial provider.

The saved profile check was read-only. Amazon, Tidal, Qobuz, Deezer, Apple Music and Beatport reported verification required. Spotify and the YouTube Music package reported ready. No credentials, verification codes or listening history belong in the evidence.

The local decoder read 220,500 stereo frames of a library FLAC before and after seeking to 30 seconds. Three fresh JVMs each passed 12 synthetic AAC and Opus handoffs to 16-bit and 24-bit FLAC, including late arrival, preload and sample continuity. Before signing off on R4, verify the provider, retry, next track, bit depth, output route, replay after restart and the transition at the audio device using live, authorized sessions.

Public video metadata now selects the shorter publisher credit for Mazhai Nindra Pinbum with matching film, artist and duration, and separates the Fanaa and Swades versions of Dekho Na. Owner restrictions and verification requirements still apply. An embedded player refusal must leave the app usable with the original song intact. The live playback result is unconfirmed.

## Platform results

The twelve-module run and the desktop, interaction and video reruns completed successfully. The combined JUnit XML has **8,747 passes, 66 skips and zero failures**. Eleven of the original 77 gated methods ran inside the main build with their required import fixtures, WebKit, LG service, web streams and Windows audio device. The audit below covers the original 77 and overlaps the main suite. Do not add the counts together.

The separate audit exercised **47 of the original 77**. The runner reported 43 passes, including four diagnostics without a successful playback or match. Four live checks failed. NewPipe requested verification, Standard Ebooks returned a human challenge, YouTube-only startup needed sign-in and the eight-provider run could verify audio through only one package. The other 30 checks require specific external media (21), account access, interaction or another app (6), macOS (2) or a restricted resolver (1). The audit preserves each method's original status and the outcome of its replay.

| Platform | Local evidence | Still requires sign-off |
| --- | --- | --- |
| Windows and shared UI | 262 interaction tests and 624 shared UI tests passed. Two extra artist tests covered phone width, resizing and larger text. Windows native checks covered pause recovery and video restore. | Fresh signed installer, upgrade, speaker output and a real display |
| Linux | The Linux portability rerun passed 535 tests in 53 suites. A separate numeric locale test passed in a Linux container. The previous freeze also checked native FFmpeg bindings. | Graphical session, installer, audio and video devices |
| macOS | Inspected both native architectures. The ONNX headers target macOS 14.0 on Apple silicon and 13.4 on Intel. The FFmpeg validator accepted four valid fixtures and rejected 20 malformed ones across all desktop targets. | Real Apple silicon and Intel launches, native playback and signed installers |
| Android phone | The emulator imported an EPUB, restored a bookmark across a process restart and paused playback across Music and Read. An unfinished setup overlay had to be closed again after restart. | Fresh startup cost on a physical phone, TalkBack, Bluetooth and release upgrade |
| Android TV | Updated the read-only guest from 1.0.33 to 1.0.60. Both launches showed Music and retained the foreground after D-pad input. Earlier checks exercised search, Back and common Settings. | Physical remote, decoder and signed upgrade |
| Wear OS | All seven layout checks passed at normal and 145% text on a 454 px round watch. Podio, Saved radio and Back worked. The harness needed a second launch for foreground confirmation. Long Podio descriptions can still ellipsize at 145%. | Physical watch, cold foreground behavior, pairing and playback |
| LG webOS | 67 Node tests including two live checks passed. The slow catalogue returned 509 chapters with the adjusted deadline. Earlier checks covered 13 Chromium flows, remote navigation and Home. The rebuilt IPK was inspected. Pairing was simulated. | Install, pair and test playback on an LG television |
| Public catalogues | Live Watch samples, range requests, Plex guide and manga checks passed. The two time-zone runs passed 13 tests each for Kolkata and Los Angeles. | Real stream availability varies by provider and region |

The nine Android development APKs were checked for model contents, native libraries, embedded watch identity, launchers and debug signatures. Development package IDs were used for the TV comparison. Windows tests used an existing native analysis library. Production packages and signatures still need testing.

A provider playlist could change between list measurement and key lookup. Header actions and rows now read the same response throughout composition. Four fresh JVM runs each passed all ten provider interaction tests, including saving duplicate tracks in order and playing the selected occurrence.

**Startup is improved on repeat launches and still needs hardware verification.** Independent stores initialize concurrently. The launcher reuses the account store and a controller for Music and Read. Prewarming waits for the first window traversal while direct play can connect immediately. On the phone emulator the fresh debug installation displayed in 17.769 seconds under light host load. The two settled cold starts displayed in 5.791 and 6.143 seconds. Earlier results were 16.148, 9.443 and 9.296 seconds under different conditions. On TV, fresh-after-upgrade and repeat starts took 13.390 and 4.710 seconds. Those five earlier launches returned OK. No app crash or ANR was recorded. A guest process restart restored the bookmarked chapter. Pausing a generated track in Read left it paused on return to Music.

On the final phone debug package, a clean launch took 19.314 seconds during the interaction suite. The launch command timed out at 17.529 seconds. The app reached setup and responded. Settings, Back, reading and the chapter bookmark worked. An idle cold restart took 5.596 seconds and restored the bookmarked chapter. No app crash or ANR was recorded. The first launch delay remains open.

On the final TV debug package both cold launches succeeded in 6.773 and 4.501 seconds. Music kept focus after D-pad Right. No app crash or ANR was recorded.

The Android lint metadata mismatch was corrected. The lint engine was checked across nine configurations and the shared and Wear lint tasks passed. The Android application pass cleared 51 Media3 and Flow warnings. Across the incremental builds, 32 Kotlin warning sites remain in compatibility paths, the StateFlow implementation and imported code. The build also warns about the lint override, SDK range and future Gradle compatibility. These warnings remain visible.

The Windows player resumed without issuing a new HTTP request. The initial smoothing probe recorded 45.7 changing frames per second with 63 intervals above 25 ms. A fair lock lets the decoder submit frames under heavy drawing. The player discards stale motion estimates and falls back to blend mode when drawing repeatedly exceeds its budget. Three final 24 fps clip runs stayed in smooth mode and delivered 59.75, 59.50 and 59.75 changing frames per second with 0, 6 and 0 intervals above 25 ms. The decoder dropped zero frames on each run. The measurements cover raster readback. Verify display output on hardware before making a sustained frame-rate claim.

## Acceptance scenarios

- Search from an artist page, select a second artist, go Back, switch modes and open common Settings. Check full and narrow windows, larger text, keyboard, TalkBack and remote focus. The main picture, title and active controls must remain visible.
- Start a song, select a music video, minimize and return. Check source failure and retry, preservation of position and no repeated verification prompts. Switch to a podcast, open its detail page from the player and confirm only one bar owns playback.
- In Watch and Video, exercise player return, stream filters, slow sources, near-end seek, pause and resume. Test live TV guide navigation and episodes in two time zones.
- In Downloads, interrupt a transfer, restart, then retry the failed rendition. Verify the original quality, progress without a known length, cancellation and a single final file. Test that an expired optional source leaves the next permitted source reachable.
- In Read, try a series name and an exact title. Inspect alternative editions, end matter, a bookmarked chapter and a long MP3 seek. In Manga, exercise library restoration, tracker retries and provider changes.
- Record a pass, failure or blocker per platform, with build revision, test ID, evidence location and the next action. Keep credentials, private listening activity and media out of shared evidence.

## Later

Keep other provider experiments, catalogue expansion, extra features and visual changes separate from this candidate unless the owner changes the scope. Update the release plan at each decision. After publication move the final evidence into the matching release notes and reset this page for the next cycle.
