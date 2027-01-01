package com.cosmotune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.UiState
import com.cosmotune.theme.OnePalette
import com.cosmotune.ui.home.HomeMusicQueue
import com.cosmotune.ui.home.MusicHomeFocus
import com.cosmotune.ui.home.OrbitHome
import com.cosmotune.ui.theme.*
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
class MusicHomeInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun keyboardOpensAProviderChartEvenWhenItsPreviewFits() {
        val request = com.cosmotune.music.data.model.ProviderPage("test", "hash", "IN", "ta", "chart", "more")
        val chart = HomeShelf("Tamil chart", listOf(ShelfItem("Song", "Artist", null, "t", null)),
            sourceId = "sflx-test", sectionId = "chart", ranked = true, providerPage = request)
        var opened: HomeShelf? = null
        compose.setContent {
            val colors = remember { CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
                .newInstance(CosmoPaletteState(OnePalette.of(true), true)) }
            MaterialTheme {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(), LocalReducedMotion provides true) {
                    Box(Modifier.size(960.dp, 720.dp)) {
                        OrbitHome(UiState.Success(listOf(chart)), rememberLazyListState(),
                            onItemClick = { _, _ -> }, onRetry = {}, refreshing = false,
                            onRefresh = {}, pullState = rememberPullToRefreshState(), contentPadding = PaddingValues(),
                            onShowAll = { opened = it })
                    }
                }
            }
        }
        compose.onNodeWithText("Show all").requestFocus().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(chart, opened) }
    }

    @Test fun keyboardBackRestoresTheRecordEvenIfTheShelfReordered() {
        val open = mutableStateOf<String?>(null)
        val albums = mutableStateOf(List(12) { ShelfItem("Record $it", "Album", null, null, "MPRE$it") })
        val picks = HomeShelf("Quick picks", listOf(ShelfItem("First pick", "Artist", null, "song", null)))
        compose.setContent {
            val colors = remember { CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
                .newInstance(CosmoPaletteState(OnePalette.of(true), true)) }
            val state = rememberLazyListState()
            val focus = remember { MusicHomeFocus() }
            MaterialTheme {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(), LocalReducedMotion provides true) {
                    if (open.value == null) Box(Modifier.size(960.dp, 720.dp)) {
                        OrbitHome(UiState.Success(listOf(picks, HomeShelf("Albums", albums.value))), state,
                            onItemClick = { item, _ -> open.value = item.browseId }, onRetry = {}, refreshing = false,
                            onRefresh = {}, pullState = rememberPullToRefreshState(), contentPadding = PaddingValues(),
                            homeFocus = focus)
                    }
                }
            }
        }
        val record = compose.onNodeWithText("Record 1")
        record.requestFocus().performKeyInput { pressKey(Key.Enter) }
        record.assertDoesNotExist()
        compose.runOnIdle {
            assertEquals("MPRE1", open.value)
            albums.value = albums.value.reversed()
            open.value = null
        }
        record.assertIsDisplayed().assertIsFocused()
    }

    @Test fun previewTracksTheLiveQueueAndShowAllJumpsByPosition() {
        val width = mutableStateOf(390.dp)
        val current = mutableStateOf(1)
        val songs = List(6) { i ->
            val tier = when (i) {
                0, 1 -> QueueTier.CONTEXT
                2 -> QueueTier.USER_QUEUE
                else -> QueueTier.AUTOPLAY
            }
            Song("id-$i", "Song $i", "Artist $i", null, queueTier = tier)
        }
        compose.setContent {
            val colors = remember { CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
                .newInstance(CosmoPaletteState(OnePalette.of(true), true)) }
            MaterialTheme {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(), LocalReducedMotion provides true) {
                    Box(Modifier.size(width.value, 760.dp)) {
                        OrbitHome(
                            state = UiState.Success(emptyList()), listState = rememberLazyListState(),
                            onItemClick = { _, _ -> error("A queue jump must not start a station") },
                            onRetry = {}, refreshing = false, onRefresh = {},
                            pullState = rememberPullToRefreshState(), contentPadding = PaddingValues(0.dp),
                            currentSong = songs[current.value], onPlayPause = {}, isPlaying = true,
                            musicQueue = HomeMusicQueue.from(songs, current.value, false) { current.value = it },
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("Song 1").assertIsDisplayed()
        compose.onNodeWithText("Added by you").assertIsDisplayed()
        compose.onNodeWithText("Suggested").assertIsDisplayed()
        compose.onNodeWithTag("music:home:next:1").assertIsDisplayed()
        compose.onNodeWithTag("music:home:next:2").assertDoesNotExist()
        compose.runOnIdle { width.value = 960.dp }
        compose.onNodeWithTag("music:home:next:2").assertIsDisplayed()
        compose.onNodeWithTag("music:home:next:3").assertDoesNotExist()
        compose.onNodeWithText("Show all").performClick()
        compose.onNodeWithTag("music:home:queue:all").assertIsDisplayed()
        compose.onNodeWithTag("music:home:next:3").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(5, current.value) }
        compose.onNodeWithText("Up next").assertDoesNotExist()
    }
}
