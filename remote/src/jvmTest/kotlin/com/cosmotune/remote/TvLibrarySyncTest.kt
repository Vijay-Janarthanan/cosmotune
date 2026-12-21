package com.cosmotune.remote

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TvLibrarySyncTest {
    @Test fun automaticPairingResumesWithFreshTvAndPhoneSnapshots() = runBlocking<Unit> {
        assumeTrue(System.getenv("COSMOTUNE_WEBOS_PAIR_TEST") == "1")
        val file = File("../webos/service/link.js")
        val script = """
            const { pairing } = require(process.argv[1])
            const send = pairing(() => '127.0.0.1', 9000)
            const tv = {name:'LG TV',videos:[{id:'aqz-KE-bpKQ', title:'Film', position:32, total:596, saved:true}]}
            send({action:'begin', automatic:true, library:tv}).then(first => {
              console.log(first.uri)
              const poll = setInterval(async () => {
                const result = await send({action:'poll',ticket:first.ticket})
                if (!result) return
                clearInterval(poll)
                tv.videos[0].position = 198
                const restart = pairing(() => '127.0.0.1')
                const pollAuto = {action:'listen', binding:result.binding, library:tv}
                await restart(pollAuto)
                console.log('ready')
                const next = setInterval(async () => {
                  const value = await restart(pollAuto)
                  if (!value) return
                  clearInterval(next)
                  if (value.name !== 'Playlist' || value.videos[0].title !== 'Second') process.exitCode = 1
                  await restart({action:'sleep',binding:result.binding})
                }, 50)
              }, 50)
            })
            setTimeout(() => process.exit(2), 11000).unref()
        """.trimIndent()
        val node = ProcessBuilder("node", "-e", script, file.absolutePath).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val reader = node.inputStream.bufferedReader()
            val raw = reader.readLine()
            val pair = assertNotNull(TvLibrarySync.parse(raw))
            assertTrue(pair.automatic)
            assertNull(TvLibrarySync.restore(raw))
            val shelf = TvLibrarySync.Shelf("Playlist", listOf(TvLibrarySync.Video("aqz-KE-bpKQ", "First")))
            val (tv, device) = TvLibrarySync.connect(pair, shelf)
            assertEquals(32, tv.videos.first().position)
            assertTrue(device.pack().substringAfter('#') !in raw)
            assertNull(TvLibrarySync.restore(device.pack().replace("127.0.0.1", "8.8.8.8")))
            val restored = assertNotNull(TvLibrarySync.restore(device.pack()))
            assertEquals("ready", reader.readLine())
            val reply = TvLibrarySync.sync(restored, shelf.copy(videos = listOf(shelf.videos.single().copy(title = "Second"))))
            assertEquals(198, reply.videos.single().position)
            assertTrue(node.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, node.exitValue())
        } finally { node.destroy() }
    }

    @Test fun pairingRequiresASpecificLocalLibraryCode() {
        val prefix = "cosmotune://tv-sync?to=http://192.168.1.20:22010"
        val uri = prefix + "&c=" + "t".repeat(24) + "&k=" + PhoneSignIn.textOf(PhoneSignIn.newKey())
        assertEquals("tttttt", TvLibrarySync.parse(uri)?.check)
        assertNull(TvLibrarySync.parse(uri.replace("tv-sync", "signin")))
        assertNull(TvLibrarySync.parse(uri.replace("192.168.1.20", "1.2.3.4")))
        assertNull(TvLibrarySync.parse(uri.replace("192.168.1.20", "localhost")))
        assertNull(TvLibrarySync.parse(uri.replace(":22010", ":22010/redirect")))
        assertNull(TvLibrarySync.parse(uri.replace("192.168", "user@192.168")))
        assertNull(TvLibrarySync.parse(uri.dropLast(1)))
    }

    @Test fun exchangeWithThePackagedLgService() = runBlocking<Unit> {
        val file = File("../webos/service/link.js")
        assumeTrue(System.getenv("COSMOTUNE_WEBOS_PAIR_TEST") == "1")
        check(file.isFile)
        val script = """
            const send = require(process.argv[1]).pairing(() => '127.0.0.1', 12000)
            const tv = {name:'LG TV',videos:[{id:'aqz-KE-bpKQ', title:'Film', position:32, total:596, saved:true}]}
            send({action:'begin', library:tv}).then(first => {
              console.log(first.uri)
              const loop = setInterval(async () => {
                const result = await send({action:'poll',ticket:first.ticket})
                if (!result) return
                clearInterval(loop)
                if (result.name !== 'தமிழ்' || result.videos[0].position !== 117 || result.videos.length !== 1) process.exitCode = 1
              }, 70)
            })
        """.trimIndent()
        val node = ProcessBuilder("node", "-e", script, file.absolutePath).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val pairing = assertNotNull(TvLibrarySync.parse(node.inputStream.bufferedReader().readLine()))
            val track = TvLibrarySync.Video("aqz-KE-bpKQ", "Film", position = 117, total = 596)
            val tv = TvLibrarySync.exchange(pairing, TvLibrarySync.Shelf("தமிழ்", listOf(track)))
            assertEquals(32, tv.videos.single().position)
            assertTrue(tv.videos.single().saved)
            assertTrue(node.waitFor(10, TimeUnit.SECONDS))
            assertEquals(0, node.exitValue())
        } finally { node.destroy() }
    }
}
