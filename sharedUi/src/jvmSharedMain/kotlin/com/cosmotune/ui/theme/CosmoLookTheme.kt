package com.cosmotune.ui.theme

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.LocalPlatformContext
import com.cosmotune.theme.PaletteChoice
import com.cosmotune.ui.components.FocusModalityRoot
import com.cosmotune.ui.settings.rememberCosmoLookSettings
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The look's state, provided by every [CosmoLookTheme]; null only outside one (the TV's root, a window opened before its theme). */
val LocalCosmoShell = staticCompositionLocalOf<CosmoShellState?> { null }
val LocalCosmoColors = staticCompositionLocalOf<CosmoColors> { error("CosmoLookTheme is not installed") }
val LocalReducedMotion = staticCompositionLocalOf { false }
/** True under a [CosmoLookTheme]; [EnsureCosmoLook] reads it so a window opened outside the theme gets one of its own. */
val LocalCosmoLookInstalled = staticCompositionLocalOf { false }

/**
 * [content] under the Orbit look even when no [CosmoLookTheme] stands above it, such as a dialog a host opens before or outside
 * its theme (an update offer at launch, the TV's root): light or dark as the Material theme around it is (the TV's is dark),
 * rather than the "not installed" crash. Under a theme it adds nothing.
 */
@Composable
fun EnsureCosmoLook(content: @Composable () -> Unit) {
    if (LocalCosmoLookInstalled.current) {
        content()
    } else {
        val darkAround = MaterialTheme.colorScheme.background.luminance() < 0.5f
        CosmoLookTheme(dark = darkAround, legacy = { it() }, content = content)
    }
}

/**
 * The app theme: the Orbit look. [legacy] is the platform's Material theme call (CosmotuneTheme on the phone, the desktop
 * MaterialTheme); it is the base the look's Material scheme and type are made from ([toColorScheme] and [toMaterialTypography]
 * copy it), so every Material field the look does not set keeps the platform's value.
 *
 * Material widgets also take the look: the cover palette as the colour scheme ([toColorScheme]), the type, the corners and the
 * ripple ([toMaterialTypography], [CosmoMaterialShapes], [CosmoRipple]), and the ambient text colour as the content colour.
 *
 * [themeChoice] is where the platform keeps the theme the person chose (System, Light, Dark); the profile menus offer it through
 * [LocalThemeChoice], and a change made there or in Settings cross-fades ([ThemeChoiceRoot]). [dark] is what that choice resolves to.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CosmoLookTheme(
    dark: Boolean,
    legacy: @Composable (content: @Composable () -> Unit) -> Unit,
    themeChoice: ThemeChoiceHost? = null,
    content: @Composable () -> Unit,
) {
    val settings = rememberCosmoLookSettings()
    val shell = remember(settings) { CosmoShellState(settings, dark) }
    val reduced = rememberReducedMotion()
    PaletteFollower(shell, dark, reduced)
    // The theme choice for the chrome that changes it (the profile menus), and the cross-fade such a change goes through.
    ScaledToInterfaceSize(settings) {
    ThemeChoiceRoot(themeChoice, reduced) {
    legacy {
        val legacyScheme = MaterialTheme.colorScheme
        val legacyTypography = MaterialTheme.typography
        val target = shell.palette.target
        val type = rememberCosmoType()
        val scheme = remember(target, legacyScheme) { target.toColorScheme(legacyScheme) }
        MaterialTheme(
            colorScheme = scheme,
            typography = remember(type, legacyTypography) { type.toMaterialTypography(legacyTypography) },
            shapes = CosmoMaterialShapes,
        ) {
            // The box tells the focus rings whether the keyboard is in use.
            FocusModalityRoot(enabled = true) {
                CompositionLocalProvider(
                    LocalCosmoType provides type,
                    LocalCosmoShell provides shell,
                    LocalCosmoColors provides shell.colors,
                    LocalReducedMotion provides reduced,
                    LocalCosmoLookInstalled provides true,
                    // The ambient ground's text colour for an untinted icon or text; Material surfaces still set their own.
                    LocalContentColor provides Color(target.textPrimary),
                    LocalRippleConfiguration provides CosmoRipple,
                    content = content,
                )
            }
        }
    }
    }
    }
}

/** A native host uses the window scale to convert pixels to OS coordinates, even with interface zoom. */
val LocalWindowDensity = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.unit.Density?> { null }

/** Look and colours, Interface size: [content] drawn larger or smaller than the device's own scale. */
@Composable
private fun ScaledToInterfaceSize(settings: com.cosmotune.settings.CosmoLookSettings, content: @Composable () -> Unit) {
    val interfaceSize by settings.interfaceSize.collectAsState()
    val baseDensity = androidx.compose.ui.platform.LocalDensity.current
    val density = remember(baseDensity, interfaceSize) {
        if (interfaceSize == com.cosmotune.settings.InterfaceSize.DEFAULT) baseDensity
        else androidx.compose.ui.unit.Density(baseDensity.density * interfaceSize.scale, baseDensity.fontScale)
    }
    CompositionLocalProvider(
        LocalWindowDensity provides (LocalWindowDensity.current ?: baseDensity),
        androidx.compose.ui.platform.LocalDensity provides density,
        content = content,
    )
}

/**
 * How long a missing cover address is waited for before the app goes to the brand colours. A song's cover can lack its address
 * for a moment (a cover inside a WebDAV or SMB file is still being pulled out of it; the player is still connecting at launch;
 * the queue is changing), and sending the whole app to the brand colours and back, 700 ms each way, is a flicker.
 */
private const val COVER_GRACE_MS = 1_500L

/**
 * Keeps the palette on the cover that is playing. Its own scope: the cover reads recompose only this function, which draws
 * nothing, so a new song costs the old screens no recomposition.
 *
 * What it must not do is flicker (`PaletteChoice`): a cover still loading or failing keeps the colours on screen, a cover
 * address that is still being resolved is waited for ([COVER_GRACE_MS]) instead of sending the app to the brand colours and
 * back, and two tracks of one album that look alike do not re-theme. A fade that an early restart of the effect cut short is
 * always brought to its end. A change of the colour intensity (Settings > Appearance) loads the palette again at the new multiplier
 * and shows it as it is: the two palettes of one cover differ by less than the same-album settle threshold, which would keep the
 * old one. It drives [CosmoShellState.coverPalette] (Now Playing, the detail headers); the chrome's own palette is the fixed One
 * palette of the theme. The AMOLED setting and, with the colours not following the cover, Android 12's system accent (Material You) are part
 * of what the palette is made from, so a change of either loads it again.
 */
@Composable
private fun PaletteFollower(shell: CosmoShellState, dark: Boolean, reduced: Boolean) {
    val context = LocalPlatformContext.current
    val coverColours by shell.settings.coverColours.collectAsStateWithLifecycle()
    val intensityIndex by shell.settings.intensity.collectAsStateWithLifecycle()
    val intensity = com.cosmotune.design.Intensity.multiplier(intensityIndex)
    val amoled by shell.settings.amoled.collectAsStateWithLifecycle()
    // Material You: with the colours not following the cover, Android 12's system accent seeds the palette instead of the apricot.
    val systemSeed = rememberSystemAccentSeed()
    val brand = CosmoBrandPalettes.of(dark, amoled, if (coverColours) null else systemSeed)
    val url = shell.coverUrl
    val album = shell.coverAlbum
    val reducedNow by rememberUpdatedState(reduced)
    var showedCover by remember { mutableStateOf(false) }
    var lastAlbum by remember { mutableStateOf<String?>(null) }
    var shownIntensity by remember { mutableStateOf(intensity) }
    // Whether the palette on screen stands for "no cover" (the setting off, or nothing with a cover): the next cover is then
    // shown as it is, not held to the settle threshold against the stand-in it replaces.
    var showedMissing by remember { mutableStateOf(false) }
    LaunchedEffect(coverColours, dark, amoled, brand, url, intensity) {
        // No address yet: give it time, unless the palette on screen is the other theme's, which cannot wait.
        if (coverColours && url == null && shell.palette.targetDark == dark) delay(COVER_GRACE_MS)
        val missing = !coverColours || url == null
        val fresh = if (missing) null else CoverPaletteLoader.load(context, url!!, dark, amoled = amoled, intensity = intensity)
        val sameAlbum = album != null && album == lastAlbum
        // The intensity changed since the palette on screen was made: its twin for this cover is shown even though it is close.
        // After the stand-in (the setting turned on again, say) the cover is shown whatever it is close to: the system accent
        // standing in for a blue cover was kept, and the whole app stayed neutral with "Colours follow the cover" on.
        val next = if (fresh != null && (shownIntensity != intensity || showedMissing)) fresh
        else PaletteChoice.next(shell.palette.target, shell.palette.targetDark == dark, fresh, missing, brand, sameAlbum)
        if (fresh != null) shownIntensity = intensity
        // The first cover after launch snaps; after that every change fades. Both flags are set before the fade, which a
        // restart of this effect may cut short.
        // A theme flip is there at once: the app's own cross-fade ([ThemeChoiceRoot]) carries it, and text that changes in
        // composition would stand on a ground still fading from the other theme.
        val animate = showedCover && shell.palette.targetDark == dark
        if (fresh != null) showedCover = true
        lastAlbum = album
        showedMissing = missing || (showedMissing && fresh == null)
        // The whole app follows the cover too while "Colours follow the cover" is on and something has a cover; with nothing
        // playing, or the setting off, the chrome is the theme's neutral One palette. Both fade together.
        val chrome = if (missing) com.cosmotune.theme.OnePalette.of(dark, amoled) else next
        // The player's page is the dark one in both themes: in the light theme it has its own palette of the same cover.
        val player = when {
            next == null -> null
            dark -> next
            missing -> CosmoBrandPalettes.of(true, false, if (coverColours) null else systemSeed)
            else -> CoverPaletteLoader.load(context, url!!, true, intensity = intensity)
        }
        coroutineScope {
            launch { if (player != null) shell.coverPalette.show(player, true, reducedNow, animate) else shell.coverPalette.finishFade(reducedNow, animate) }
            launch { if (chrome != null) shell.palette.show(chrome, dark, reducedNow, animate) else shell.palette.finishFade(reducedNow, animate) }
        }
    }
    // A theme or AMOLED flip with the colours not following the cover: the One palette, at once.
    LaunchedEffect(coverColours, dark, amoled) {
        if (!coverColours) shell.palette.show(com.cosmotune.theme.OnePalette.of(dark, amoled), dark, reducedNow, animate = false)
    }
    val nextUrl = shell.nextCoverUrl
    LaunchedEffect(coverColours, dark, amoled, nextUrl, intensity) {
        // Warms the cache, so the next fade starts with the audio, not after the cover loads.
        if (coverColours && nextUrl != null) {
            CoverPaletteLoader.load(context, nextUrl, dark, amoled = amoled, intensity = intensity)
            if (!dark) CoverPaletteLoader.load(context, nextUrl, true, intensity = intensity)
            PlayerMeshes.load(context, nextUrl)
        }
    }
}
