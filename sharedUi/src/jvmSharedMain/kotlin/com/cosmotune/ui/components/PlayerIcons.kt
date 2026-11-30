package com.cosmotune.ui.components

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

private fun playerIcon(name: String, block: IconBuilder.() -> Unit): Lazy<ImageVector> = lazy {
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).also { IconBuilder(it).block() }.build()
}

/** The icons of the controls on the picture (the player-controls board), drawn like [CosmoIcons]. */
object PlayerIcons {
    val FullScreen by playerIcon("player-full") { stroke("M4.5 9V4.5H9"); stroke("M15 4.5h4.5V9"); stroke("M19.5 15v4.5H15"); stroke("M9 19.5H4.5V15") }
    val FullScreenExit by playerIcon("player-full-exit") { stroke("M9 4.5V9H4.5"); stroke("M15 4.5V9h4.5"); stroke("M19.5 15H15v4.5"); stroke("M4.5 15H9v4.5") }
    val Captions by playerIcon("player-cc") {
        rect(3f, 5f, 18f, 14f, 3f)
        stroke("M10.5 10.2a2 2 0 1 0 0 3.6"); stroke("M16.5 10.2a2 2 0 1 0 0 3.6")
    }
    val Lock by playerIcon("player-lock") { rect(5f, 10.5f, 14f, 9.5f, 2.5f); stroke("M8 10.5V8a4 4 0 0 1 8 0v2.5") }
    val LockOpen by playerIcon("player-lock-open") { rect(5f, 10.5f, 14f, 9.5f, 2.5f); stroke("M8 10.5V8a4 4 0 0 1 7.6-1.7") }
    val VolumeOff by playerIcon("player-volume-off") { stroke("M4 9.6h3.2L11.5 6v12l-4.3-3.6H4z"); stroke("m15.5 9.5 5 5"); stroke("m20.5 9.5-5 5") }
    val Theatre by playerIcon("player-theatre") { rect(2.5f, 7f, 19f, 10f, 2f) }
    val Episodes by playerIcon("player-episodes") { stroke("M4 6h16"); stroke("M4 12h16"); stroke("M4 18h10") }
}
