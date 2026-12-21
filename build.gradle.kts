// Top-level build file where you can add configuration options common to all sub-projects/modules.
buildscript {
    repositories {
        google()
        // Some compatible R8 builds are published only in the project's official CI archive.
        maven("https://storage.googleapis.com/r8-releases/raw") {
            content { includeModule("com.android.tools", "r8") }
        }
    }
    dependencies {
        /*
         * Override AGP 8.10.1's D8/R8. At least 8.11.32 is needed for the
         * NowPlayingScreen debug register-allocation/ART VerifyError fix.
         * NewPipe 0.27.2 and InnerTubeX 0.14.0 include Kotlin 2.5 metadata.
         * R8 9.1.29 failed to rewrite the generated time-ago classes in NewPipe.
         * Keep this pin until AGP itself bundles a compatible compiler.
         * https://developer.android.com/build/kotlin-support
         */
        classpath("com.android.tools:r8:9.6.3")
    }
}
plugins {
    id("com.android.application") version "8.10.1" apply false
    id("com.android.library") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
    id("org.jetbrains.kotlin.multiplatform") version "2.4.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.21" apply false
    id("org.jetbrains.compose") version "1.10.3" apply false
}

// Phone and Wear OS releases must have matching identity, version and signing keys.
extra["cosmotuneVersionCode"] = 63
extra["cosmotuneVersionName"] = providers.gradleProperty("cosmotune.version").getOrElse("1.0.56")
extra["cosmotuneBetaSuffix"] = ""

// Tests that only draw the screens into build/ for a person to look at, and check nothing. They take longer than every other
// test together, so they run on request: ./gradlew :uiTests:test -Pcosmotune.pictures --tests "*VisualReview*"
val pictureTests = listOf(
    "DesktopAccountPreviewTest", "DesktopOrbitPanelsPreviewTest", "DesktopSpacingPreviewTest", "DesktopThemeWalkthroughPreviewTest",
    "QualityPillPreviewTest", "LyricStylesVisualReviewTest", "NowPlayingSheetsVisualReviewTest", "BatchAVisualReviewTest",
    "BooksVisualReviewTest", "KitbaseVisualReviewTest", "LiveNowVisualReviewTest", "MusicVisualReviewTest",
    "OldScreensMangaPodioReviewTest", "OrbitBatchA2ReviewTest", "PodioVisualReviewTest", "ReadOrbitVisualReviewTest",
    "ReplayOrbitVisualReviewTest", "SharedDialogsVisualReviewTest", "SpacingVisualReviewTest", "VideoBadgePreviewTest",
    "VideoOldScreensRenderTest", "VideoOrbitRenderTest", "VideoPagePreviewTest", "VideoSectionPreviewTest",
)
val drawPictures = providers.gradleProperty("cosmotune.pictures").isPresent

subprojects {
    tasks.withType<Test>().configureEach {
        testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        if (!drawPictures) exclude(pictureTests.map { "**/$it*.class" })
    }
}
