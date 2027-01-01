package com.cosmotune.music.data.recommendations

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class DiscoveryLead(val label: String) {
    PERSONAL("Personal mixes"), REGIONAL("Regional music"), FOLLOWING("Followed artists")
}

@Serializable
data class DiscoveryRegion(
    val country: String = Locale.getDefault().country.ifBlank { "IN" },
    val musicLanguage: String = "",
    val lead: DiscoveryLead = DiscoveryLead.PERSONAL,
) {
    fun validated(): DiscoveryRegion = apply {
        require(country == "ZZ" || country in Locale.getISOCountries()) { "Choose a country or Global" }
        require(musicLanguage.isEmpty() || musicLanguage.matches(Regex("[a-z]{2,3}(?:-[A-Za-z0-9]{2,8})?"))) { "Choose a music language" }
    }
    val countryLabel: String get() = if (country == "ZZ") "Global" else Locale.Builder().setRegion(country).build().getDisplayCountry(Locale.ENGLISH)
    val languageLabel: String get() = if (musicLanguage.isEmpty()) "Any language" else Locale.forLanguageTag(musicLanguage).getDisplayLanguage(Locale.ENGLISH)
}

/** One explicit catalogue edit. The identity links an undo to the exact queue substitutions it can reverse. */
class DiscoveryChange internal constructor(
    val previous: DiscoveryRegion,
    val region: DiscoveryRegion,
    internal val undoOf: DiscoveryChange? = null,
) {
    val label: String get() = if (previous.country != region.country) "Region changed" else "Language changed"
}

/** Music discovery preferences are independent of interface language and source credentials. */
object DiscoveryPreferences {
    val countries = listOf("IN" to "India", "ZZ" to "Global", "US" to "United States", "GB" to "United Kingdom")
    val languages = listOf("" to "All languages", "en" to "English", "hi" to "Hindi", "ta" to "Tamil",
        "te" to "Telugu", "ml" to "Malayalam", "kn" to "Kannada", "mr" to "Marathi", "bn" to "Bengali",
        "pa" to "Punjabi", "gu" to "Gujarati", "or" to "Odia", "as" to "Assamese")
    private val json = Json { ignoreUnknownKeys = true }
    private val mutable = MutableStateFlow(DiscoveryRegion())
    val state = mutable.asStateFlow()
    // Only explicit changes should refresh a live queue. Reading disk on startup must leave restored tracks alone.
    private val changed = MutableSharedFlow<DiscoveryChange>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val catalogueChanges = changed.asSharedFlow()
    private val lastEdit = MutableStateFlow<DiscoveryChange?>(null)
    val undoable = lastEdit.asStateFlow()
    private var file: File? = null
    private var readable = true

    @Synchronized fun configure(path: File) {
        if (file == path) return
        file = path
        lastEdit.value = null
        readable = true
        mutable.value = if (!path.exists()) DiscoveryRegion() else try {
            require(path.length() <= 16_384)
            json.decodeFromString<DiscoveryRegion>(path.readText()).validated()
        } catch (_: Exception) { readable = false; DiscoveryRegion() }
    }

    /** Called on IO; publish only after the preference is safely saved. */
    @Synchronized fun save(value: DiscoveryRegion) = persist(value)

    /** A later "Show first" choice is independent of the catalogue and survives Undo. */
    @Synchronized fun undo(change: DiscoveryChange) {
        if (lastEdit.value !== change) return
        persist(change.previous.copy(lead = mutable.value.lead), change)
    }

    private fun persist(value: DiscoveryRegion, undoOf: DiscoveryChange? = null) {
        value.validated()
        val destination = file
        if (destination != null) {
            check(readable) { "Existing discovery preferences could not be read" }
            val parent = requireNotNull(destination.absoluteFile.parentFile)
            parent.mkdirs()
            val staged = File.createTempFile("discovery-", ".tmp", parent)
            try {
                staged.writeText(json.encodeToString(value))
                Files.move(staged.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally { staged.delete() }
        }
        val previous = mutable.value
        mutable.value = value
        if (previous.musicLanguage != value.musicLanguage || previous.country != value.country) {
            val change = DiscoveryChange(previous, value, undoOf)
            lastEdit.value = change.takeIf { undoOf == null }
            changed.tryEmit(change)
        }
    }
}
