package com.cosmotune.ui.watch

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.cosmotune.podio.PodioPlaces
import com.cosmotune.podio.RadioStation
import com.cosmotune.podio.ui.PodioGlobe
import com.cosmotune.podio.ui.rememberGlobeView
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.*
import com.cosmotune.watch.Facet

/** Use the same offline vector globe as Podio. Its points here represent country capitals only. */
@Composable
internal fun LiveCountryGlobe(
    countries: List<Facet>, selected: String?, onSelect: (String) -> Unit,
    fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier,
) {
    val points = remember(countries) {
        countries.mapNotNull { country ->
            val code = if (country.id == "uk") "GB" else country.id.uppercase()
            val (lat, lon) = PodioPlaces.capital(code) ?: return@mapNotNull null
            RadioStation(country.id, country.name, "", countryCode = code, country = country.name,
                latitude = lat, longitude = lon)
        }.sortedBy { it.name }
    }
    if (points.isEmpty()) return
    val view = rememberGlobeView()
    var centre by remember(points) { mutableStateOf<String?>(null) }
    val current = countries.firstOrNull { it.id == centre }
    fun jump(point: RadioStation) {
        view.latitude = point.latitude!!.toFloat().coerceIn(-75f, 75f)
        view.longitude = point.longitude!!.toFloat()
        centre = point.id
    }
    LaunchedEffect(selected, points) {
        val home = selected ?: countries.firstOrNull { it.yours }?.id
        jump(points.firstOrNull { it.id == home } ?: points.first())
    }
    fun step(delta: Int) {
        val index = points.indexOfFirst { it.id == centre }.coerceAtLeast(0)
        jump(points[(index + delta + points.size) % points.size])
    }
    Column(modifier.testTag("live:country-globe").padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PodioGlobe(points, centre, { centred -> centre = centred.firstOrNull()?.id },
            Modifier.fillMaxWidth().height(214.dp).semantics { contentDescription = "Country globe" },
            view = view, imagery = false)
        // Touch is optional. Stepping through the same set of points works with arrows, Tab and a TV remote.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OrbitRoundButton(CosmoIcons.ChevronLeft, "Previous country", look.ink, { step(-1) }, size = 44.dp)
            OrbitRoundButton(Icons.Rounded.Remove, "Zoom out", look.ink, view::zoomOut, size = 44.dp)
            OrbitRoundButton(CosmoIcons.Plus, "Zoom in", look.ink, view::zoomIn, size = 44.dp)
            OrbitRoundButton(CosmoIcons.ChevronRight, "Next country", look.ink, { step(1) }, size = 44.dp)
        }
        if (current != null) {
            OrbitPillButton("${current.name} · ${current.count}", { onSelect(current.id) }, fonts, look,
                Modifier.fillMaxWidth().testTag("live:choose-globe-country"), primary = true)
        } else {
            Text("Move a country into the ring", color = look.dim, style = fonts.body, textAlign = TextAlign.Center)
        }
    }
}
