package com.cosmotune.audio

import com.cosmotune.music.playback.EqCurve
import com.cosmotune.music.playback.manualCurve
import com.cosmotune.music.playback.responseDb
import com.cosmotune.music.playback.withFullHeadroom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.log10
import kotlin.math.pow

/** Temporary curves for one confirmed route. No system volume, user EQ, balance or profile writes. */
object HeadphoneComparison {
    data class Pairing(val route: String, val label: String, val flat: EqCurve, val fitted: EqCurve)
    data class Session(val pairing: Pairing, val fitted: Boolean) {
        val curve get() = if (fitted) pairing.fitted else pairing.flat
    }

    private val active = MutableStateFlow<Session?>(null)
    val current = active.asStateFlow()

    /** Only the unedited catalogue measurement for the exact model can start a comparison. */
    fun match(route: String, label: String, rate: Int): Pairing? {
        if (route.isBlank()) return null
        val item = HeadphoneEq.presets.singleOrNull { it.label == label && it.author.isNotBlank() } ?: return null
        val eq = runCatching {
            HeadphoneEq.importCurve(item.text, item.label, HeadphoneEq.CATALOGUE_SOURCE, item.author).first
        }.getOrNull() ?: return null
        val fitted = manualCurve(eq.bands).withFullHeadroom()
        // Equal power per octave (pink reference), evaluated through the engine's actual filters.
        // Attenuate only the louder side. This is an estimate, not a microphone measurement.
        val delta = referenceDb(fitted, rate)
        return Pairing(route, item.label,
            EqCurve(EqCurve.FLAT.gainsDb, EqCurve.FLAT.qs, minOf(0f, delta)),
            EqCurve(fitted.gainsDb, fitted.qs, fitted.preampDb - maxOf(0f, delta)))
    }

    internal fun referenceDb(curve: EqCurve, rate: Int): Float {
        val sampleRate = rate.takeIf { it >= 8_000 } ?: 48_000
        val ratio = minOf(20_000.0, sampleRate * 0.45) / 20.0
        val energy = (0..240).sumOf { i ->
            val hz = (20 * ratio.pow(i / 240.0)).toFloat()
            10.0.pow(curve.responseDb(hz, sampleRate) / 10.0)
        }
        return (10 * log10(energy / 241)).toFloat()
    }

    fun listen(pair: Pairing, fitted: Boolean) {
        if (!com.cosmotune.settings.Extras.settings.pureAudio.value) active.value = Session(pair, fitted)
    }
    fun stop() { active.value = null }
    fun outputChanged(route: String?) {
        val session = active.value ?: return
        if (session.pairing.route != route) active.compareAndSet(session, null)
    }
}
