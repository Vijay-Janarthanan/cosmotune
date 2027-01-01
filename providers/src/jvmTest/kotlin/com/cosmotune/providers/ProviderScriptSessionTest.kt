package com.cosmotune.providers

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Test
import kotlin.test.*

class ProviderScriptSessionTest {
    @Test fun supplementaryCharactersAndQuotedTextSurviveTheScriptBoundary() = runBlocking<Unit> {
        val code = """
            registerExtension({searchTracks:() => [{title: 'Aria ' + String.fromCodePoint(0x1D11E) +
                ' "live" ' + String.fromCodePoint(0x1F3B9), artist:'演奏'}]});
        """.trimIndent()
        createProviderScriptSession(code, config, host) {}.use {
            val result = Json.parseToJsonElement(it.invoke("searchTracks", JsonArray(emptyList()))).jsonArray.single().jsonObject
            assertEquals("Aria 𝄞 \"live\" 🎹", result.getValue("title").jsonPrimitive.content)
            assertEquals("演奏", result.getValue("artist").jsonPrimitive.content)
        }
    }

    @Test fun anAlbumOnlyPackageCanPagePlaylistsAndRejectOversizedResponses() = runBlocking<Unit> {
        val code = """
            registerExtension({getAlbum(id) {
              const rows = Array.from({length: Number(id)}, (_,i) => ({id:String(i),title:"Song"}));
              return {album:{id, title:"Fixture", tracks:rows}};
            }});
        """.trimIndent()
        createProviderScriptSession(code, config, host) {}.use { session ->
            assertEquals(0, session.readPlaylist("0").getValue("tracks").jsonArray.size)
            assertEquals(101, session.readPlaylist("101").getValue("tracks").jsonArray.size)
            assertFails { session.readPlaylist("10001") }
        }
    }

    @Test fun largePlaylistsCrossTheBridgeInPagesAndKeepRepeatPositions() = runBlocking<Unit> {
        val code = """
            registerExtension({getPlaylist: async function(id) {
              return {playlist:{id, title:"Fixture", tracks:Array.from({length:2000}, (_,i) =>
                ({id:String(i === 901 ? 1 : i), title:"Song", note:"x".repeat(1200)}))}};
            }});
        """.trimIndent()
        createProviderScriptSession(code, config, host) {}.use { session ->
            val raw = session.readPlaylist("list")
            val page = assertNotNull(ProviderCatalogue.collection("fixture", "playlist", raw, "list"))
            assertEquals(2000, page.tracks.size)
            assertEquals("1", page.tracks[901].id)
            assertEquals("1999", page.tracks.last().id)
        }
    }
    private val config = buildJsonObject {
        putJsonObject("permissions") { putJsonArray("network") { add("example.com") }; put("storage", false); put("file", false) }
        putJsonObject("settings") { put("region", "IN") }
    }
    private val host: (String, String) -> String = { method, _ ->
        require(method == "http.request")
        """{"value":{"status":200,"ok":true,"body":"{\"title\":\"Fixture\"}","headers":{}}}"""
    }

    @Test fun registeredAsyncMethodsUseSettingsAndTheStringOnlyHostBridge() = runBlocking<Unit> {
        val code = """
            registerExtension({
              search: async function(query) { var r = fetch('https://example.com/'); return {query:query, region:settings.region, title:r.json().title}; },
              hostAccess: function() { try { Java.type('java.lang.Runtime'); return false; } catch (error) { return true; } }
            });
        """.trimIndent()
        createProviderScriptSession(code, config, host) {}.use { runtime ->
            assertEquals(setOf("search", "hostAccess"), runtime.methods)
            val result = Json.parseToJsonElement(runtime.invoke("search", buildJsonArray { add("Tamil songs") })).jsonObject
            assertEquals("IN", result.getValue("region").jsonPrimitive.content)
            assertEquals("Fixture", result.getValue("title").jsonPrimitive.content)
            assertEquals("Tamil songs", result.getValue("query").jsonPrimitive.content)
            assertEquals("true", runtime.invoke("hostAccess", JsonArray(emptyList())))
        }
    }

    // As YouTube Music's signature solver does: it tries candidate player functions in a try/catch, and one is async, so its
    // error becomes a rejected promise nobody awaits. The method still settles, and its own answer is what the call returns.
    @Test fun aStrayRejectionTheMethodNeverAwaitedDoesNotReplaceItsAnswer() = runBlocking<Unit> {
        val code = """
            function candidate() { return new Promise(function() { return undefined.Uc; }); }
            function tryAll() { try { var url = candidate(); if (!url || typeof url.get !== 'function') return null; } catch (e) { return null; } }
            registerExtension({
              resolve: function(id) { tryAll(); return {id: id, url: 'https://example.com/a.m4a'}; },
              refuse: function() { tryAll(); throw new Error('no usable audio'); },
              echo: function(value) { return value; }
            });
        """.trimIndent()
        createProviderScriptSession(code, config, host) {}.use { runtime ->
            val result = Json.parseToJsonElement(runtime.invoke("resolve", buildJsonArray { add("x1") })).jsonObject
            assertEquals("x1", result.getValue("id").jsonPrimitive.content)
            assertEquals("no usable audio", assertFailsWith<IllegalStateException> { runtime.invoke("refuse", JsonArray(emptyList())) }.message)
        }
        createProviderScriptSession(code, config, host) {}.use { runtime ->
            runtime.invoke("resolve", buildJsonArray { add("x2") })
            assertEquals("7", runtime.invoke("echo", buildJsonArray { add(7) }), "the runtime stays usable for the next call")
        }
    }

    @Test fun aRejectionBeforeTheMethodSettlesStillFailsTheCall() = runBlocking<Unit> {
        createProviderScriptSession("registerExtension({hang:function(){ Promise.reject(new Error('lost')); return new Promise(function(){}); }});",
            config, host) {}.use { runtime ->
            assertFails { runtime.invoke("hang", JsonArray(emptyList())) }
        }
    }

    @Test fun aDeadlineClosesAnUnboundedGuestAndCannotLeaveItAvailableForAnotherCall() = runBlocking<Unit> {
        val runtime = createProviderScriptSession("registerExtension({loop:function(){while(true){}}});", config, host) {}
        try {
            assertFails { runtime.invoke("loop", JsonArray(emptyList()), 100) }
            assertFailsWith<IllegalStateException> { runtime.invoke("loop", JsonArray(emptyList()), 100) }
        } finally { runtime.close() }
    }

    @Test fun concurrentCallsDoNotOverwriteAnotherCallsResult() = runBlocking<Unit> {
        createProviderScriptSession("registerExtension({echo:async function(value){return value;}});", config, host) {}.use { runtime ->
            val replies = coroutineScope { (1..20).map { value -> async { runtime.invoke("echo", buildJsonArray { add(value) }) } }.awaitAll() }
            assertEquals((1..20).map { it.toString() }, replies)
        }
    }

    @Test fun cancellingARequestReleasesTheBlockingHostBeforeTheRuntimeCanBeReused() = runBlocking<Unit> {
        val entered = java.util.concurrent.CountDownLatch(1)
        val released = java.util.concurrent.CountDownLatch(1)
        val runtime = createProviderScriptSession("registerExtension({wait:function(){return http.get('https://example.com/');}});", config,
            bridge = { _, _ ->
                entered.countDown()
                check(released.await(5, java.util.concurrent.TimeUnit.SECONDS))
                """{"value":{"status":200,"body":"done"}}"""
            }, cancelHost = { released.countDown() })
        try {
            val request = async(Dispatchers.Default) { runtime.invoke("wait", JsonArray(emptyList())) }
            withContext(Dispatchers.IO) { assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)) }
            withTimeout(2_000) { request.cancelAndJoin() }
            assertEquals(0, released.count)
            assertFailsWith<IllegalStateException> { runtime.invoke("wait", JsonArray(emptyList())) }
        } finally { released.countDown(); runtime.close() }
    }

    /**
     * A cancel releases the host call first and closes the context after, so the script can run to its end in between and the worker then
     * ends without an error. The session is closed all the same: here the release holds the close back until the script has had time to end.
     */
    @Test fun aRequestThatEndsNormallyWhileBeingCancelledStillClosesTheSession() = runBlocking<Unit> {
        val entered = java.util.concurrent.CountDownLatch(1)
        val released = java.util.concurrent.CountDownLatch(1)
        val firstRelease = java.util.concurrent.atomic.AtomicBoolean(true)
        val runtime = createProviderScriptSession("registerExtension({wait:function(){return http.get('https://example.com/');}});", config,
            bridge = { _, _ ->
                entered.countDown()
                check(released.await(5, java.util.concurrent.TimeUnit.SECONDS))
                """{"value":{"status":200,"body":"done"}}"""
            }, cancelHost = {
                released.countDown()
                if (firstRelease.getAndSet(false)) Thread.sleep(500)
            })
        try {
            val request = async(Dispatchers.Default) { runtime.invoke("wait", JsonArray(emptyList())) }
            withContext(Dispatchers.IO) { assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)) }
            request.cancelAndJoin()
            assertFailsWith<IllegalStateException> { runtime.invoke("wait", JsonArray(emptyList())) }
        } finally { released.countDown(); runtime.close() }
    }

    @Test fun cancellingTopLevelInitializationAlsoReleasesItsHost() = runBlocking<Unit> {
        val entered = java.util.concurrent.CountDownLatch(1)
        val released = java.util.concurrent.CountDownLatch(1)
        val task = async(Dispatchers.Default) {
            createProviderScriptSession("http.get('https://example.com/'); registerExtension({echo:function(){return true;}});", config,
                bridge = { _, _ ->
                    entered.countDown()
                    check(released.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    """{"value":{"status":200,"body":"done"}}"""
                }, cancelHost = { released.countDown() }).close()
        }
        try {
            withContext(Dispatchers.IO) { assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)) }
            withTimeout(2_000) { task.cancelAndJoin() }
            assertEquals(0, released.count)
        } finally { released.countDown(); task.cancelAndJoin() }
    }
}
