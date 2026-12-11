package com.cosmotune.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The notification's Close (Music, Podio and Read's audiobooks share this service): it pauses everything, lets a Cast receiver go
 * and stops the service, so the notification goes. And no "resume" card is left in the quick settings once the notification is
 * closed or swiped away: Android makes that card for an app whose browser answers a request for recent media, so this one does not.
 */
class NotificationCloseTest {
    private val root: File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
    private fun code(path: String) = File(root, path).readText().replace("\r\n", "\n")
        .replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "").lines().joinToString("\n") { it.substringBefore("//") }
    private val service by lazy { code("app/src/main/java/com/cosmotune/music/playback/PlaybackService.kt") }
    private fun after(text: String, marker: String, length: Int): String {
        val at = text.indexOf(marker)
        assertTrue("missing: $marker", at >= 0)
        return text.substring(at, minOf(text.length, at + length))
    }

    @Test fun theCloseButtonIsACommandTheNotificationMaySend() {
        assertTrue("const val ACTION_CLOSE = \"com.cosmotune.music.action.CLOSE\"" in service)
        assertTrue(".add(closeCommand)" in after(service, "override fun onConnect(", 1200))
        val button = after(service, "NotificationButtons.Kind.CLOSE ->", 400)
        assertTrue("R.drawable.ic_notification_close" in button && ".setSessionCommand(closeCommand)" in button && "\"Close\"" in button)
        assertTrue(File(root, "app/src/main/res/drawable/ic_notification_close.xml").isFile)
    }

    @Test fun closingStopsLetsCastGoAndTakesTheNotificationAway() {
        assertTrue("ACTION_CLOSE -> closeFromNotification()" in service)
        val close = after(service, "private fun closeFromNotification()", 700)
        assertTrue("CastController.disconnect(resumeHere = false)" in close)
        // A paused player keeps its notification (Media3 shows one for any prepared player); a stopped one does not, when
        // the idle player is not shown.
        assertTrue("Close stops the players, so the notification can go", "eachPlayer { it.stop() }" in close)
        assertTrue("setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)" in close)
        assertTrue("stopSelf()" in close)
    }

    @Test fun playingAgainBringsBackTheNotificationForErrors() {
        // Only a Close hides an idle player: once it plays again, a stream that fails keeps its notification (to retry from).
        val listener = after(service, "override fun onPlaybackStateChanged(state: Int) {", 900)
        assertTrue("setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_AFTER_STOP_OR_ERROR)" in listener)
    }

    @Test fun noResumeCardIsOfferedToTheQuickSettings() {
        val root = after(service, "override fun onGetLibraryRoot(", 900)
        assertTrue("if (isRecent) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_NOT_SUPPORTED))" in root)
        assertFalse("MEDIA_RECENTS_ID else MEDIA_ROOT_ID" in root)
    }
}
