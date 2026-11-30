package com.cosmotune.music.data.ytsync

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A playlist on a made-up YouTube Music: rows keep their order, every write is logged. */
private class FakeRemote(var name: String, ids: List<String>, var failRead: Boolean = false, var failWrite: Boolean = false) : MirrorRemote {
    var rows = ids.mapIndexed { i, id -> RemoteRow(id, "row-$id-$i") }.toMutableList()
    val log = mutableListOf<String>()
    private var minted = 100
    override suspend fun rows(): List<RemoteRow> { if (failRead) error("offline"); return rows.toList() }
    override suspend fun title(): String? = name
    override suspend fun add(videoIds: List<String>): Map<String, String> {
        if (failWrite) error("refused")
        log += "add:${videoIds.joinToString(",")}"
        return videoIds.associateWith { id -> RemoteRow(id, "row-${minted++}").also { rows += it }.setVideoId }
    }
    override suspend fun remove(rows: List<RemoteRow>) {
        if (failWrite) error("refused")
        log += "remove:${rows.joinToString(",") { it.videoId }}"
        this.rows.removeAll(rows.toSet())
    }
    override suspend fun reorder(current: List<String>, target: List<String>) {
        if (failWrite) error("refused")
        log += "reorder:${target.size}"
        val byRow = rows.associateBy { it.setVideoId }
        rows = target.map { byRow.getValue(it) }.toMutableList()
    }
    override suspend fun rename(title: String) {
        if (failWrite) error("refused")
        log += "rename:$title"
        name = title
    }
    val ids get() = rows.map { it.videoId }
}

class PlaylistMirrorTest {
    private val base = MirrorBase("Evening drive", listOf("a", "b", "c", "d"))

    // ---- the merge --------------------------------------------------------------------------------------------------------------

    @Test fun nothingChangedChangesNothing() {
        val m = PlaylistMirrorMerge.merge(base, MirrorSide(base.title, base.ids), MirrorSide(base.title, base.ids))
        assertEquals(MirrorMerge(base.title, base.ids), m)
    }

    @Test fun additionsFromBothSidesArriveOnBoth() {
        val m = PlaylistMirrorMerge.merge(base, MirrorSide(base.title, listOf("a", "b", "x", "c", "d"), 10), MirrorSide(base.title, listOf("a", "b", "c", "d", "y"), 5))
        assertEquals(listOf("a", "b", "x", "c", "d", "y"), m.ids)
    }

    @Test fun aRemovalOnEitherSideRemovesOnBoth() {
        val m = PlaylistMirrorMerge.merge(base, MirrorSide(base.title, listOf("a", "c", "d"), 10), MirrorSide(base.title, listOf("a", "b", "c"), 5))
        assertEquals(listOf("a", "c"), m.ids)
    }

    @Test fun theSideChangedLastDecidesTheOrder() {
        val local = MirrorSide(base.title, listOf("d", "c", "b", "a"), 50)
        val remote = MirrorSide(base.title, listOf("b", "a", "c", "d"), 90)
        assertEquals(listOf("b", "a", "c", "d"), PlaylistMirrorMerge.merge(base, local, remote).ids)
        assertEquals(listOf("d", "c", "b", "a"), PlaylistMirrorMerge.merge(base, local.copy(changedAtMs = 99), remote).ids)
    }

    @Test fun anAddedSongKeepsItsPlaceAgainstTheWinningOrder() {
        val local = MirrorSide(base.title, listOf("x", "a", "b", "c", "d"), 10)
        val remote = MirrorSide(base.title, listOf("d", "c", "b", "a"), 90)
        assertEquals(listOf("x", "d", "c", "b", "a"), PlaylistMirrorMerge.merge(base, local, remote).ids)
    }

    @Test fun aRenameOnOneSideIsKeptAndTheLaterRenameWinsWhenBothRenamed() {
        assertEquals("Night drive", PlaylistMirrorMerge.merge(base, MirrorSide("Night drive", base.ids, 5), MirrorSide(base.title, base.ids)).title)
        assertEquals("Late", PlaylistMirrorMerge.merge(base, MirrorSide("Early", base.ids, 5), MirrorSide("Late", base.ids, 9)).title)
    }

    @Test fun repeatsFoldIntoTheirFirstPlace() {
        val m = PlaylistMirrorMerge.merge(base, MirrorSide(base.title, listOf("a", "a", "b", "c", "d"), 1), MirrorSide(base.title, base.ids))
        assertEquals(listOf("a", "b", "c", "d"), m.ids)
    }

    // ---- the sync against a fake remote --------------------------------------------------------------------------------------

    @Test fun anUntouchedPlaylistWritesNothing() = runBlocking {
        val remote = FakeRemote(base.title, base.ids)
        val r = PlaylistMirror.sync(base, MirrorSide(base.title, base.ids), remote, 1000)
        assertTrue(remote.log.isEmpty())
        assertEquals(base, r.base)
        assertTrue(!r.localChanged && !r.remoteChanged)
    }

    @Test fun deviceEditsGoUp() = runBlocking {
        val remote = FakeRemote(base.title, base.ids)
        val r = PlaylistMirror.sync(base, MirrorSide("Night drive", listOf("a", "c", "d", "e"), 500), remote, 1000)
        assertEquals(listOf("a", "c", "d", "e"), remote.ids)
        assertEquals("Night drive", remote.name)
        assertEquals(MirrorBase("Night drive", listOf("a", "c", "d", "e")), r.base)
        assertTrue(r.remoteChanged && !r.localChanged)
    }

    @Test fun editsMadeOnYouTubeMusicComeDown() = runBlocking {
        val remote = FakeRemote("Renamed there", listOf("d", "a", "b", "z"))
        val r = PlaylistMirror.sync(base, MirrorSide(base.title, base.ids), remote, 1000)
        assertEquals(listOf("d", "a", "b", "z"), r.ids)
        assertEquals("Renamed there", r.title)
        assertTrue(r.localChanged && !r.remoteChanged)
        assertTrue(remote.log.isEmpty())
    }

    @Test fun bothSidesChangedMeetsInTheMiddle() = runBlocking {
        val remote = FakeRemote(base.title, listOf("a", "b", "c", "d", "y"))
        val r = PlaylistMirror.sync(base, MirrorSide(base.title, listOf("a", "c", "d", "x"), 500), remote, 1000)
        assertEquals(listOf("a", "c", "d", "x", "y"), r.ids)
        assertEquals(r.ids, remote.ids)
        assertTrue(r.localChanged && r.remoteChanged)
    }

    @Test fun theRemoteOrderIsRewrittenWhenTheDeviceReorderedLast() = runBlocking {
        val remote = FakeRemote(base.title, base.ids)
        val r = PlaylistMirror.sync(base, MirrorSide(base.title, listOf("d", "c", "b", "a"), 500), remote, 1000)
        assertEquals(listOf("d", "c", "b", "a"), remote.ids)
        assertNotNull(remote.log.firstOrNull { it.startsWith("reorder") })
        assertEquals(listOf("d", "c", "b", "a"), r.ids)
    }

    @Test fun anUnreadableRemoteChangesNothingAndSaysSo() {
        val remote = FakeRemote(base.title, base.ids, failRead = true)
        assertFailsWith<IllegalStateException> { runBlocking { PlaylistMirror.sync(base, MirrorSide(base.title, listOf("a"), 5), remote, 1000) } }
        assertTrue(remote.log.isEmpty())
    }

    @Test fun aRefusedWriteReachesTheCallerSoTheAgreedCopyStays() {
        val remote = FakeRemote(base.title, base.ids, failWrite = true)
        assertFailsWith<IllegalStateException> { runBlocking { PlaylistMirror.sync(base, MirrorSide(base.title, listOf("a", "b"), 5), remote, 1000) } }
    }

    @Test fun aSuddenlyEmptyRemoteIsNotReadAsEverythingRemoved() = runBlocking {
        val big = MirrorBase("Big", (1..8).map { "v$it" })
        val remote = FakeRemote("Big", emptyList())
        val r = PlaylistMirror.sync(big, MirrorSide("Big", big.ids), remote, 1000)
        assertNotNull(r.skipped)
        assertEquals(big.ids, r.ids)
        assertTrue(remote.log.isEmpty())
    }

    @Test fun twoRunsInARowSettle() = runBlocking {
        val remote = FakeRemote(base.title, listOf("a", "b", "c", "d", "y"))
        val first = PlaylistMirror.sync(base, MirrorSide(base.title, listOf("a", "c", "d", "x"), 500), remote, 1000)
        remote.log.clear()
        val second = PlaylistMirror.sync(first.base, MirrorSide(first.title, first.ids, 0), remote, 2000)
        assertTrue(remote.log.isEmpty())
        assertTrue(!second.localChanged && !second.remoteChanged)
    }
}
