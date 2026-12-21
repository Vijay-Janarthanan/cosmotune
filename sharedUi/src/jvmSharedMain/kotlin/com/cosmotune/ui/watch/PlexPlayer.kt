package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.music.ui.player.PlayerBackHandler
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.watch.WatchPlayer
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.WatchPlayerStatus
import com.cosmotune.watch.model.PlexWeb
import com.cosmotune.watch.model.Stream
import kotlinx.coroutines.delay

/** A single top-level Plex page. No account bridge, cookies, stream addresses or add-on scripts are exchanged. */
internal class PlexSurface(val stream: Stream, private val player: WatchPlayer) {
    init { require(PlexWeb.accepts(stream)) }
    var evaluate: ((String) -> Unit)? = null
    var muted by mutableStateOf(true)
        private set
    var ready by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var last = ""
    private var closed = false

    fun report(value: String) {
        if (closed || value == last) return
        val status = when (value) {
            "playing", "silent" -> WatchPlayerStatus.PLAYING
            "paused", "pausedMuted" -> WatchPlayerStatus.PAUSED
            "error" -> WatchPlayerStatus.ERROR
            else -> return
        }
        last = value
        failed = status == WatchPlayerStatus.ERROR
        ready = !failed
        muted = value == "silent" || value == "pausedMuted"
        player.plexPlayback(stream, status)
    }

    fun close() {
        closed = true
        evaluate = null
    }

    // Observe only transport state. Plex controls source choice, adverts and regional availability.
    fun control(action: String = "state") {
        val command = when (action) {
            "pause" -> "videos.forEach(function(v){v.pause()});"
            "toggle" -> "if(v.paused){v.play()}else{v.pause()}"
            "sound" -> "var b=document.querySelector('[aria-label='+(v.muted?'Unmute':'Mute')+']');if(b)b.click();else v.muted=!v.muted;"
            "back", "forward" -> {
                if (stream.isLive) return
                // Never seek a separate ad element or seek behind an active ad.
                val delta = if (action == "back") "-30" else "+30"
                "if(v===videos[0] && isFinite(v.duration) && v.seekable.length) v.currentTime=Math.max(0,Math.min(v.duration,v.currentTime$delta));"
            }
            else -> ""
        }
        evaluate?.invoke("""(function(){
          if(location.origin!=='https://watch.plex.tv')return;
          var videos=Array.from(document.querySelectorAll('video'));
          var v=videos.find(function(x){return !x.paused && x.readyState>0}) || videos[0];
          if(!v)return;
          $command
          if(v.error){console.log('CosmoPlex error');return;}
          if(v.readyState>0)console.log('CosmoPlex '+(v.paused?(v.muted?'pausedMuted':'paused'):(v.muted?'silent':'playing')));
        })()""")
    }
}

@Composable internal expect fun PlexWebView(surface: PlexSurface, visible: Boolean, modifier: Modifier)

/** Shared by Android, desktop and the D-pad TV player. Controls sit outside the web surface. */
@Composable
fun PlexPlayerPage(state: WatchPlayerState, player: WatchPlayer, modifier: Modifier = Modifier) {
    val stream = state.stream?.takeIf(PlexWeb::accepts) ?: return
    val fonts = orbitFonts()
    val tv = LocalWatchTv.current
    val uri = LocalUriHandler.current
    var sources by remember(stream.url) { mutableStateOf(false) }
    var retry by remember(stream.url) { mutableIntStateOf(0) }
    var noBrowser by remember(stream.url) { mutableStateOf(false) }
    var expanded by remember(stream.url) { mutableStateOf(false) }
    val surface = remember(player, stream, retry) { PlexSurface(stream, player) }
    val focus = remember { FocusRequester() }
    val playing = state.status == WatchPlayerStatus.PLAYING
    DisposableEffect(surface) { onDispose { surface.close() } }
    LaunchedEffect(surface) {
        repeat(35) {
            delay(1000)
            if (surface.ready || surface.failed) return@LaunchedEffect
        }
        if (!surface.ready) surface.report("error")
    }
    LaunchedEffect(surface, sources) {
        if (sources) surface.control("pause")
        else while (true) {
            surface.control()
            delay(800)
        }
    }
    PlayerBackHandler(enabled = !sources) {
        if (expanded) expanded = false else WatchNav.back()
    }
    LaunchedEffect(tv, sources, expanded) {
        if (tv && !sources && !expanded) focus.requestFocus()
    }
    Column(modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing)
        .testTag("watch:plex").onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || sources) false else when (event.key) {
                Key.MediaPlayPause, Key.Spacebar -> { surface.control("toggle"); true }
                Key.Escape -> { if (expanded) expanded = false else WatchNav.back(); true }
                else -> false
            }
        }) {
        if (!expanded) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SourcePill(null, CosmoIcons.ArrowLeft, fonts, ON_ART, label = "Back") { WatchNav.back() }
            Text(state.summary?.name ?: stream.label, Modifier.weight(1f), color = Color.White, style = fonts.title,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            SourcePill("Sources", null, fonts, ON_ART) { sources = true }
        }
        key(surface) {
            PlexWebView(surface, !sources, Modifier.fillMaxWidth().weight(1f))
        }
        if (!expanded || surface.failed) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 520.dp && !surface.failed
            val sound = if (surface.muted) "Unmute" else "Mute"
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (surface.failed) {
                    Text("Plex couldn’t start this video.", color = Color.White, style = fonts.body)
                    SourcePill("Retry", CosmoIcons.Replay, fonts, ON_ART, Modifier.focusRequester(focus)) { retry++ }
                } else {
                    SourcePill(null, if (playing) CosmoIcons.Pause else CosmoIcons.Play, fonts, ON_ART,
                        Modifier.focusRequester(focus), label = if (playing) "Pause" else "Play") { surface.control("toggle") }
                    SourcePill(sound.takeUnless { compact }, if (surface.muted) CosmoIcons.Muted else CosmoIcons.Volume,
                        fonts, ON_ART, label = sound.takeIf { compact }) { surface.control("sound") }
                    if (!stream.isLive) {
                        SourcePill(null, CosmoIcons.Replay30, fonts, ON_ART, label = "Back 30 seconds") { surface.control("back") }
                        SourcePill(null, CosmoIcons.Forward30, fonts, ON_ART, label = "Forward 30 seconds") { surface.control("forward") }
                    }
                    SourcePill(null, CosmoIcons.Expand, fonts, ON_ART, label = "Expand player") { expanded = true }
                }
                SourcePill("Open in browser".takeUnless { compact }, CosmoIcons.OpenExternal, fonts, ON_ART,
                    label = "Open in browser".takeIf { compact }) {
                    surface.control("pause")
                    noBrowser = runCatching { uri.openUri(stream.url) }.isFailure
                }
                if (noBrowser) Text("No browser available", color = Color.White, style = fonts.body)
            }
        } else {
            SourcePill("Exit full screen", CosmoIcons.ChevronDown, fonts, ON_ART, Modifier.align(Alignment.CenterHorizontally)) {
                expanded = false
            }
        }
    }
    WatchSourcesMenu(sources, { sources = false }, state, fonts, ON_ART, player::switchStream, player::retrySources)
}
