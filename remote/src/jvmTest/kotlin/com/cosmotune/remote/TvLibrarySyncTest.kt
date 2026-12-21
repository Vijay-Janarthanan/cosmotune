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
