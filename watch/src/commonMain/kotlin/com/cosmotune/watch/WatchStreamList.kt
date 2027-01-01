package com.cosmotune.watch

import com.cosmotune.watch.model.Container
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import kotlin.math.roundToLong

enum class WatchStreamSort(val label: String) {
    RECOMMENDED("Recommended"), QUALITY("Highest quality"), SIZE("Smallest file"),
}

/** Recommended keeps the resolver's ranking. The other sorts keep its order for ties and put missing data last. */
data class WatchStreamFilter(
    val quality: String? = null,
    val providerId: String? = null,
    val audioLanguage: String? = null,
    val subtitleLanguage: String? = null,
    val under4GB: Boolean = false,
    val sort: WatchStreamSort = WatchStreamSort.RECOMMENDED,
    val maxHeight: Int? = null,
    val providerOrder: List<String> = emptyList(),
) {
    val hasFilters: Boolean get() = quality != null || providerId != null || audioLanguage != null || subtitleLanguage != null || under4GB || maxHeight != null

    fun preferences() = WatchSourcePreferences(audioLanguage, maxHeight ?: when (quality) {
        "4K" -> 2160
        "8K" -> 4320
        else -> quality?.removeSuffix("p")?.toIntOrNull()
    }, subtitleLanguage, providerOrder)

    private fun matchesOtherFilters(stream: Stream): Boolean =
        (providerId == null || stream.source.pluginId == providerId) &&
            (maxHeight == null || (stream.height ?: 0) in 1..maxHeight) &&
            (!under4GB || (stream.sizeBytes ?: 0L) in 1L until (4L shl 30)) &&
            (audioLanguage == null || stream.watchAudioLanguages.any { LanguageCodes.same(it, audioLanguage) }) &&
            (subtitleLanguage == null || stream.watchSubtitleLanguages.any { LanguageCodes.same(it, subtitleLanguage) })

    /** Count a potential quality switch in one pass, retaining the resolver's order and empty choices. */
    fun qualityCounts(streams: List<Stream>): Map<String, Int> {
        val counts = linkedMapOf<String, Int>()
        for (stream in streams) {
            val label = stream.displayQuality
            counts[label] = counts.getOrDefault(label, 0) + if (matchesOtherFilters(stream)) 1 else 0
        }
        return counts
    }

    fun applyTo(streams: List<Stream>): List<Stream> {
        val matches = if (!hasFilters) streams else streams.filter { stream ->
            (quality == null || stream.displayQuality == quality) && matchesOtherFilters(stream)
        }
        return when (sort) {
            WatchStreamSort.RECOMMENDED -> if (providerOrder.isEmpty()) matches else matches.sortedBy {
                providerOrder.indexOf(it.source.pluginId).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE
            }
            WatchStreamSort.QUALITY -> matches.sortedByDescending { it.height?.takeIf { h -> h > 0 } ?: 0 }
            WatchStreamSort.SIZE -> matches.sortedBy { it.sizeBytes?.takeIf { bytes -> bytes > 0 } ?: Long.MAX_VALUE }
        }
    }

    companion object {
        fun qualities(streams: List<Stream>): List<String> = streams.map { it.displayQuality }.distinct()
        fun audioLanguages(streams: List<Stream>): List<String> = streams.flatMapTo(linkedSetOf()) { it.watchAudioLanguages }.toList()
        fun subtitleLanguages(streams: List<Stream>): List<String> = streams.flatMapTo(linkedSetOf()) { it.watchSubtitleLanguages }.toList()
    }
}

private val Stream.displayQuality: String get() = qualityBadge ?: "Unknown"
val Stream.watchQuality: String get() = when (qualityBadge) {
    "4K" -> "4K UHD"
    null -> "Quality unknown"
    else -> displayQuality
}

private val languageLabels = WatchLanguage.entries.associate { it.code to it.label } + mapOf(
    "nl" to "Dutch", "pl" to "Polish", "sv" to "Swedish", "pa" to "Punjabi", "gu" to "Gujarati",
    "or" to "Odia", "as" to "Assamese", "ur" to "Urdu",
)

/** Match language codes, region tags and names without guessing a copy's audio from the film's original language. */
fun watchLanguageLabel(raw: String): String? {
    val code = LanguageCodes.normalise(raw.replace('_', '-'))
    return when (code) {
        "", "und", "unknown", "zxx", "mul", "null", "n/a" -> null
        else -> languageLabels[code] ?: if (code.length <= 3) code.uppercase() else raw.trim()
    }
}

val Stream.watchAudioLanguages: List<String> get() =
    (audioLanguages + audioTracks.mapNotNull { it.language }).mapNotNull(::watchLanguageLabel).distinct()

val Stream.watchSubtitleLanguages: List<String> get() =
    (subtitles.map { it.language } + listOfNotNull(defaultSubtitleLanguage)).mapNotNull(::watchLanguageLabel).distinct()

val Stream.watchAudio: String get() {
    val languages = watchAudioLanguages.joinToString(" + ").ifEmpty { "Audio unknown" }
    val sound = audioChannels?.takeIf { it.isNotBlank() }
        ?: audioTracks.mapNotNull { it.channels }.filter { it > 0 }.distinct().joinToString(" / ") {
            when (it) { 1 -> "Mono"; 2 -> "Stereo"; else -> "$it channels" }
        }.ifEmpty { null }
    return listOfNotNull(languages, sound).joinToString(" · ")
}

val Stream.watchDelivery: String get() = when {
    isTorrent -> "Peer-to-peer"
    else -> when (protocol) {
        StreamProtocol.LOCAL_FILE -> "Local file"
        StreamProtocol.HLS -> "HLS"
        StreamProtocol.DASH -> "DASH"
        StreamProtocol.YOUTUBE -> "YouTube"
        StreamProtocol.PLEX_WEB -> "Plex player · Free with ads"
        StreamProtocol.EXTERNAL -> "Opens in your browser"
        StreamProtocol.PROGRESSIVE -> "Progressive stream"
    }
}

val Stream.watchVideo: String get() = listOfNotNull(
    height?.takeIf { it > 0 }?.let { "${it}p" }, threeD, hdr?.takeIf { it.isNotBlank() },
    videoCodec?.takeIf { it.isNotBlank() }?.uppercase(), container.takeUnless { it == Container.UNKNOWN }?.name,
).joinToString(" · ").ifBlank { "Not reported" }

val Stream.watchSize: String get() {
    val bytes = sizeBytes?.takeIf { it > 0 }
    return when {
        bytes == null -> "Size unknown"
        bytes >= (1L shl 30) -> {
            val tenths = (bytes.toDouble() * 10 / (1L shl 30)).roundToLong()
            "${tenths / 10}.${tenths % 10} GB"
        }
        bytes >= (1L shl 20) -> "${(bytes.toDouble() / (1L shl 20)).roundToLong()} MB"
        bytes >= 1024 -> "${(bytes.toDouble() / 1024).roundToLong()} KB"
        else -> "$bytes B"
    }
}

fun Stream.watchRuntime(playingDurationMs: Long? = null, titleRuntimeMin: Int? = null): String {
    val seconds = (playingDurationMs?.takeIf { it > 0 } ?: durationMs?.takeIf { it > 0 })?.div(1000)
    return when {
        isLive -> "Live"
        seconds != null -> {
            val minutes = seconds / 60
            val clock = "${(minutes % 60).toString().padStart(2, '0')}:${(seconds % 60).toString().padStart(2, '0')}"
            if (minutes >= 60) "${minutes / 60}:$clock" else clock
        }
        titleRuntimeMin != null && titleRuntimeMin > 0 -> "Title runtime ${titleRuntimeMin} min"
        else -> "Duration unknown"
    }
}

fun Stream.watchMetadata(playingDurationMs: Long? = null, titleRuntimeMin: Int? = null): String {
    if (!isPlayable) return "Opens in your browser"
    // The picture and sound the copy says it has: "HDR10 · HEVC · 5.1", where the add-on or server tells.
    val picture = listOfNotNull(threeD, hdr?.takeIf { it.isNotBlank() }, videoCodec?.takeIf { it.isNotBlank() }?.uppercase(), audioChannels?.takeIf { it.isNotBlank() })
        .filter { part -> !label.contains(part, ignoreCase = true) }
    return (listOf(watchSize, watchRuntime(playingDurationMs, titleRuntimeMin)) + picture).joinToString(" · ")
}

private val threeDRelease = Regex("(?i)(?<![a-z0-9])(3d|h-?sbs|h-?ou|half-?sbs|half-?ou|sbs3d|mvc)(?![a-z0-9])")

/** "3D" for a side-by-side, over-under or MVC copy, as its release name says (needs 3D glasses or a 3D screen); null otherwise. */
val Stream.threeD: String?
    get() = listOfNotNull(label, description, filename).joinToString(" ").let { text ->
        if (threeDRelease.containsMatchIn(text)) "3D" else null
    }

const val WATCH_SKIP_MS = 30_000L
