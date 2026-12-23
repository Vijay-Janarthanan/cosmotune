package com.cosmotune.settings

import java.util.prefs.AbstractPreferences
import java.util.prefs.Preferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A node in memory with the real class's own limits, so no test touches the registry. */
private class MemoryNode : AbstractPreferences(null, "") {
    val values = LinkedHashMap<String, String>()
    var broken = false
    override fun putSpi(key: String, value: String) { if (broken) throw IllegalStateException("refused"); values[key] = value }
    override fun getSpi(key: String): String? = values[key]
    override fun removeSpi(key: String) { values.remove(key) }
    override fun removeNodeSpi() = Unit
    override fun keysSpi(): Array<String> = values.keys.toTypedArray()
    override fun childrenNamesSpi(): Array<String> = emptyArray()
    override fun childSpi(name: String): AbstractPreferences = throw UnsupportedOperationException()
    override fun syncSpi() = Unit
    override fun flushSpi() = Unit
}

class PreferencesStoreTest {
    private val node = MemoryNode()
    private val failures = mutableListOf<String>()
    private val store = PreferencesStore(node) { failures += it }

    @Test fun everySongHeardLatelyIsRememberedAndNoneStopsTheChangeOfSong() {
        val settings = ExtrasSettings(store)
        // Each id and time is about 25 characters: the list passes the platform's limit near the 330th song.
        repeat(600) { settings.playingSongId = "song%07d".format(it) }
        assertEquals(emptyList(), failures)
        val saved = com.cosmotune.music.playback.FreshShuffle.decode(store.getString(node.values.keys.first { it.endsWith(".0") }.removeSuffix(".0"), ""))
        assertEquals(500, saved.size)
        assertEquals("song0000599", saved.keys.last())
    }

    @Test fun aLongTextIsReadBackWholeAndAShorterOneReplacesAllOfIt() {
        val long = "x".repeat(Preferences.MAX_VALUE_LENGTH * 3 + 7)
        assertFailsWith<IllegalArgumentException>("the platform refuses it whole") { node.put("list", long) }
        store.putString("list", long)
        assertEquals(long, store.getString("list", ""))
        store.putString("list", "y".repeat(5_000))
        assertEquals("y".repeat(5_000), store.getString("list", ""))
        store.putString("list", "short")
        assertEquals("short", store.getString("list", ""))
        assertEquals(setOf("list"), node.values.keys)
    }

    @Test fun aTextSavedByAnEarlierVersionIsStillRead() {
        node.put("list", "z".repeat(Preferences.MAX_VALUE_LENGTH))
        assertEquals(Preferences.MAX_VALUE_LENGTH, store.getString("list", "").length)
        assertEquals("none", store.getString("missing", "none"))
    }

    @Test fun aSaveThatFailsIsReportedAndNeverThrown() {
        node.broken = true
        store.putString("a", "text"); store.putBoolean("b", true); store.putInt("c", 3)
        assertEquals(3, failures.size)
        assertTrue(failures.none { "text" in it }, "the value itself is never written to the log")
    }
}
