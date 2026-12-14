package com.cosmotune.music.desktop

import java.awt.Color
import java.awt.image.BufferedImage
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSystemArtworkTest {
    private val folder = Files.createTempDirectory("system art")
    @AfterTest fun clean() { folder.toFile().deleteRecursively() }

    /** A wide picture: blue at its sides, red in its middle, see-through, as a WebP or PNG decodes. */
    private fun wide() = BufferedImage(1280, 720, BufferedImage.TYPE_INT_ARGB).apply {
        createGraphics().run { color = Color.BLUE; fillRect(0, 0, 1280, 720); color = Color.RED; fillRect(280, 0, 720, 720); dispose() }
    }

    @Test fun theSystemGetsASquareJpegOfTheMiddle() = runBlocking<Unit> {
        val uri = assertNotNull(DesktopSystemArtwork(folder) { wide() }.file("https://example.com/cover.webp"))
        assertTrue(uri.startsWith("file:///"), uri)
        val file = Path.of(URI(uri)).toFile()
        val bytes = file.readBytes()
        assertTrue(bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte(), "a JPEG")
        val image = ImageIO.read(file)
        assertEquals(544 to 544, image.width to image.height)
        for (x in listOf(4, 272, 539)) assertTrue(Color(image.getRGB(x, 272)).run { red > 200 && blue < 60 }, "red at $x")
    }

    @Test fun aCoverIsMadeOnceAndEachAddressHasItsOwn() = runBlocking<Unit> {
        var loads = 0
        val art = DesktopSystemArtwork(folder) { loads++; wide() }
        val first = art.file("https://example.com/a")
        assertEquals(first, art.file("https://example.com/a"))
        assertEquals(1, loads)
        assertNotEquals(first, art.file("https://example.com/b"))
    }

    @Test fun aCoverThatCannotBeLoadedIsAskedForAgainNextTime() = runBlocking<Unit> {
        var online = false
        val art = DesktopSystemArtwork(folder) { if (online) wide() else error("offline") }
        assertNull(art.file("https://example.com/a"))
        assertTrue(folder.toFile().list().orEmpty().isEmpty(), "nothing half made is left")
        online = true
        assertNotNull(art.file("https://example.com/a"))
    }

    @Test fun onlyTheLastFewAreKept() = runBlocking<Unit> {
        val small = BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB)
        val art = DesktopSystemArtwork(folder) { small }
        var last: String? = null
        repeat(DesktopSystemArtwork.KEPT + 5) { last = art.file("https://example.com/$it") }
        assertEquals(DesktopSystemArtwork.KEPT, folder.toFile().list().orEmpty().size)
        assertTrue(Files.exists(Path.of(URI(last!!))), "the newest is there")
    }
}
