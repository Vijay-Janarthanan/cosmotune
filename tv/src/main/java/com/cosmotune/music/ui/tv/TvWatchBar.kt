package com.cosmotune.music.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cosmotune.music.ui.tv.components.tvClick
import com.cosmotune.music.ui.tv.components.tvLift
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.music.ui.tv.theme.tvOrbitFonts
import com.cosmotune.music.ui.tv.theme.tvOrbitLook
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.ui.watch.WatchWordmark

internal val tvWatchTabs = listOf(WatchTab.HOME, WatchTab.FILMS, WatchTab.LIVE, WatchTab.MY_LIST)

internal fun tvWatchSelectedTab(tab: WatchTab): WatchTab = when (tab) {
    WatchTab.SERIES -> WatchTab.FILMS
    WatchTab.PLUGINS -> WatchTab.SETTINGS
    else -> tab
}

internal fun tvWatchTabLabel(tab: WatchTab): String = when (tab) {
    WatchTab.FILMS -> "Browse"
    WatchTab.SEARCH -> "Search films & TV"
    else -> tab.label
}

/** A single remote row over the backdrop. The wordmark returns to the app's other modes. */
@Composable
internal fun TvWatchBar(
    tabFocus: FocusRequester,
    contentFocus: FocusRequester,
    onHome: () -> Unit,
    onSettings: () -> Unit,
    live: @Composable () -> Unit,
    account: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tab by WatchNav.tab.collectAsState()
    val active = tvWatchSelectedTab(tab)
    var entering by remember { mutableStateOf<WatchTab?>(null) }
    val down = Modifier.focusProperties { this.down = contentFocus }
    fun forTab(item: WatchTab) = if (item == active) down.focusRequester(tabFocus) else down
    fun open(item: WatchTab) {
        entering = item
        if (item == WatchTab.SEARCH) WatchNav.tapSearch() else WatchNav.go(item)
    }
    // Wait for the selected tab to compose before handing the remote to its first action.
    LaunchedEffect(tab, entering) {
        if (entering != tab) return@LaunchedEffect
        withFrameNanos { }
        entering = null
        runCatching { contentFocus.requestFocus() }
    }

    Row(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.56f), Color.Transparent)))
            .padding(horizontal = TvDimensions.SafeMarginHorizontal, vertical = 8.dp)
            .focusRestorer(tabFocus).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val brand = remember { MutableInteractionSource() }
        WatchWordmark(
            tvOrbitFonts(), tvOrbitLook(),
            down.height(38.dp).tvLift(brand, CircleShape, ringGap = 3.dp)
                .tvClick(brand, onClick = onHome)
                .semantics { contentDescription = "Back to Cosmotune home" }
                .padding(horizontal = 4.dp),
        )
        live()
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tvWatchTabs.forEach { item ->
                TvWatchTab(item, item == active, forTab(item)) { open(item) }
            }
        }
        TvWatchTab(WatchTab.SEARCH, active == WatchTab.SEARCH, forTab(WatchTab.SEARCH), CosmoIcons.Search) { open(WatchTab.SEARCH) }
        TvWatchTab(WatchTab.DOWNLOADS, active == WatchTab.DOWNLOADS, forTab(WatchTab.DOWNLOADS), CosmoIcons.Download) { open(WatchTab.DOWNLOADS) }
        TvWatchTab(WatchTab.SETTINGS, active == WatchTab.SETTINGS, forTab(WatchTab.SETTINGS), CosmoIcons.Settings, onSettings)
        account()
    }
}

@Composable
private fun TvWatchTab(tab: WatchTab, active: Boolean, modifier: Modifier, icon: ImageVector? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val label = tvWatchTabLabel(tab)
    Box(
        modifier.height(34.dp)
            .tvLift(interaction, CircleShape, focusedScale = 1f, ringGap = 2.dp)
            .tvClick(interaction, onClick = onClick)
            .semantics { selected = active }
            .background(if (focused) TvGlass.FillSelected else Color.Transparent)
            .drawBehind {
                if (active) drawRoundRect(
                    TvGlass.Peach,
                    Offset(size.width * 0.25f, size.height - 3.dp.toPx()),
                    Size(size.width * 0.5f, 2.dp.toPx()), CornerRadius(2.dp.toPx()),
                )
            }
            .padding(horizontal = if (icon == null) 12.dp else 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon == null) Text(
            label, style = TvType.Body.copy(fontWeight = FontWeight.Bold),
            color = Color.White.copy(alpha = if (active || focused) 1f else 0.8f), maxLines = 1,
        ) else Icon(icon, label, Modifier.size(20.dp), tint = Color.White)
    }
}
