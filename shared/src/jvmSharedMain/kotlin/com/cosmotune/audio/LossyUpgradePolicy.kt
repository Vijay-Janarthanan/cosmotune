package com.cosmotune.audio

/**
 * Whether a lossy copy is worth swapping in over the lossy copy that is playing.
 *
 * Within one codec, bitrate compares directly. Across codecs a bigger number alone proves little, so
 * only a high-bitrate copy ([CROSS_CODEC_FLOOR_KBPS] or more, such as a catalogue's 320 kbps AAC)
 * replaces a copy at YouTube's usual ceiling ([CROSS_CODEC_PLAYING_MAX_KBPS] or less, such as its
 * ~160 kbps Opus), and still with the same minimum gain.
 */
object LossyUpgradePolicy {
    const val CROSS_CODEC_FLOOR_KBPS = 256
    const val CROSS_CODEC_PLAYING_MAX_KBPS = 192

    fun worthReplacing(candidateCodec: String?, candidateKbps: Int?, playingCodec: String?, playingKbps: Int?, minimumGainKbps: Int = 96): Boolean {
        val candidate = codecFamily(candidateCodec) ?: return false
        val playing = codecFamily(playingCodec) ?: return false
        if (candidateKbps == null || playingKbps == null || playingKbps <= 0) return false
        val enoughGain = candidateKbps.toLong() - playingKbps >= minimumGainKbps.coerceAtLeast(1)
        if (candidate == playing) return enoughGain
        return enoughGain && candidateKbps >= CROSS_CODEC_FLOOR_KBPS && playingKbps <= CROSS_CODEC_PLAYING_MAX_KBPS
    }

    private fun codecFamily(value: String?): String? {
        val codec = value?.lowercase(java.util.Locale.ROOT)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if ("opus" in codec) return "opus"
        if ("vorbis" in codec) return "vorbis"
        val name = codec.substringBefore(';').substringAfterLast('/').trim()
        return when (name) {
            "aac", "mp4a", "mp4a-latm", "mp4", "m4a" -> "aac"
            "mp3", "mpeg" -> "mp3"
            "opus", "vorbis" -> name
            else -> null
        }
    }
}
