package com.cosmotune.ui.theme

import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.cosmotune.theme.CoverColors
import com.cosmotune.theme.CoverPalette
import com.cosmotune.theme.CoverPaletteSpec
import com.cosmotune.theme.amoled as amoledSpec
import com.cosmotune.theme.layered
import com.cosmotune.music.data.model.ROW_ART_PX
import com.cosmotune.music.data.model.artworkAt
import com.cosmotune.music.ui.graphics.argbPixels
import com.cosmotune.music.ui.graphics.forPixelAccess
import com.cosmotune.music.ui.graphics.toImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The palette of a cover, once per cover: decoded at 64 px by Coil (through the same cache the rows use), read back as
 * pixels, and run through the engine on [Dispatchers.Default]. An LRU of 320 palettes (a long list's rows wear their covers' colours too), per theme and per intensity (Settings >
 * Appearance), keyed by the picture's URL (the picture at a URL does not change), so a track heard again, or fetched ahead as the
 * next one, costs nothing.
 */
internal object CoverPaletteLoader {
    private const val DECODE_PX = 64
    private const val CACHE_ENTRIES = 320

    // Reached from the main thread only (the follower's effects and the load below), so no lock.
    private val cache = object : LinkedHashMap<String, CoverColors>(0, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, CoverColors>) = size > CACHE_ENTRIES
    }

    /** The dark palette of [url] when it is already known, so a row that scrolls back wears its colour from its first frame. */
    fun known(url: String): CoverColors? = cache["d:1.0:$url"]

    /**
     * The palette of the cover at [url], or null when the picture could not be loaded. [intensity] is the setting's multiplier
     * (`Intensity.multiplier`: Calm 0.7, Balanced 1.0, Rich 1.25), which the engine applies to the chroma budget, the accent chroma and
     * their ceilings ([CoverPaletteSpec.forIntensity]). The grounds are the layered scheme (`layered`: near-neutral page, tonal
     * tiers, the cover kept for the accent); [amoled] puts the dark page on pure black. Main thread; the work runs on Default.
     */
    suspend fun load(context: PlatformContext, url: String, dark: Boolean, intensity: Double = 1.0, amoled: Boolean = false): CoverColors? {
        val black = amoled && dark
        val key = (if (dark) (if (black) "a:" else "d:") else "l:") + intensity + ":" + url
        cache[key]?.let { return it }
        val request = ImageRequest.Builder(context).data(url.artworkAt(ROW_ART_PX)).size(DECODE_PX).forPixelAccess().build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toImageBitmap() ?: return null
        val palette = withContext(Dispatchers.Default) {
            CoverPalette.fromPixels(bitmap.argbPixels(), bitmap.width, bitmap.height, dark = dark, spec = CoverPaletteSpec.forIntensity(intensity).layered().let { if (black) it.amoledSpec() else it })
        }
        cache[key] = palette
        return palette
    }
}
