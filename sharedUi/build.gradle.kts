import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/*
 * The Compose UI both applications draw from — the player first.
 *
 * Library versions are pinned to the Compose Multiplatform release whose
 * Android artifacts are the androidx ones the phone app already runs (CMP
 * 1.10.x -> androidx 1.10.x, material3 1.7.3 -> androidx material3 1.3.1), so
 * depending on this module never moves the phone's Compose underneath it. The
 * desktop resolves its own newer versions over these at the top of its graph.
 *
 * The pin is the *Android* anchor only. On the JVM it is a floor, not a
 * ceiling — and there it matters which version compiles this module, because
 * the desktop resolves ui-desktop 1.12.0 / skiko 0.150.x at runtime. Skia's
 * Matrix33 became an inline float[9] between skiko 0.9 and 0.15
 * (`makeTranslate` went from returning a Matrix33 to a name-mangled float[]
 * overload), so bytecode compiled against 0.9 linked its object call and
 * crashed with NoSuchMethodError on the desktop the first time a lyric line
 * grew. Compiling the module against the version the desktop actually
 * resolves keeps the compile-time link and the runtime link the same.
 */
val cmp = "1.10.3"

/** What the desktop graph resolves; see the comment above. */
val CMP_DESKTOP =
    // Haze 1.7.x, which the Windows build uses (see desktopApp/build.gradle.kts), was compiled
    // against a ShaderBrush.createShader that returns skia's Shader; 1.12 changed that return
    // type, so on 1.12 every blur dies with NoSuchMethodError. Windows stays on the plugin's
    // own 1.10.3 / skiko 0.9; only Linux moves to 1.12.
    if (System.getProperty("os.name").contains("Windows", ignoreCase = true)) "1.10.3" else "1.12.0"

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.gradle.test-retry") version "1.6.2"
    id("com.android.library")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    applyDefaultHierarchyTemplate()

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        // Both targets are JVMs, so the UI is written once against the JDK here
        // rather than in commonMain.
        val jvmSharedMain by creating {
            dependsOn(commonMain.get())
            dependencies { api(project(":providers")); api(project(":remote")) }
        }
        androidMain.get().dependsOn(jvmSharedMain)
        jvmMain.get().dependsOn(jvmSharedMain)

        commonMain.dependencies {
            api(project(":shared"))
            // Watch mode's data layer (films, series, live TV): the models, plugins and WatchRepository the Watch pages call.
            api(project(":watch"))
            api("org.jetbrains.compose.runtime:runtime:$cmp")
            api("org.jetbrains.compose.foundation:foundation:$cmp")
            api("org.jetbrains.compose.animation:animation:$cmp")
            api("org.jetbrains.compose.ui:ui:$cmp")
            api("org.jetbrains.compose.material3:material3:1.7.3")
            api("org.jetbrains.compose.material:material-icons-extended:1.7.3")
            api("org.jetbrains.compose.components:components-resources:$cmp")
            api("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
            api("io.coil-kt.coil3:coil-compose:3.0.4")
            api("io.coil-kt.coil3:coil-svg:3.0.4")
            api("dev.chrisbanes.haze:haze:1.3.1")
            api("dev.chrisbanes.haze:haze-materials:1.3.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
        }
        // Compiled against what the desktop actually resolves, not the phone's
        // pin — see the CMP_DESKTOP comment at the top of this file. Skia's
        // Matrix33 changed shape between skiko 0.9 and 0.15, and bytecode built
        // against 0.9 NoSuchMethodError'd the desktop's 0.15 at draw time.
        jvmMain.dependencies {
            // Same system WebView as Video. Plex runs its own player, with no bundled Chromium.
            implementation("ca.weblite:webview:1.16.0")
            // Observe the dedicated WebView2 thread's exit before freeing its native owner. Already shipped by desktopApp.
            implementation("net.java.dev.jna:jna-platform:5.19.1")
            implementation("org.json:json:20240303")
            api("org.jetbrains.compose.ui:ui-desktop:$CMP_DESKTOP")
            // Desktop's Material version comes from the same Compose plugin accessor. The
            // Android/common 1.7.3 anchor has an incompatible PlainTooltip JVM signature;
            // compiling against it and shipping desktop's 1.9.0 crashes on hover/press.
            api(compose.material3)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation("junit:junit:4.13.2")
            // Skia's native library, so a test can measure text without a window (FontVariationTest); the desktop
            // app ships the same runtime. Test classpath only.
            implementation(compose.desktop.currentOs)
        }
        androidMain.dependencies {
            // The phone's own versions, so nothing here moves them.
            implementation("androidx.activity:activity-compose:1.9.3")
            implementation("androidx.core:core-ktx:1.15.0")
            implementation("androidx.appcompat:appcompat:1.7.0")
            implementation("androidx.palette:palette-ktx:1.0.0")
        }
    }
}

// The tests run without a display on every system, as they do on the Linux runner (and as :desktopApp's do), so a test that
// reaches for AWT fails here on Windows too instead of only in CI.
tasks.withType<Test>().configureEach {
    systemProperty("java.awt.headless", "true")
    // Offscreen Compose scenes on the release runners now and then trip over Compose's own layout bookkeeping. On CI a
    // failed test runs again, up to twice; a test that fails every time still fails the build.
    if (System.getenv("CI") != null) retry {
        maxRetries.set(2)
        maxFailures.set(5)
        failOnPassedAfterRetry.set(false)
    }
}

// Opt-in only. A separate process keeps the regular tests headless and isolates a failing native runtime.
tasks.register<JavaExec>("windowsWebViewSmoke") {
    group = "verification"
    description = "Open and close private local WebView2 players repeatedly on a Windows desktop."
    onlyIf { System.getProperty("os.name").startsWith("Windows", ignoreCase = true) }
    dependsOn("jvmTestClasses")
    val tests = tasks.named<Test>("jvmTest").get()
    classpath = files(tests.testClassesDirs, tests.classpath)
    mainClass.set("com.cosmotune.ui.components.WindowsWebViewSmoke")
    systemProperty("java.awt.headless", "false")
    environment("TEMP", temporaryDir)
    environment("TMP", temporaryDir)
    systemProperty("java.io.tmpdir", temporaryDir)
    systemProperty("user.home", temporaryDir)
}

android {
    namespace = "com.cosmotune.music.sharedui"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.cosmotune.music.sharedui.resources"
    generateResClass = always
}
