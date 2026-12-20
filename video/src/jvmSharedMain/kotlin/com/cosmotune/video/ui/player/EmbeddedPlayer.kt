package com.cosmotune.video.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.cosmotune.video.player.EmbeddedPlayback
import com.cosmotune.video.player.EmbeddedPlayback.Command
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.VideoPlayback
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/** The platform owns one visible web view. The signed-out player uses only the public IFrame API. */
@Composable
internal expect fun EmbeddedYoutubeView(session: EmbeddedYoutubeSession, modifier: Modifier)

@Composable
fun EmbeddedYoutubePlayer(playback: VideoPlayback, modifier: Modifier = Modifier) {
    val state by playback.state.collectAsState()
    val host = state.embedded ?: return
    key(host) {
        val session = remember { EmbeddedYoutubeSession(host, state.muted, state.speed) }
        DisposableEffect(session) { onDispose { session.close() } }
        LaunchedEffect(session) { session.awaitReady() }
        EmbeddedYoutubeView(session, modifier.testTag("video:embedded"))
    }
}

/** Browser messages can only report status. Never expose a native object or an arbitrary script callback to the page. */
internal class EmbeddedYoutubeSession(
    private val host: EmbeddedPlayback,
    private val muted: Boolean,
    private val speed: Float,
) {
    private val ready = CompletableDeferred<Unit>()
    private val loading = CompletableDeferred<Unit>()
    private val prefix = "CosmotuneYT " + UUID.randomUUID() + " "
    @Volatile private var closed = false

    val scripts = host.commands.map { command ->
        val args = when (command) {
            Command.Toggle -> "'toggle'"
            Command.Pause -> "'pause'"
            Command.Replay -> "'replay'"
            is Command.Seek -> "'seek', " + command.ms / 1000.0
            is Command.Mute -> if (command.muted) "'mute'" else "'unmute'"
            is Command.Speed -> "'speed', " + command.rate
        }
        "window.cosmo && window.cosmo(" + args + ")"
    }

    suspend fun awaitReady() {
        // A precomposed frame may not yet be visible, and must not start a network request or a timeout.
        loading.await()
        if (withTimeoutOrNull(25_000) { ready.await() } == null) failed()
    }

    fun close() {
        if (closed) return
        closed = true
        host.detached()
    }
    fun failed(code: Int? = null) {
        if (closed) return
        closed = true
        ready.complete(Unit)
        host.failed(code)
    }

    fun onMessage(message: String) {
        if (closed || !message.startsWith(prefix) || message.length > 140) return
        val fields = message.substring(prefix.length).split(' ')
        when (fields.first()) {
            "error" -> failed(fields.getOrNull(1)?.toIntOrNull())
            "ready" -> {
                ready.complete(Unit)
                host.update(PlayerStatus.READY, false, -1, 0)
            }
            "state" -> {
                if (fields.size != 4) return
                val code = fields[1].toIntOrNull() ?: return
                val position = fields[2].toLongOrNull()?.takeIf { it in 0..MAX_TIME_MS } ?: return
                val duration = fields[3].toLongOrNull()?.takeIf { it in 0..MAX_TIME_MS } ?: return
                val status = when (code) {
                    0 -> PlayerStatus.ENDED
                    1, 2 -> PlayerStatus.READY
                    3 -> PlayerStatus.BUFFERING
                    else -> return
                }
                ready.complete(Unit)
                // The iframe can report zero during initial buffering before it has applied the resume offset.
                host.update(status, code == 1, if (code == 3 && position == 0L) -1 else position, duration)
            }
        }
    }

    fun html(origin: String): String {
        require(ORIGIN.matches(origin) && ID.matches(host.videoId))
        loading.complete(Unit)
        val widget = if (origin.startsWith("http://127.0.0.1:")) "widget_referrer:'https://com.cosmotune.app/'," else ""
        val rate = speed.takeIf { it.isFinite() && it in 0.25f..4f } ?: 1f
        return """
            <!doctype html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <meta name="referrer" content="strict-origin-when-cross-origin">
            <style>html,body,#player{display:block;margin:0;width:100%;height:100%;background:#000;border:0}</style>
            </head><body><div id="player"></div><script>
            let p, canPlay=false, pending=${host.playWhenReady};
            function send(data){console.log('${prefix}'+data)}
            function report(){
              if(!canPlay)return;
              const ms=t=>Math.max(0,Math.round((t||0)*1000));
              send('state '+p.getPlayerState()+' '+ms(p.getCurrentTime())+' '+ms(p.getDuration()));
            }
            window.cosmo=function(action,value){
              if(action==='pause')pending=false;
              if(!canPlay)return;
              if(action==='toggle')action=p.getPlayerState()===1?'pause':'play';
              switch(action){
                case 'play': if(!document.hidden)p.playVideo(); break;
                case 'pause': p.pauseVideo(); break;
                case 'forward': p.seekTo(p.getCurrentTime()+10,true); break;
                case 'back': p.seekTo(Math.max(0,p.getCurrentTime()-10),true); break;
                case 'seek': p.seekTo(value,true); break;
                case 'replay': p.seekTo(0,true); if(!document.hidden)p.playVideo(); break;
                case 'mute': p.mute(); break;
                case 'unmute': p.unMute(); break;
                case 'speed': p.setPlaybackRate(value); break;
              }
            };
            document.addEventListener('visibilitychange',()=>{if(document.hidden)window.cosmo('pause')});
            function onYouTubeIframeAPIReady(){
              p=new YT.Player('player',{width:'100%',height:'100%',videoId:'${host.videoId}',
                playerVars:{origin:'$origin',${widget}playsinline:1,controls:1,fs:0,autoplay:0,start:${host.positionMs / 1000}},
                events:{
                  onReady:()=>{
                    canPlay=true;send('ready');
                    if($muted)p.mute();
                    if($rate!==1)p.setPlaybackRate($rate);
                    if(pending&&!document.hidden)p.playVideo();
                  },
                  onError:e=>send('error '+e.data),
                  onStateChange:e=>{if(document.hidden&&e.data===1)p.pauseVideo();else report()}
                }});
            }
            setInterval(()=>{if(canPlay&&p.getPlayerState()===1)report()},1000);
            </script><script src="https://www.youtube.com/iframe_api" onerror="send('error')"></script></body></html>
        """.trimIndent()
    }

    private companion object {
        const val MAX_TIME_MS = 365L * 24 * 60 * 60 * 1000
        val ORIGIN = Regex("""https://[A-Za-z0-9._-]+|http://127\.0\.0\.1:[0-9]{1,5}""")
        val ID = Regex("[A-Za-z0-9_-]{11}")
    }
}
