package com.cosmotune.settings

import java.util.prefs.Preferences

/**
 * The desktop's [KeyValueStore] over one preferences node. `java.util.prefs` refuses a text longer than
 * [Preferences.MAX_VALUE_LENGTH] by throwing, on whichever thread was saving: a list that had grown past it (the songs heard lately)
 * stopped the audio thread halfway through a change of song, and the new song kept the old one's time. So a long text is kept in
 * numbered parts, and a save that fails is told to [onFailure] and never thrown: what the user set still holds until the app closes.
 */
class PreferencesStore(private val node: Preferences, private val onFailure: (String) -> Unit = failures) : KeyValueStore {
    override fun getBoolean(key: String, default: Boolean) = node.getBoolean(key, default)
    override fun putBoolean(key: String, value: Boolean) = saving(key) { node.putBoolean(key, value) }
    override fun getInt(key: String, default: Int) = node.getInt(key, default)
    override fun putInt(key: String, value: Int) = saving(key) { node.putInt(key, value) }

    override fun getString(key: String, default: String): String {
        val first = node.get(part(key, 0), null) ?: return node.get(key, default) ?: default
        return buildString {
            append(first)
            var index = 1
            while (true) append(node.get(part(key, index++), null) ?: break)
        }
    }

    override fun putString(key: String, value: String) = saving(key) {
        if (value.length <= PART) {
            node.put(key, value)
            dropParts(key, 0)
        } else {
            val parts = value.chunked(PART)
            parts.forEachIndexed { index, text -> node.put(part(key, index), text) }
            dropParts(key, parts.size)
            node.remove(key)
        }
    }

    private fun part(key: String, index: Int) = "$key.$index"

    private fun dropParts(key: String, from: Int) {
        var index = from
        while (node.get(part(key, index), null) != null) node.remove(part(key, index++))
    }

    private inline fun saving(key: String, write: () -> Unit) {
        try {
            write()
            runCatching { node.flush() }
        } catch (e: RuntimeException) {
            onFailure("settings: '$key' was not saved: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        /** Half the platform's limit, clear of it however the text is encoded on the way to the registry. */
        private const val PART = Preferences.MAX_VALUE_LENGTH / 2

        /** Where a failed save is written; the desktop points it at its log. */
        @Volatile var failures: (String) -> Unit = {}
    }
}
