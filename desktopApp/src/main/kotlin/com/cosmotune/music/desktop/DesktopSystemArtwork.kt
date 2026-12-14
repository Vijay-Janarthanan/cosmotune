package com.cosmotune.music.desktop

import androidx.compose.ui.graphics.toAwtImage
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.security.MessageDigest
import javax.imageio.ImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The playing cover as a small JPEG on disk, for the media controls of Windows and Linux.
 *
 * They were handed the cover's own address and fetched it themselves. Windows reads no WebP, which YouTube serves for many covers,
 * follows no request that needs a login and says nothing when it fails: the card showed the title with no picture. Loaded by the
 * app's own image loader, whatever the player shows is what the system shows. (macOS is sent the picture itself, by
 * [DesktopMacMedia].)
 */
internal class DesktopSystemArtwork(
    private val folder: Path,
    private val load: suspend (String) -> BufferedImage?,
) {
    /** A `file:` address of the cover at [url], square; null when it cannot be loaded. The same cover is made once. */
    suspend fun file(url: String): String? = withContext(Dispatchers.IO) {
        val target = folder.resolve(name(url))
        if (Files.isRegularFile(target) && Files.size(target) > 0) {
            runCatching { Files.setLastModifiedTime(target, FileTime.fromMillis(System.currentTimeMillis())) }
            return@withContext target.toUri().toString()
        }
        try {
            val image = load(url) ?: return@withContext null
            Files.createDirectories(folder)
            // Whole before it has its name: the shell may open it the moment it is told about it.
            val partial = Files.createTempFile(folder, "cover", ".partial")
            try {
                if (!partial.toFile().outputStream().use { ImageIO.write(square(image), "jpg", it) }) return@withContext null
                Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(partial)
            }
            prune(target)
            target.toUri().toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun name(url: String): String =
        MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) } + ".jpg"

    private fun prune(newest: Path) {
        val covers = folder.toFile().listFiles { file -> file.extension == "jpg" }.orEmpty()
        covers.filter { it.name != newest.fileName.toString() }.sortedByDescending { it.lastModified() }.drop(KEPT - 1).forEach { it.delete() }
    }

    companion object {
        const val KEPT = 40
        const val SIDE = 544

        val shared by lazy {
            DesktopSystemArtwork(DesktopMediaCache.directory.resolveSibling("system-artwork")) { url ->
                // The size asked for first; a server that has only the picture as it is named is asked for that.
                (DesktopArtworkCache.load(url, SIDE) ?: DesktopArtworkCache.load(url, null))?.toAwtImage()
            }
        }

        /** The middle square of [image], at most [SIDE] wide, with nothing see-through left (JPEG has no transparency). */
        fun square(image: BufferedImage): BufferedImage {
            val cut = minOf(image.width, image.height)
            val side = minOf(cut, SIDE)
            val x = (image.width - cut) / 2
            val y = (image.height - cut) / 2
            return BufferedImage(side, side, BufferedImage.TYPE_INT_RGB).also { out ->
                val g = out.createGraphics()
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                g.drawImage(image, 0, 0, side, side, x, y, x + cut, y + cut, Color.BLACK, null)
                g.dispose()
            }
        }
    }
}
