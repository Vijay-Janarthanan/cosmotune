package com.cosmotune.music.playback

import android.media.AudioFormat
import com.cosmotune.music.data.settings.OutputPcmMode

/** Compare the source with the measured AudioTrack, never with advertised DAC maxima or an unverified offer. */
internal fun depthReduction(snapshot: AudioOutputStatus.Snapshot, losslessBits: Int?): String? {
    val bits = losslessBits?.takeIf { it > 16 } ?: return null
    if (snapshot.actualEncoding != AudioFormat.ENCODING_PCM_16BIT) return null
    val reason = when (snapshot.requestedPcmMode) {
        OutputPcmMode.PCM_16 -> "16-bit output is selected in Playback settings."
        OutputPcmMode.FLOAT_32 -> "Float output was requested, but Android opened a 16-bit AudioTrack."
    }
    return "$bits-bit source → 16-bit PCM. $reason"
}
