# Cosmotune Desktop

Cosmotune has a Kotlin Multiplatform shared module and a Compose Multiplatform
desktop application for macOS, Linux, and Windows. Desktop uses the JVM target, which is
the supported Compose Multiplatform desktop model.

The desktop target uses Java 21.

On macOS (Apple Silicon or Intel), run it with a Java 21 JDK available in your environment:

```bash
./gradlew :desktopApp:run
```

On Linux, run it with the JDK and native libraries available in the shell:

On NixOS:
```bash
nix-shell -p jdk21 libglvnd glib gtk3 pango atk cairo cmake gdk-pixbuf libXtst libXxf86vm alsa-lib ffmpeg_6 --run '\
  export LD_LIBRARY_PATH="$(nix eval --raw nixpkgs#libglvnd.outPath)/lib:$(nix eval --raw nixpkgs#glib.out)/lib:$(nix eval --raw nixpkgs#gtk3.outPath)/lib:$(nix eval --raw nixpkgs#pango.out)/lib:$(nix eval --raw nixpkgs#atk.outPath)/lib:$(nix eval --raw nixpkgs#cairo.outPath)/lib:$(nix eval --raw nixpkgs#gdk-pixbuf.outPath)/lib:$(nix eval --raw nixpkgs#libXtst.outPath)/lib:$(nix eval --raw nixpkgs#libXxf86vm.outPath)/lib:$(nix eval --raw nixpkgs#alsa-lib.outPath)/lib:$(nix eval --raw nixpkgs#ffmpeg_6.lib)/lib:$HOME/.openjfx/cache/21.0.6+3/amd64:/run/opengl-driver/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"; \
  bash ./gradlew :desktopApp:run
'
```

On Windows, use a Java 21 shell or install and select a Java 21 JDK before
running `gradlew.bat :desktopApp:run`.

## Installing a release

The desktop downloads on the [releases page](https://github.com/Vijay-Janarthanan/cosmotune/releases) include a Java
runtime, native FFmpeg and ONNX libraries and the Automix analyser. From 1.0.60 the default package leaves the
optional [audio models](docs/audio-tools.md) out of the installer. Regular playback needs no extra model, JDK or codec pack.

| Platform | Download | Notes |
|---|---|---|
| macOS | `Cosmotune-<version>-macos-arm64.dmg` | For Apple Silicon Macs (M1/M2/M3/M4/later). Drag to Applications. |
| Linux | `Cosmotune-<version>-linux-x86_64.AppImage` | `chmod +x` it and run. No install, works on any distribution. |
| Windows | `Cosmotune-<version>-windows-x64-setup.exe` | The ordinary installer. Installs for all users into the folder you choose (Program Files suggested), with a Start menu entry and a desktop shortcut. Windows asks for permission. |

Each release also carries `Cosmotune-<version>-windows-x64.msi` and `Cosmotune-<version>-macos-<arch>.zip`. They are the files
**Update now** installs (Windows runs the MSI into the folder Cosmotune is in, after Windows' permission prompt; macOS swaps the
zipped app in); download the setup.exe or the dmg instead. On Windows each update writes what it did, step by step, to
`.local\state\cosmotune\updates\update-steps.log` in your user folder, beside the installer's own `install.log`.

Cosmotune 1.0.23 and 1.0.24 installed for the current user only. Their first update to 1.0.25 or later removes that copy and
installs for all users into the same folder, behind one permission prompt. Windows refuses to install the same version again from
the other file (the setup.exe over the MSI, or the other way round) with error 1638: uninstall first, or use **Update now**.

From 1.0.26 the installer closes a running Cosmotune before it replaces any file, so installing while Cosmotune is open needs
no restart. An installer from 1.0.25 or earlier could not close it: it asked for a restart, and the restart deleted most of the
new version's files. If that happened, run the installer again and choose Repair. Update now downloads through every address
GitHub lists for its download server (1.0.26 on), so one unreachable address no longer stops it.

**macOS Gatekeeper.** Unsigned binaries built locally or downloaded outside the Mac App Store
may trigger a macOS security prompt ("Cosmotune is damaged and can't be opened" or "unidentified developer").
To clear the quarantine flag, run:

```bash
xattr -cr /Applications/Cosmotune.app
```

The AppImage is built on Ubuntu 22.04 against its glibc, so it runs on that
release and anything newer.

**Linux system libraries.** The AppImage carries its own Java runtime and codecs
but not the desktop's own graphics stack. Any machine running a desktop session
already has what is needed (GTK 3, X11 or XWayland, GL, ALSA); a minimal or
headless install does not, and will fail at startup.

**Embedded video playback.** If the native player cannot load an eligible public YouTube video, Video and Watch
can play it inside Cosmotune using the system WebView. This fallback uses a temporary session and does not
read your browser profile. It needs the [WebView2 Runtime](https://developer.microsoft.com/microsoft-edge/webview2/)
on Windows, the built-in WKWebView on macOS, or WebKitGTK on Linux (`libwebkit2gtk-4.1-0` or
`libwebkit2gtk-4.0-37` on Debian and Ubuntu). YouTube can decline playback for individual videos.

**Windows and the Visual C++ runtime.** The Automix analyser is linked against a
static C runtime, so on almost every machine there is nothing to install. If
Cosmotune starts but Automix never analyses anything, install the
[Microsoft Visual C++ 2015–2022 Redistributable (x64)](https://aka.ms/vs/17/release/vc_redist.x64.exe)
and restart it — that is the one dependency the bundled runtime cannot carry
itself, because Windows expects it to be a system component.

## Building the packages yourself

jpackage builds a package by driving the target platform's own tooling, so each
one has to be built on the platform it is for. This is what CI does; see
[`.github/workflows/release.yml`](.github/workflows/release.yml).

For Windows builds, use the same Eclipse Temurin 21 JDK as the release workflow.
If `onnxruntime.dll` fails to initialize during the Automix tests even with the
current Windows runtime installed, check the Gradle JDK. Older Android Studio JDKs
can load their own older Visual C++ libraries first. Set `JAVA_HOME` to Temurin 21
for the build or select it as the Gradle JDK in the IDE.

On macOS:

```bash
# Builds the disk image (.dmg) installer
./gradlew :desktopApp:packageReleaseDmg

# Standalone Cosmotune.app bundle
./gradlew :desktopApp:createReleaseDistributable
# Output is at: desktopApp/build/compose/binaries/main-release/app/Cosmotune.app
```

On Linux — `binutils` and `file` must be installed for the AppImage:

```bash
# The AppImage is wrapped around the app image jpackage produces.
bash ./gradlew :desktopApp:createReleaseDistributable
desktopApp/packaging/appimage.sh \
  desktopApp/build/compose/binaries/main-release/app/Cosmotune \
  dist/Cosmotune-linux-x86_64.AppImage
```

On Windows — [WiX Toolset 3](https://github.com/wixtoolset/wix3/releases) must
be on `PATH`, which is what jpackage builds both the `.exe` and the `.msi` with:

```bat
gradlew.bat :desktopApp:packageReleaseExe
gradlew.bat :desktopApp:packageReleaseMsi

REM The portable build is the app image, zipped.
gradlew.bat :desktopApp:createReleaseDistributable
```

Pass `-Pcosmotune.version=1.2.3` to stamp a version other than the one in
`desktopApp/build.gradle.kts`; a release build takes it from the tag.
