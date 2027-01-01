package com.cosmotune.music.ui.tv

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.session.MediaController
import com.cosmotune.music.data.LocalMediaRepository
import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.model.SearchFilter
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.playback.LinkRequest
import com.cosmotune.music.playback.MusicLink
import com.cosmotune.music.playback.PlayerDeepLink
import com.cosmotune.music.playback.playSongs
import com.cosmotune.music.ui.MainViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Consume TvActivity intents only inside the unlocked shell. A page link never waits for audio. */
@Composable
internal fun TvMusicLinks(
    viewModel: MainViewModel,
    controller: MediaController?,
    navigation: TvNavigation<*>,
    external: (TvDestination) -> Unit,
    openDetail: TvOpenDetail,
    openPlayer: () -> Unit,
) {
    val context = LocalContext.current
    val player by PlayerDeepLink.pending.collectAsState()
    LaunchedEffect(player, controller) {
        if (player && controller != null) {
            if (controller.mediaItemCount > 0) openPlayer()
            PlayerDeepLink.handled()
        }
    }
    val pending by MusicLink.pending.collectAsState()
    LaunchedEffect(pending, controller) {
        val request = pending ?: return@LaunchedEffect
        fun failed() = Toast.makeText(context, "Couldn't open this link on TV", Toast.LENGTH_SHORT).show()
        fun search(term: String) {
            external(TvDestination.SEARCH)
            viewModel.searchFor(term)
        }
        val current = navigation.current()
        fun valid() = current() && MusicLink.pending.value == request
        try {
            when (request) {
                is LinkRequest.Page -> {
                    external(TvDestination.HOME)
                    openDetail(request.browseId, "", "", null, viewModel.browseTypeOf(request.browseId))
                }
                is LinkRequest.Search -> {
                    if (!request.play) search(request.query)
                    else {
                        val session = controller ?: return@LaunchedEffect
                        val top = YtMusicRepository.search(request.query, SearchFilter.SONGS).getOrNull()
                            ?.filterIsInstance<SearchResult.Track>()?.firstOrNull()?.song
                        if (valid()) {
                            if (top == null) search(request.query)
                            else {
                                session.playSongs(listOf(top), 0)
                                if (valid()) openPlayer()
                            }
                        }
                    }
                }
                is LinkRequest.Track, is LinkRequest.AudioFile -> {
                    val session = controller ?: return@LaunchedEffect
                    val song = if (request is LinkRequest.Track) YtMusicRepository.trackLinks(request.videoId).getOrNull()
                    else withContext(Dispatchers.IO) {
                        LocalMediaRepository.songForOpenedFile(context, (request as LinkRequest.AudioFile).uri)
                    }
                    if (valid()) {
                        if (song == null) failed()
                        else {
                            session.playSongs(listOf(song), 0, (request as? LinkRequest.Track)?.positionMs ?: 0L)
                            if (valid()) openPlayer()
                        }
                    }
                }
                LinkRequest.Resume -> {
                    val session = controller ?: return@LaunchedEffect
                    if (session.mediaItemCount > 0) session.play()
                }
                is LinkRequest.ImportPlaylist, is LinkRequest.SignInComputer -> failed()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (valid()) failed()
        }
        MusicLink.handled(request)
    }
}
