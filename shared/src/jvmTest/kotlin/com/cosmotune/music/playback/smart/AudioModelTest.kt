package com.cosmotune.music.playback.smart

import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class AudioModelTest {
    @Test fun offlineChecksAndCancelledTransferAllowAVerifiedRetry() = runBlocking {
        val home = Files.createTempDirectory("cosmotune-model").toFile()
        val model = AudioModel.BEATS
        val original = generateSequence(java.io.File(".").absoluteFile) { it.parentFile }
            .first { it.resolve("app/src/main/assets").isDirectory }
            .resolve("app/src/main/assets").resolve(model.asset).readBytes()
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val request = chain.request()
            assertEquals("https://raw.githubusercontent.com/Vijay-Janarthanan/cosmotune/v1.0.59/app/src/main/assets/beat_this_int8.onnx", request.url.toString())
            assertNull(request.header("Cookie"))
            assertNull(request.header("Authorization"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(original.toResponseBody()).build()
        }.build()
        try {
            assertFailsWith<IllegalStateException> { model.downloadWith(client, home, { false }) {} }
            assertEquals(0, calls)
            val cancelled = launch {
                model.downloadWith(client, home, { true }) { if (it >= model.bytes / 2) cancel() }
            }
            cancelled.join()
            assertTrue(cancelled.isCancelled)
            assertTrue(home.listFiles()!!.isEmpty())
            assertFailsWith<IllegalStateException> { model.downloadWith(client, home, { false }) {} }
            assertEquals(1, calls)
            model.downloadWith(client, home, { true }) {}
            assertTrue(model.verified(home))
            assertEquals(2, calls)
        } finally { home.deleteRecursively() }
    }

    @Test fun pinnedReleaseAssetsInstallAndRemoveOffline() {
        val home = Files.createTempDirectory("cosmotune-model").toFile()
        try {
            val root = generateSequence(java.io.File(".").absoluteFile) { it.parentFile }
                .first { it.resolve("app/src/main/assets").isDirectory }
            for (model in AudioModel.entries) {
                val original = root.resolve("app/src/main/assets").resolve(model.asset)
                assertEquals(model.bytes, original.length())
                original.inputStream().use { model.install(home, it) }
                assertTrue(model.verified(home))
                assertEquals(home.resolve(model.asset).absolutePath, model.path(home))
                model.remove(home)
                assertFalse(model.verified(home))
                assertFails { model.path(home) { original.inputStream() } }
                model.restore(home) { original.inputStream() }
                assertTrue(model.verified(home))
            }
        } finally { home.deleteRecursively() }
    }

    @Test fun cancellationAndInvalidBytesNeverReplaceAnExistingFile() {
        val home = Files.createTempDirectory("cosmotune-model").toFile()
        val model = AudioModel.BEATS
        val target = home.resolve(model.asset).apply { writeText("previous") }
        try {
            assertFails { model.install(home, ByteArray(model.bytes.toInt()).inputStream()) }
            assertEquals("previous", target.readText())
            assertFails { model.install(home, ByteArray(model.bytes.toInt()).inputStream()) { if (it >= model.bytes / 2) error("cancel") } }
            assertEquals(listOf(model.asset), home.list()?.toList())
            assertFalse(model.verified(home))
            model.remove(home)
            assertFalse(target.exists())
        } finally { home.deleteRecursively() }
    }
}
