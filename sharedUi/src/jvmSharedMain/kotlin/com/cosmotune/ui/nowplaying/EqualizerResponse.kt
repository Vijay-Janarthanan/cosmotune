package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cosmotune.music.playback.EqCurve
import com.cosmotune.music.playback.responseDb
import com.cosmotune.ui.orbit.nowRowFill
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.tabular
import kotlin.math.pow
import kotlin.math.roundToInt

/** What [curve] does to the sound, worked out from its filters over 20 Hz to 20 kHz (never a picture of the music playing). */
@Composable
fun EqualizerResponse(curve: EqCurve, sampleRate: Int = 44_100, modifier: Modifier = Modifier) {
    val rate = sampleRate.coerceAtLeast(8_000)
    val maximum = minOf(20_000f, rate * 0.49f)
    val response = remember(curve, rate) { FloatArray(160) { point ->
        curve.responseDb((20.0 * (maximum / 20.0).pow(point / 159.0)).toFloat(), rate)
    } }
    val look = orbitLook()
    val fonts = orbitFonts()
    val quiet = look.ink.copy(alpha = 0.76f)
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(nowRowFill(Color(0xFF1E5D50), look)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.fillMaxWidth().height(120.dp).semantics {
            contentDescription = "What the equaliser does to the sound, from 20 hertz to ${maximum.roundToInt()} hertz"
        }) {
            for (db in listOf(-12f, 0f, 12f)) {
                val y = size.height * (24f - db) / 48f
                drawLine(look.ink.copy(alpha = if (db == 0f) 0.2f else 0.09f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            val path = Path()
            response.forEachIndexed { i, db ->
                val x = size.width * i / response.lastIndex
                val y = size.height * (24f - db.coerceIn(-24f, 24f)) / 48f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val under = Path().apply { addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
            drawPath(under, Brush.verticalGradient(listOf(look.accent.copy(alpha = 0.34f), look.accent.copy(alpha = 0f))))
            drawPath(path, look.accent, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("20 Hz", style = fonts.label.tabular(), color = quiet)
            Text("Lowered by ${(-curve.preampDb).roundToInt()} dB to leave room", style = fonts.label.tabular(), color = quiet)
            Text("${(maximum / 1000f).roundToInt()} kHz", style = fonts.label.tabular(), color = quiet)
        }
    }
}
