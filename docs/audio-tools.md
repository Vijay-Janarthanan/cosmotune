# Playback and audio tools

## Optional Automix data

In Playback settings, choose **Audio models**. Android phones and Android TV can keep either model. Desktop uses the beat model and its existing native vocal analysis. Choose **Download and keep offline** to store the verified file with app data, or **Remove from device** to stop using that copy. Android defaults to Wi-Fi only for each visit. Desktop starts a transfer only when requested and uses the current network.

Playback, native analysis, basic fades and recommendations work without these downloads. Newly analysed tracks can gain more accurate beat or vocal information after installation. Existing track measurements remain cached. On first use, a missing model means the fallback analysis is used immediately. There is no automatic download.

| Optional file | Raw bytes | Compressed bytes in existing packages |
| --- | ---: | ---: |
| Beat grid | 4,533,348 | 1,888,747 |
| Vocal detection | 9,054,206 | 3,203,798 |
| Total | 13,587,554 | 5,092,545 |

The compressed sizes come from inspecting the ZIP entries in existing Android and TV arm64 release APKs and the desktop application JAR. The same two entries were present in each. This measures model payload only. Final installer deltas depend on signing, alignment and outer packaging.

Both downloads use the public v1.0.59 GitHub source files and verify length and SHA-256 before installation. A failed or cancelled transfer discards the temporary file. A previously extracted valid copy is reused on upgrade. For fully offline distributions, build with `-Pcosmotune.bundleAudioModels=true`. Removing a bundled model disables its extracted copy. The read-only package still contains the original bytes. Choose **Restore from this app** to reinstall that copy offline. Check archives with `python3 tools/verify-audio-models.py <desktop-jar> <phone-apk-directory> <tv-apk-directory>`, adding `--bundled` for the offline distribution.

## Testing the desktop analyser on Windows

Use the same 64-bit Temurin 21 toolchain as the release build for `:desktopApp:test`. If `onnxruntime.dll` fails during initialization before a model opens, check the test worker’s Java home. In a Windows comparison, ONNX 1.29.0 loaded with Temurin 21.0.13 and failed with Android Studio’s 21.0.9 runtime using the same model and JAR.

## Practice

Choose **Practice these lines** from the player, or hold a timed lyric and pick consecutive lines. Android TV offers the repeat icon beside Lyrics while the words are visible. Adjust the first line and passage length, optionally enable the 1.5 second lead-in, then press **Practice**. Turn on pronunciation and meaning separately to display both. The A–B loop is temporary and stops on a track change. Saved lyric corrections apply to both boundaries.

On LG webOS, seekable native episodes and films also offer **Set A** and **Set B** in the player. Set A at the start and B at the end, with at least half a second between them. Choose **Lead-in** for an extra 1.5 seconds and **Stop A–B** to release the loop. The **Info** control shows the actual playback rate, decoded bytes and picture dimensions when available. The embedded YouTube player does not expose those native controls.

## Transition preview

Open **Up next** and choose **Preview transition**. Listen to an equal-power overlap of two, four or six seconds, or choose a clean cut. Only **Use for this pair** changes the upcoming join. The override expires when the pair changes. Previews use isolated audio decoders, outside listening history. They require local playback control and a pair that can be prepared. Pure Audio, group playback, video-origin tracks and unavailable outputs disable the preview.

## Headphone comparison

Open **Listening device** and choose the exact model from the measured catalogue. Confirm it before comparing the flat and fitted curves. Levels are matched by attenuating the louder side using the estimated response to a pink-noise reference. This is an approximation, and perceived level can vary by material. The two settings are temporary. The original volume, saved profile and EQ are untouched. Changing devices, closing the sheet or enabling Pure Audio ends the comparison. The output details show only what the active transport reports.
