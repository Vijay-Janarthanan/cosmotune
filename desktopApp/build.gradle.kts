import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/** What the packages, the launcher and the settings footer all say. */
val appVersion: String = providers.gradleProperty("cosmotune.version").orNull
    ?.removePrefix("v")
    ?.takeIf { it.isNotBlank() }
    ?: "1.0.60"

/** Which platform this build is *for*, which is the host unless told otherwise. */
val hostIsWindows = System.getProperty("os.name").contains("Windows", ignoreCase = true)
val hostIsLinux = System.getProperty("os.name").contains("Linux", ignoreCase = true)
val hostIsMac = System.getProperty("os.name").contains("Mac", ignoreCase = true)
val targetOs: String = (providers.gradleProperty("cosmotune.target").orNull ?: when {
    hostIsWindows -> "windows"
    hostIsLinux -> "linux"
    hostIsMac -> "macos"
    else -> error("Cosmotune desktop supports Linux, Windows, and macOS only")
}).lowercase()

val hostArch = System.getProperty("os.arch").lowercase()
val isArm64 = hostArch == "aarch64" || hostArch == "arm64"

// Keep the installer version advancing with the public release; a frozen build counter
// makes newer MSI packages look identical to older installed versions. Strip beta labels only.
val nativePackageVersion = appVersion.substringBefore('-')

// FFmpeg decodes audio; see DesktopAudioDecoder.
val javacppVersion = "1.5.12"
val ffmpegVersion = "7.1.1-$javacppVersion"
val nativeClassifier = when (targetOs) {
    "windows" -> "windows-x86_64"
    "linux" -> "linux-x86_64"
    "macos" -> if (isArm64) "macosx-arm64" else "macosx-x86_64"
    else -> error("Cosmotune desktop supports Linux, Windows, and macOS only")
}

val webrtcVersion = "0.20.0"
val webrtcClassifier = when (targetOs) {
    "windows" -> "windows-x86_64"
    "linux" -> "linux-x86_64"
    else -> if (isArm64) "macos-aarch64" else "macos-x86_64"
}

val onnxRuntimeVersion = providers.gradleProperty("cosmotune.onnxruntime").orNull
    ?: if (targetOs == "macos" && !isArm64) "1.23.2" else "1.29.0"
val onnxNativePlatform = when (targetOs) {
    "windows" -> "win-x64"
    "linux" -> "linux-x64"
    else -> if (isArm64) "osx-aarch64" else "osx-x64"
}
val sqliteNativePlatforms = when (targetOs) {
    "windows" -> setOf("Windows/x86_64")
    "linux" -> setOf("Linux/x86_64", "Linux-Musl/x86_64")
    else -> setOf(if (isArm64) "Mac/aarch64" else "Mac/x86_64")
}

private fun localProperty(name: String): String = rootProject.file("local.properties")
    .takeIf { it.isFile }
    ?.readLines()
    ?.firstOrNull { it.startsWith("$name=") }
    ?.substringAfter('=')
    ?.trim()
    ?.takeIf { it.isNotBlank() }
    ?: System.getenv(name).orEmpty().trim()

val desktopModuleIndexUrl = localProperty("MODULE_INDEX_URL")

// Last.fm signs every request with these, so signing in from inside the app
// needs them at hand. Supplied locally and never committed, as on Android.
val listenTogetherServer = localProperty("LISTEN_TOGETHER_SERVER")
val lastfmApiKey = localProperty("LASTFM_API_KEY")
val lastfmSecret = localProperty("LASTFM_SECRET")
// The Desktop OAuth client for "Sign in with Google" (cloud sync). Google does not treat an installed app's secret as
// confidential, but it is still kept out of the repository and never printed; a blank id leaves sign-in off in that build.
val googleDesktopClientId = localProperty("GOOGLE_DESKTOP_CLIENT_ID")
val googleDesktopClientSecret = localProperty("GOOGLE_DESKTOP_CLIENT_SECRET")
// Watch mode's metadata (TMDB v3 API key or v4 read token). Supplied locally and never committed or printed; without one
// Watch falls back to Cinemeta and the plugins' own details.
val tmdbApiKey = localProperty("TMDB_API_KEY")

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

// These upstream jars contain natives for many operating systems. Keep their
// Java APIs, metadata and licences, and only the libraries this package can load.
val onnxRuntimeRaw by configurations.creating { isTransitive = false }
val sqliteRuntimeRaw by configurations.creating { isTransitive = false }
val ffmpegNativesRaw by configurations.creating { isTransitive = false }
dependencies {
    onnxRuntimeRaw("com.microsoft.onnxruntime:onnxruntime:$onnxRuntimeVersion")
    sqliteRuntimeRaw("org.xerial:sqlite-jdbc:3.47.1.0")
    ffmpegNativesRaw("org.bytedeco:ffmpeg:$ffmpegVersion:$nativeClassifier")
}
val targetOnnxRuntime by tasks.registering(Jar::class) {
    archiveFileName.set("onnxruntime-$onnxRuntimeVersion-$onnxNativePlatform.jar")
    destinationDirectory.set(layout.buildDirectory.dir("target-runtime"))
    from(provider { zipTree(onnxRuntimeRaw.singleFile) })
    exclude { element ->
        val path = element.path
        (path.startsWith("ai/onnxruntime/native/") && !path.startsWith("ai/onnxruntime/native/$onnxNativePlatform/")) ||
            path.contains(".dSYM/") || path.endsWith(".pdb") ||
            Regex("META-INF/[^/]+\\.(SF|RSA|DSA)").matches(path)
    }
    doLast {
        ZipFile(archiveFile.get().asFile).use { zip ->
            check(zip.entries().asSequence().any { it.name.startsWith("ai/onnxruntime/native/$onnxNativePlatform/") && !it.isDirectory }) {
                "ONNX runtime has no natives for $onnxNativePlatform"
            }
        }
    }
}
val targetSqliteRuntime by tasks.registering(Jar::class) {
    archiveFileName.set("sqlite-jdbc-3.47.1.0-$nativeClassifier.jar")
    destinationDirectory.set(layout.buildDirectory.dir("target-runtime"))
    from(provider { zipTree(sqliteRuntimeRaw.singleFile) })
    exclude { element ->
        val path = element.path
        (path.startsWith("org/sqlite/native/") && sqliteNativePlatforms.none { path.startsWith("org/sqlite/native/$it/") }) ||
            Regex("META-INF/[^/]+\\.(SF|RSA|DSA)").matches(path)
    }
    doLast {
        ZipFile(archiveFile.get().asFile).use { zip ->
            check(zip.entries().asSequence().any { it.name.startsWith("org/sqlite/native/") && !it.isDirectory }) { "SQLite target natives missing" }
        }
    }
}
// FFmpeg's natives for this platform without what the app never loads: it calls avformat, avcodec, avutil, swresample and
// swscale through their Java bindings (decoding, resampling, the canvas video, a provider's FLAC encode), never avfilter or
// avdevice, and never runs the ffmpeg or ffprobe programs. JavaCPP loads each library only when its binding class is first
// used, so the ones left out are never looked for. (Video mode's libmpv carries its own FFmpeg, a different major version.)
val targetFfmpegNatives by tasks.registering(Jar::class) {
    archiveFileName.set("ffmpeg-$ffmpegVersion-$nativeClassifier.jar")
    destinationDirectory.set(layout.buildDirectory.dir("target-runtime"))
    from(provider { zipTree(ffmpegNativesRaw.singleFile) })
    exclude { element ->
        val path = element.path
        val file = path.substringAfterLast('/')
        path.startsWith("org/bytedeco/ffmpeg/$nativeClassifier/") &&
            ("avfilter" in file || "avdevice" in file || file.substringBefore('.') in setOf("ffmpeg", "ffprobe"))
    }
    doLast {
        ZipFile(archiveFile.get().asFile).use { zip ->
            // On Unix libjniavcodec is a binding. Its presence says nothing about libavcodec itself.
            val prefix = "org/bytedeco/ffmpeg/$nativeClassifier/"
            val names = zip.entries().asSequence()
                .filter { !it.isDirectory && it.size > 0 && it.name.startsWith(prefix) }
                .map { it.name.removePrefix(prefix) }.toSet()
            listOf("avformat", "avcodec", "avutil", "swresample", "swscale").forEach { library ->
                val (payload, binding) = when (targetOs) {
                    "windows" -> Regex("""$library(?:-\d+)?\.dll""") to "jni$library.dll"
                    "linux" -> Regex("""lib$library\.so(?:\.\d+)*""") to "libjni$library.so"
                    else -> Regex("""lib$library(?:\.\d+)*\.dylib""") to "libjni$library.dylib"
                }
                check(names.any(payload::matches)) { "FFmpeg natives: $library is missing for $nativeClassifier" }
                check(binding in names) { "FFmpeg natives: $binding is missing for $nativeClassifier" }
            }
        }
    }
}

// :video also declares SQLite. Its compile dependency stays intact; the desktop
// runtime uses the platform-specific copy below, including in native smoke tests.
listOf("runtimeClasspath", "testRuntimeClasspath").forEach { name ->
    configurations.named(name) { exclude(group = "org.xerial", module = "sqlite-jdbc") }
}

// NewPipeExtractor without org.schabi.newpipe.extractor.utils.JavaScript, its one Rhino entry point: shared carries
// a QuickJS version of that class, and on a class path the first copy found would win. :video and :watch declare
// the extractor too, so the module is excluded from the desktop's runtime and this jar stands in for it, and Rhino
// (which nothing else uses) goes with it.
val newPipeExtractorRaw by configurations.creating { isTransitive = false }
dependencies { newPipeExtractorRaw("com.github.TeamNewPipe:NewPipeExtractor:v0.27.2") }
val targetNewPipeExtractor by tasks.registering(Jar::class) {
    archiveFileName.set("NewPipeExtractor-v0.27.2-quickjs.jar")
    destinationDirectory.set(layout.buildDirectory.dir("target-runtime"))
    from(provider { zipTree(newPipeExtractorRaw.singleFile) })
    exclude("org/schabi/newpipe/extractor/utils/JavaScript.class", "org/schabi/newpipe/extractor/utils/JavaScript\$*.class")
}
listOf("runtimeClasspath", "testRuntimeClasspath").forEach { name ->
    configurations.named(name) {
        exclude(group = "com.github.TeamNewPipe", module = "NewPipeExtractor")
        exclude(group = "org.mozilla")
    }
}

dependencies {
    // Already on the classpath through the NewPipe extractor.
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("com.google.zxing:core:3.5.3")
    // The SMB client behind an SMB share in Local music (DesktopNetworkShares), as on the phone.
    implementation("com.hierynomus:smbj:0.15.0")

    implementation(project(":shared"))
    implementation(project(":sharedUi"))
    implementation(project(":video"))
    implementation(project(":manga"))
    // BotGuard, for the PoTokens YouTube's web clients need: the phone runs it in an Android
    // WebView, the desktop in JavaFX's (WebKit). Per-platform jars carry the natives.
    val javafxClassifier = when (targetOs) {
        "windows" -> "win"
        "macos" -> if (isArm64) "mac-aarch64" else "mac"
        else -> "linux"
    }
    listOf("base", "graphics", "controls", "media", "web").forEach { module ->
        implementation("org.openjfx:javafx-$module:21.0.10:$javafxClassifier")
    }

    // The shared player loads artwork through Coil, as the phone does.
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")

    // Automix runs the same two models the Android build does. ONNX Runtime stopped shipping macOS
    // x86_64 natives in 1.24, so an Intel Mac build stays on 1.23.2, the last release that has them.
    // -Pcosmotune.onnxruntime=<version> overrides the choice (to try a version on any machine).
    implementation(files(targetOnnxRuntime.flatMap { it.archiveFile }))

    // Decoding, resampling and demuxing for the audio engine.
    implementation("org.bytedeco:javacpp:$javacppVersion")
    implementation("org.bytedeco:javacpp:$javacppVersion:$nativeClassifier")
    implementation("org.bytedeco:ffmpeg:$ffmpegVersion")
    implementation(files(targetFfmpegNatives.flatMap { it.archiveFile }))

    // Voice in shared rooms: WebRTC, peer to peer (see voice/DesktopVoiceEngine). Not transitive: the
    // main jar's POM names its natives through a classifier that only Maven's OS profiles fill in, so
    // the target's natives are picked here instead, one platform's library per package.
    implementation("dev.onvoid.webrtc:webrtc-java:$webrtcVersion") { isTransitive = false }
    implementation("dev.onvoid.webrtc:webrtc-java:$webrtcVersion:$webrtcClassifier") { isTransitive = false }

    // The same backdrop blur the Android build uses for its floating bars.
    // On Windows, 1.7.2 keeps this Compose Desktop 1.10.3 app on the matching UI/text/animation
    // runtime. Preserve Linux's existing dependency graph exactly as it was.
    val desktopHazeVersion = if (targetOs == "windows") "1.7.2" else "1.7.3"
    implementation("dev.chrisbanes.haze:haze:$desktopHazeVersion")
    implementation("dev.chrisbanes.haze:haze-materials:$desktopHazeVersion")

    val composeUiVersion = "1.10.3"
    implementation("org.jetbrains.compose.runtime:runtime:$composeUiVersion")
    implementation("org.jetbrains.compose.foundation:foundation:$composeUiVersion")
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.compose.components:components-resources:$composeUiVersion")
    implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    // The Skiko runtime rides in on this, and Skiko is per-platform.
    val composeTarget = when (targetOs) {
        "windows" -> "windows-x64"
        "macos" -> if (isArm64) "macos-arm64" else "macos-x64"
        else -> "linux-x64"
    }
    implementation("org.jetbrains.compose.desktop:desktop-jvm-$composeTarget:$composeUiVersion")

    implementation("io.ktor:ktor-client-core:3.0.3")
    implementation("io.ktor:ktor-client-cio:3.0.3")
    implementation("io.ktor:ktor-client-content-negotiation:3.0.3")
    // Listen Together speaks over a WebSocket; the Discord gateway already uses the same engine.
    implementation("io.ktor:ktor-client-websockets:3.0.3")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.0.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.slf4j:slf4j-nop:2.0.16")

    // Browsers keep their cookies in SQLite, and importing a session from one is how this app signs
    // in — see DesktopBrowserCookies.
    implementation(files(targetSqliteRuntime.flatMap { it.archiveFile }))
    // Chromium protects its Windows master key with DPAPI. JNA's platform helpers let the app
    // unwrap that key in the same Windows user session without invoking a shell or exposing it.
    implementation("net.java.dev.jna:jna-platform:5.19.1")

    // Linux desktop media controls use the standard session-bus MPRIS interfaces.
    implementation("com.github.hypfvieh:dbus-java-core:5.2.0")
    // junixsocket-core is a POM. Keep its two runtime jars, without passing XML to Kotlin as a zip.
    implementation("com.github.hypfvieh:dbus-java-transport-junixsocket:5.2.0") {
        exclude(group = "com.kohlschutter.junixsocket", module = "junixsocket-core")
    }
    implementation("com.kohlschutter.junixsocket:junixsocket-common:2.10.1")
    implementation("com.kohlschutter.junixsocket:junixsocket-native-common:2.10.1")

    // Same URL deobfuscation helper used by Android's StreamResolver, as the phone ships it: without its own
    // JavaScript class (shared's QuickJS one replaces it) and so without Rhino. The extractor's other dependencies
    // are listed by hand, because dropping the module drops them too.
    implementation(files(targetNewPipeExtractor.flatMap { it.archiveFile }))
    implementation("com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996")
    implementation("com.google.code.findbugs:jsr305:3.0.2")
    implementation("com.google.protobuf:protobuf-javalite:4.37.0")

    // Source modules run in QuickJS, as on Android (see DesktopModules).
    implementation("io.github.dokar3:quickjs-kt:1.0.14")

    testImplementation(kotlin("test"))
}

tasks.withType<Test> {
    // A session diagnosis must execute on the caller's machine. Never use a cached
    // pass from a run with the opt-in disabled, or cache a result for another user.
    val sessionCatalogue = System.getenv("COSMOTUNE_SESSION_CATALOGUE") == "1" ||
        System.getenv("COSMOTUNE_PLAY_OPEN_RECORDING") == "1"
    inputs.property("sessionCatalogue", sessionCatalogue)
    outputs.upToDateWhen { !sessionCatalogue }
    outputs.doNotCacheIf("Live provider catalogue") { sessionCatalogue }
    // The one live check that hooks a real window (DesktopWindowsTaskbarLiveTest) needs a display.
    val windowTest = System.getenv("COSMOTUNE_TASKBAR_LIVE") == "1" || System.getenv("COSMOTUNE_WINDOW_TEST") == "true"
    systemProperty("java.awt.headless", (!windowTest).toString())
    // The log and state folder (desktop.log, update results) of the tests, not of the Cosmotune installed on this computer: test
    // fixtures such as "quitting: native library refused" used to land in the real desktop.log.
    environment("XDG_STATE_HOME", layout.buildDirectory.dir("test-state").get().asFile.absolutePath)
    // Native aborts bypass JUnit's failure report; retain the last executing test in CI logs.
    testLogging.events("started", "failed")
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

/** Builds the Automix analyser from the same C++ the Android app compiles. */
// Per target, because both write the library under the same name and a Windows cross-build
// otherwise left a `.dll` where the next Linux run looked for its `.so`.
val analysisNativeDir = layout.buildDirectory.dir("native/$targetOs")

/** The tiny Windows frame bridge is independent of the optional analyser and SMTC libraries. */
val windowNativeDir = layout.buildDirectory.dir("native-window/$targetOs")

/**
 * Whether this build is producing the analyser for a platform that is not the one running the
 * build.
 */
val crossBuildingForWindows = targetOs == "windows" && !hostIsWindows

/**
 * An executable's absolute path, from the PATH this build was invoked with.
 *
 * Resolved here rather than left to the child process. Gradle runs external
 * commands from the daemon, whose own PATH is whatever it was started with, so
 * a daemon reused from a shell that had no cmake cannot find the one the
 * current shell does — it fails with a bare "No such file or directory" while
 * `cmake --version` works fine in the terminal beside it.
 */
/**
 * Whether a tool on the PATH can actually be started.
 *
 * A PATH entry can be a wrapper script whose own interpreter is gone; it is a file, it is
 * executable, and it fails only at exec time — which surfaces as a build failure rather than as the
 * missing-tool path this build already handles.
 */
fun runs(tool: File): Boolean = runCatching {
    val process = ProcessBuilder(tool.absolutePath, "--version")
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    if (!process.waitFor(10, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        false
    } else {
        process.exitValue() == 0
    }
}.getOrDefault(false)

fun findOnPath(tool: String): File? {
    // Windows keeps the extension on the file and off the command line, so a bare name matches
    // nothing on disk: PATHEXT is the list a shell would have tried.
    val names = if (!hostIsWindows) {
        listOf(tool)
    } else {
        val extensions = System.getenv("PATHEXT").orEmpty()
            .ifBlank { ".COM;.EXE;.BAT;.CMD" }
            .split(';')
            .filter(String::isNotBlank)
        listOf(tool) + extensions.map { tool + it.lowercase() }
    }
    return System.getenv("PATH").orEmpty()
        .split(File.pathSeparator)
        .filter(String::isNotBlank)
        .flatMap { directory -> names.map { File(directory, it) } }
        // A PATHEXT match is executable by definition, and Windows' own canExecute is unreliable.
        .firstOrNull { it.isFile && (hostIsWindows || it.canExecute()) && runs(it) }
}

fun cmakeBinary(): String = findOnPath("cmake")?.absolutePath ?: "cmake"

val buildAnalysisNative by tasks.registering {
    val cmakeSource = project.file("native")
    val outputDir = analysisNativeDir.get().asFile
    val crossing = crossBuildingForWindows
    val toolchain = project.file("native/mingw-w64.cmake")
    inputs.dir(rootProject.file("native/analyzer"))
    inputs.dir(rootProject.file("app/src/main/cpp/jni"))
    inputs.dir(project.file("native"))
    inputs.property("target", targetOs)
    outputs.dir(outputDir)
    onlyIf {
        val cmake = findOnPath("cmake")
        if (cmake == null) {
            logger.lifecycle(
                "no usable cmake — building without the Automix analyser. If cmake is installed, " +
                    "a Gradle daemon started before it was on PATH may be in use: ./gradlew --stop",
            )
        }
        val compilerName = if (crossing) "x86_64-w64-mingw32-g++" else "g++"
        val compiler = targetOs != "windows" || findOnPath(compilerName) != null
        val ninja = targetOs != "windows" || findOnPath("ninja") != null
        if (cmake != null && (!compiler || !ninja)) {
            logger.lifecycle(
                "$compilerName or Ninja not found — the Windows build will have no Automix analyser. " +
                    "Install a MinGW C++ compiler and Ninja, then rebuild.",
            )
        }
        cmake != null && compiler && ninja
    }
    doLast {
        val javaHome = System.getProperty("java.home")
        val compiler = if (targetOs == "windows") {
            findOnPath(if (crossing) "x86_64-w64-mingw32-g++" else "g++")
                ?: error("the Windows C++ compiler disappeared while building the analyser")
        } else {
            null
        }
        val ninja = if (targetOs == "windows") {
            findOnPath("ninja") ?: error("Ninja disappeared while building the analyser")
        } else {
            null
        }
        providers.exec {
            commandLine(
                buildList {
                    addAll(listOf(cmakeBinary(), "-S", cmakeSource.absolutePath, "-B", outputDir.absolutePath))
                    if (targetOs == "windows") {
                        // The host may not have Visual Studio/nmake. Select the MinGW toolchain we
                        // checked above and discard any generator cached by an earlier configure.
                        addAll(
                            listOf(
                                "--fresh",
                                "-G", "Ninja",
                                "-DCMAKE_MAKE_PROGRAM=${ninja!!.absolutePath}",
                                "-DCMAKE_CXX_COMPILER=${compiler!!.absolutePath}",
                            ),
                        )
                    }
                    add("-DCMAKE_BUILD_TYPE=Release")
                    if (crossing) add("-DCMAKE_TOOLCHAIN_FILE=${toolchain.absolutePath}")
                },
            )
            environment("JAVA_HOME", javaHome)
        }.result.get().assertNormalExitValue()
        providers.exec {
            commandLine(cmakeBinary(), "--build", outputDir.absolutePath, "--config", "Release", "-j", "4")
            environment("JAVA_HOME", javaHome)
        }.result.get().assertNormalExitValue()
    }
}

/**
 * Builds the Win32/DWM frame bridge even when the much larger analyser build is skipped during a
 * desktop UI run. It is intentionally absent from Linux builds, whose window manager remains the
 * sole owner of decoration and behaviour.
 */
val buildWindowNative by tasks.registering {
    val cmakeSource = project.file("native/window")
    val outputDir = windowNativeDir.get().asFile
    val crossing = crossBuildingForWindows
    val toolchain = project.file("native/mingw-w64.cmake")
    inputs.dir(cmakeSource)
    inputs.property("target", targetOs)
    outputs.dir(outputDir)
    onlyIf {
        if (targetOs != "windows") return@onlyIf false
        val cmake = findOnPath("cmake")
        val compiler = findOnPath(if (crossing) "x86_64-w64-mingw32-g++" else "g++")
        val ninja = findOnPath("ninja")
        if (cmake == null || compiler == null || ninja == null) {
            logger.lifecycle(
                "cmake, Ninja, or a MinGW C++ compiler is unavailable — the Windows build will " +
                    "fall back to Compose's frameless window behaviour.",
            )
        }
        cmake != null && compiler != null && ninja != null
    }
    doLast {
        val javaHome = System.getProperty("java.home")
        val compiler = findOnPath(if (crossing) "x86_64-w64-mingw32-g++" else "g++")
            ?: error("MinGW C++ compiler disappeared while building the Windows frame")
        val ninja = findOnPath("ninja")
            ?: error("Ninja disappeared while building the Windows frame")
        providers.exec {
            commandLine(
                buildList {
                    addAll(
                        listOf(
                            cmakeBinary(),
                            "-S", cmakeSource.absolutePath,
                            "-B", outputDir.absolutePath,
                            "-G", "Ninja",
                            "-DCMAKE_MAKE_PROGRAM=${ninja.absolutePath}",
                            "-DCMAKE_CXX_COMPILER=${compiler.absolutePath}",
                            "-DCMAKE_BUILD_TYPE=Release",
                        ),
                    )
                    if (crossing) add("-DCMAKE_TOOLCHAIN_FILE=${toolchain.absolutePath}")
                },
            )
            environment("JAVA_HOME", javaHome)
        }.result.get().assertNormalExitValue()
        providers.exec {
            commandLine(cmakeBinary(), "--build", outputDir.absolutePath, "-j", "4")
            environment("JAVA_HOME", javaHome)
        }.result.get().assertNormalExitValue()
    }
}

val macMediaNativeDir = layout.buildDirectory.dir("native/mac-media")
val buildMacMediaNative by tasks.registering {
    val source = project.file("native/macos/media.m")
    val binary = macMediaNativeDir.map { it.file("libcosmotune-media.dylib") }
    inputs.file(source)
    outputs.file(binary)
    onlyIf { targetOs == "macos" && System.getProperty("os.name").contains("Mac", true) }
    doLast {
        binary.get().asFile.parentFile.mkdirs()
        providers.exec {
            commandLine("xcrun", "clang", "-dynamiclib", "-fobjc-arc", "-fblocks", "-mmacosx-version-min=11.0",
                "-framework", "Foundation", "-framework", "AppKit", "-framework", "MediaPlayer",
                source.absolutePath, "-o", binary.get().asFile.absolutePath)
        }.result.get().assertNormalExitValue()
    }
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(buildAnalysisNative, buildWindowNative, buildMacMediaNative)
    from(macMediaNativeDir) { include("*.dylib"); into("native") }
    from(analysisNativeDir) {
        include("*.so", "*.dll", "*.dylib")
        into("native")
    }
    from(windowNativeDir) {
        include("*.dll")
        into("native")
    }
    if (providers.gradleProperty("cosmotune.bundleAudioModels").orNull == "true") {
        from(rootProject.file("app/src/main/assets")) {
            include("beat_this_int8.onnx")
            into("models")
        }
    }
}

// Native runtime tests exercise the real model independently of distribution packaging.
tasks.named<ProcessResources>("processTestResources") {
    from(rootProject.file("app/src/main/assets")) {
        include("beat_this_int8.onnx")
        into("models")
    }
}

// Kotlin 2.4 no longer contributes this JVM target's compiler output to Gradle's plain `jar`
// task in this project. Compose's dev runner and the portable launcher both use that jar, so add
// the output explicitly instead of producing a resources-only application archive.
tasks.named<Jar>("jar") {
    val kotlinClasses = tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileKotlin")
    dependsOn(kotlinClasses)
    from(kotlinClasses.flatMap { it.destinationDirectory })
}

/** A Windows build that can be assembled here, since an installer cannot be. */
val windowsPortableDir = layout.buildDirectory.dir("windows-portable")

val windowsPortableAssemble by tasks.registering {
    group = "distribution"
    description = "Lays out a Windows-runnable folder: application jars, Windows natives, launcher."
    dependsOn(tasks.named("jar"))
    val stage = windowsPortableDir.map { it.dir("Cosmotune") }
    val appJar = tasks.named<Jar>("jar").flatMap { it.archiveFile }
    val runtime = configurations.named("runtimeClasspath")
    val version = appVersion
    val moduleIndex = desktopModuleIndexUrl
    val lastfmKey = lastfmApiKey
    val lastfmSharedSecret = lastfmSecret
    val googleClientId = googleDesktopClientId
    val googleClientSecret = googleDesktopClientSecret
    val tmdbKey = tmdbApiKey
    val mainClass = composeMainClass
    // Declared, not implied.
    inputs.file(appJar)
    inputs.files(runtime)
    inputs.property("version", version)
    inputs.property("moduleIndex", moduleIndex)
    inputs.property("lastfm", lastfmKey.isNotBlank())
    // The id only: the secret is not an input, so it never lands in Gradle's build cache metadata.
    inputs.property("googleClientId", googleClientId)
    inputs.property("mainClass", mainClass)
    outputs.dir(stage)
    doLast {
        val target = stage.get().asFile
        val lib = File(target, "lib")
        lib.deleteRecursively()
        lib.mkdirs()

        // Named by coordinate rather than by file name.
        runtime.get().incoming.artifacts.artifacts.forEach { artifact ->
            val id = artifact.id.componentIdentifier
            val group = (id as? org.gradle.api.artifacts.component.ModuleComponentIdentifier)?.group
            val name = if (group.isNullOrBlank()) artifact.file.name else "$group.${artifact.file.name}"
            artifact.file.copyTo(File(lib, name), overwrite = true)
        }
        appJar.get().asFile.copyTo(File(lib, "cosmotune-app.jar"), overwrite = true)

        // `lib\*` rather than a spelled-out classpath: the wildcard is what keeps this working when
        // a dependency is added, and the JVM is what expands it.
        File(target, "Cosmotune.bat").writeText(
            buildString {
                appendLine("@echo off")
                appendLine("setlocal")
                appendLine("rem Cosmotune, portable. Needs a Java 21+ runtime on PATH or in JAVA_HOME.")
                appendLine("set \"HERE=%~dp0\"")
                appendLine("set \"RUNNER=java\"")
                appendLine("if defined JAVA_HOME set \"RUNNER=%JAVA_HOME%\\bin\\java\"")
                append("\"%RUNNER%\" -Dcosmotune.version=$version")
                if (moduleIndex.isNotBlank()) append(" -Dcosmotune.module.index=$moduleIndex")
                if (lastfmKey.isNotBlank() && lastfmSharedSecret.isNotBlank()) {
                    append(" -Dcosmotune.lastfm.key=$lastfmKey -Dcosmotune.lastfm.secret=$lastfmSharedSecret")
                }
                if (tmdbKey.isNotBlank()) append(" -Dcosmotune.tmdb.key=$tmdbKey")
                if (googleClientId.isNotBlank()) {
                    append(" -Dcosmotune.google.client.id=$googleClientId -Dcosmotune.google.client.secret=$googleClientSecret")
                }
                appendLine(" -cp \"%HERE%lib\\*\" $mainClass %*")
                appendLine("endlocal")
            },
        )

        // What "it builds" is not the same as "it runs", and the difference is exactly what shipped
        // a broken archive.
        val jars = lib.listFiles { file: File -> file.name.endsWith(".jar") }.orEmpty()
        fun holds(entry: String) = jars.any { jar ->
            ZipFile(jar).use { zip -> zip.getEntry(entry) != null }
        }
        val problems = buildList {
            if (!holds("com/cosmotune/music/desktop/MainKt.class")) {
                add("the Cosmotune desktop entry point is missing")
            }
            if (!holds("androidx/compose/runtime/Composer.class")) {
                add("the Compose runtime is missing")
            }
            if (jars.none { it.name.contains("skiko-awt-runtime-windows") }) {
                add("the Windows Skiko renderer is missing")
            }
            if (jars.any { it.name.contains("skiko-awt-runtime-linux") }) {
                add("a Linux Skiko renderer is in a Windows archive")
            }
            if (!holds("org/bytedeco/ffmpeg/windows-x86_64/avformat.dll") &&
                jars.none { it.name.contains("ffmpeg") && it.name.contains("windows-x86_64") }
            ) {
                add("the Windows FFmpeg natives are missing")
            }
            if (!holds("webrtc-java-windows-x86_64.dll")) {
                add("the Windows WebRTC natives (room voice) are missing")
            }
            if (holds("libwebrtc-java-linux-x86_64.so")) {
                add("Linux WebRTC natives are in a Windows archive")
            }
        }
        check(problems.isEmpty()) { "windowsPortable: " + problems.joinToString("; ") }

        val analyser = File(analysisNativeDir.get().asFile, "cosmotune_analysis.dll").isFile
        logger.lifecycle(
            if (analyser) {
                "windowsPortable: verified — Compose runtime, Windows renderer, Windows FFmpeg, Automix analyser."
            } else {
                "windowsPortable: verified, but no cosmotune_analysis.dll — Automix will not run in this archive. " +
                    "Rebuild with: nix-shell -p cmake pkgsCross.mingwW64.buildPackages.gcc"
            },
        )
    }
}

val windowsPortable by tasks.registering(Zip::class) {
    group = "distribution"
    description = "Zips the portable Windows folder for copying to a Windows machine."
    dependsOn(windowsPortableAssemble)
    from(windowsPortableDir)
    archiveFileName.set("Cosmotune-$appVersion-windows-portable.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    doLast { logger.lifecycle("windowsPortable: ${archiveFile.get().asFile.absolutePath}") }
}

val composeMainClass = "com.cosmotune.music.desktop.MainKt"

// Compose names the generated Res class after rootProject.name; the sources import it by its old package,
// so it is pinned here and renaming the project does not touch a single import.
compose.resources {
    packageOfResClass = "cosmotune.desktopapp.generated.resources"
}

compose.desktop {
    application {
        javaHome = javaToolchains.launcherFor(java.toolchain).map {
            it.metadata.installationPath.asFile.absolutePath
        }.get()
        mainClass = composeMainClass
        // Without -Xms the JVM starts with a 64th of the PC's memory (the whole 512 MB on a 32 GB PC), and with the default free
        // ratios G1 keeps up to 70% of the heap empty, so the periodic collection never handed anything back to Windows.
        jvmArgs("-Xms96m", "-Xmx512m")
        jvmArgs("-XX:+UseG1GC", "-XX:G1PeriodicGCInterval=20000", "-XX:G1PeriodicGCSystemLoadThreshold=0")
        jvmArgs("-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=30")
        jvmArgs("-Dcosmotune.version=$appVersion")
        if (desktopModuleIndexUrl.isNotBlank()) {
            jvmArgs("-Dcosmotune.module.index=$desktopModuleIndexUrl")
        }
        if (lastfmApiKey.isNotBlank() && lastfmSecret.isNotBlank()) {
            jvmArgs("-Dcosmotune.lastfm.key=$lastfmApiKey", "-Dcosmotune.lastfm.secret=$lastfmSecret")
        }
        if (listenTogetherServer.isNotBlank()) {
            jvmArgs("-Dcosmotune.listentogether.server=$listenTogetherServer")
        }
        if (tmdbApiKey.isNotBlank()) {
            jvmArgs("-Dcosmotune.tmdb.key=$tmdbApiKey")
        }
        if (googleDesktopClientId.isNotBlank()) {
            jvmArgs("-Dcosmotune.google.client.id=$googleDesktopClientId", "-Dcosmotune.google.client.secret=$googleDesktopClientSecret")
        }

        // The release packages (packageReleaseMsi, packageReleaseExe, packageReleaseDmg, createReleaseDistributable) are shrunk:
        // unused AndroidX code, the bulk of it unused Material icons, is left out. Nothing is renamed or optimised, and every
        // other library is kept whole; packaging/proguard-rules.pro says why.
        buildTypes.release.proguard {
            isEnabled.set(true)
            obfuscate.set(false)
            optimize.set(false)
            configurationFiles.from(project.file("packaging/proguard-rules.pro"))
        }

        nativeDistributions {
            targetFormats(
                // No .pkg: it installs a bundle owned by the system, which the one-click update cannot replace (1.0.23).
                // No .deb or .rpm: Linux ships one AppImage, wrapped around createDistributable by packaging/appimage.sh.
                TargetFormat.Dmg,
                TargetFormat.Exe,
                TargetFormat.Msi,
            )
            packageName = "Cosmotune"
            packageVersion = nativePackageVersion
            description = if (targetOs == "windows") "Cosmotune" else "Music and video, in your mood"
            vendor = "Cosmotune contributors"
            copyright = "Copyright © 2026 Cosmotune contributors, based on BitChord"
            // A radio station's PLS playlist opened from the file manager offers the station to Podio.
            fileAssociation("audio/x-scpls", "pls", "Radio station playlist")

            modules(
                // What the app's jars refer to (jdeps), plus the modules found through services or by name below. No longer
                // listed: java.instrument, java.scripting and jdk.dynalink, which only GraalJS and Rhino used, and java.naming,
                // which jdk.security.auth brings in by itself.
                "java.base",
                "java.desktop",
                "java.logging",
                "java.management",
                "java.net.http",
                "java.prefs",
                "java.sql",
                "java.xml",
                "jdk.crypto.ec",
                // Video mode's desktop player reads the video through a loopback range proxy (com.sun.net.httpserver);
                // without this module the slim production runtime cannot serve it, while development runs work.
                "jdk.httpserver",
                "jdk.accessibility",
                // JavaFX WebEngine returns JavaScript objects through netscape.javascript.JSObject.
                // Without this module the slim production runtime crashes in twkExecuteScript,
                // while development runs work because the full JDK already contains it.
                "jdk.jsobject",
                "jdk.localedata",
                "jdk.security.auth",
                "jdk.unsupported",
                "jdk.zipfs",
            )

            macOS {
                iconFile.set(project.file("packaging/icons/AppIcon.icns"))
                bundleID = "com.cosmotune.app"
                appCategory = "public.app-category.music"
                dockName = "Cosmotune"
                // Room voice: macOS ends an app that opens the microphone without saying why, so the reason
                // is always in the bundle; the prompt itself only appears the first time someone unmutes.
                infoPlist {
                    extraKeysRawXml = """
                        <key>NSRequiresAquaSystemAppearance</key>
                        <false/>
                        <key>NSMicrophoneUsageDescription</key>
                        <string>Cosmotune uses the microphone only when you unmute in a shared room.</string>
                        <key>CFBundleURLTypes</key>
                        <array>
                            <dict>
                                <key>CFBundleURLName</key>
                                <string>Watch add-on install links</string>
                                <key>CFBundleURLSchemes</key>
                                <array><string>stremio</string><string>cosmotune</string></array>
                            </dict>
                        </array>
                    """.trimIndent()
                }
                // Read only when the bundle is signed with the hardened runtime: Compose's JVM defaults plus
                // audio input, which that runtime otherwise refuses even after the person allows it.
                entitlementsFile.set(project.file("packaging/macos/entitlements.plist"))
                runtimeEntitlementsFile.set(project.file("packaging/macos/entitlements.plist"))
            }

            linux {
                iconFile.set(project.file("packaging/icons/AppIcon.png"))
                menuGroup = "Audio"
                appCategory = "AudioVideo;Audio;Player"
                debMaintainer = "vijaybfriendly@gmail.com"
                rpmLicenseType = "GPL-3.0"
            }

            windows {
                iconFile.set(project.file("packaging/icons/AppIcon.ico"))
                // Cosmotune's own installer identity, fixed for good: a changed value makes the installer
                // treat the next version as a different app. (Not the upstream app's, or installing would replace it.)
                upgradeUuid = "d4f2b6a1-3c58-4e7f-9a21-6b0c8e5d7f34"
                menuGroup = "Cosmotune"
                shortcut = true
                // Installs for all users and asks where (Program Files suggested), so any folder works, Program Files included: a
                // per-user installer cannot write there (1.0.23 offered it and failed with error 1303). Updates go into the folder
                // chosen, through Windows' permission prompt (WindowsUpdateScript).
                dirChooser = true
                perUserInstall = false
            }
        }
    }

}

// The bundled Java runtime: date and number formats only for the languages the app has words for (DesktopStrings and the
// Android catalogues: English plus 24), rather than for every locale CLDR knows. java.util.Locale itself is unaffected; a
// system locale outside the list formats dates and numbers as the root locale does. The module image stays uncompressed:
// --compress=zip-6 halves it on disk but makes the installers about 8 MB larger, since they compress it better themselves.
val runtimeLocales = listOf(
    "en", "bn", "de", "es", "fr", "gu", "he", "hi", "id", "it", "ja", "kn", "ml", "mr", "or", "pa", "pl", "pt", "ru", "ta",
    "te", "th", "tr", "vi", "zh",
)
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJLinkTask>().configureEach {
    freeArgs.addAll("--include-locales=${runtimeLocales.joinToString(",")}")
}

// ProGuard writes the stack map frames of every class it reads anew, and its preverifier gets the largest composables wrong:
// DesktopAppKt.CosmotuneDesktopApp then fails verification at start ("Inconsistent stackmap frames"), with ProGuard 7.7 and 7.9
// alike. Only AndroidX is shrunk (packaging/proguard-rules.pro keeps every other class whole), so every jar without AndroidX
// classes is put back exactly as it was built, frames included; the shrunk AndroidX jars are the only ones ProGuard writes.
tasks.matching { it.name == "proguardReleaseJars" }.configureEach {
    val jarsConfig = layout.buildDirectory.file("compose/tmp/$name/jars-config.pro")
    doLast {
        // -injars 'C:\\path\\to.jar' on Windows, -injars '/path/to.jar' elsewhere.
        fun path(line: String) = File(line.substringAfter('\'').substringBeforeLast('\'').replace("\\\\", "\\"))
        val lines = jarsConfig.get().asFile.readLines()
        val inputs = lines.filter { it.startsWith("-injars ") }.map(::path)
        val outputs = lines.filter { it.startsWith("-outjars ") }.map(::path)
        check(inputs.isNotEmpty() && inputs.size == outputs.size) { "unexpected ProGuard jar list in ${jarsConfig.get().asFile}" }
        var restored = 0
        inputs.zip(outputs).forEach { (input, output) ->
            val shrunk = ZipFile(input).use { zip ->
                zip.entries().asSequence().any { it.name.startsWith("androidx/") && it.name.endsWith(".class") }
            }
            if (!shrunk) {
                input.copyTo(output, overwrite = true)
                restored++
            }
        }
        logger.lifecycle("proguard: ${inputs.size - restored} AndroidX jars shrunk, $restored jars kept as built")
    }
}

// The Windows installers use packaging/windows/main.wxs (jpackage's own, plus closing a running Cosmotune before its files are
// replaced; the file says why). jpackage reads it from its resource folder. The Compose plugin keeps that folder to itself (a
// private field, no setting): it empties the folder, then reads it again to pass it to jpackage. So the plugin is given a folder
// that puts main.wxs back each time it is read. tools/check-msi.ps1 checks the built installer in every release build.
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().configureEach {
    if (targetFormat == TargetFormat.Msi || targetFormat == TargetFormat.Exe) {
        val template = project.layout.projectDirectory.file("packaging/windows/main.wxs").asFile
        inputs.file(template)
        val folder = project.layout.buildDirectory.dir("compose/tmp/$name-resources").map { dir ->
            template.copyTo(dir.file("main.wxs").asFile.apply { parentFile.mkdirs() }, overwrite = true)
            dir
        }
        org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask::class.java
            .getDeclaredField("jpackageResources").apply { isAccessible = true }
            .set(this, folder)
    }
}
