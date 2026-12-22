package com.cosmotune.video.signed.web

import com.cosmotune.video.model.StreamSet
import com.cosmotune.video.signed.SignedPlayerClient
import com.cosmotune.video.signed.SignedPlayerParser
import com.cosmotune.video.source.VideoProxy
import com.cosmotune.video.account.arr
import com.cosmotune.video.account.obj
import com.cosmotune.video.account.str
import com.metrolist.innertubex.models.response.PlayerResponse
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import com.metrolist.innertubex.sabr.SabrAudioStream
import com.metrolist.innertubex.sabr.SabrBootstrap
import com.metrolist.innertubex.sabr.SabrChunk
import com.metrolist.innertubex.sabr.SabrFormatId
import com.metrolist.innertubex.sabr.SabrVideoStream
import com.metrolist.innertubex.sabr.toSabrBootstrap
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient

/** Starts one track of a website stream; an interface so a test needs no YouTube. */
internal fun interface WebTransport {
    fun chunks(session: SabrBootstrap, picture: Boolean, startMs: Long, readerMs: () -> Long): Flow<SabrChunk>
}

/**
 * The full quality ladder of a website answer. YouTube's site is given its formats without an address each: one streaming address serves
 * them all, by time ([WebTrack]). Without this only the one combined 360p stream of such an answer could be played.
 */
internal class WebLadder(private val transport: WebTransport = YouTubeTransport) {
    /**
     * [streams] with the pictures and sounds that [player] offers over its streaming address, or [streams] as it is when it already has a
     * ladder, offers none, or is live. [solve] makes the streaming address playable; the tokens are the video's and, second, the identity's.
     */
    suspend fun complete(
        streams: StreamSet, player: JsonObject, client: SignedPlayerClient, clientVersion: String, videoToken: String, identityToken: String,
        solve: suspend (String) -> String?,
    ): StreamSet {
        val data = player.obj("streamingData")
        val address = data.str("serverAbrStreamingUrl")
        if (address == null || streams.videoOnly.isNotEmpty() || streams.hlsUrl != null) return streams
        val formats = data.arr("adaptiveFormats").orEmpty().filterIsInstance<JsonObject>().filter {
            it.str("url") == null && it.str("signatureCipher") == null && it.str("type") != "FORMAT_STREAM_TYPE_OTF" && it["drmFamilies"] == null &&
                (it.value("contentLength")?.toLongOrNull() ?: 0) > 0 && (it.value("lastModified")?.toLongOrNull() ?: 0) > 0
        }
        val answer = JSON.decodeFromJsonElement(PlayerResponse.serializer(), player)
        val offered = answer.streamingData?.adaptiveFormats.orEmpty()
        val sound = offered.firstOrNull { it.isAudio && it.lastModified != null } ?: return streams
        val picture = offered.firstOrNull { !it.isAudio && it.lastModified != null } ?: return streams
        val solved = solve(address) ?: return streams
        val session = answer.toSabrBootstrap(
            clientId = client.nameId, clientVersion = clientVersion, audioFormat = sound, poToken = videoToken, requestUserAgent = client.userAgent,
            requestOrigin = "https://www.youtube.com", serverAbrStreamingUrlOverride = solved, videoFormat = picture,
        )
        val expiresAtMs = Regex("[?&]expire=(\\d+)").find(solved)?.groupValues?.get(1)?.toLongOrNull()?.times(1000)
        val mimes = formats.map { it.str("mimeType").orEmpty() }
        val addresses = WebStreams.publish(formats.mapIndexed { i, format -> spec(session, format, mimes[i], identityToken, expiresAtMs) })
        val pictures = formats.indices.filter { mimes[it].startsWith("video/") }.mapNotNull { SignedPlayerParser.videoStream(formats[it], mimes[it], addresses[it], false) }
        val sounds = formats.indices.filter { mimes[it].startsWith("audio/") }.mapNotNull { SignedPlayerParser.audioStream(formats[it], mimes[it], addresses[it]) }
        if (pictures.isEmpty() || sounds.isEmpty()) return streams
        return streams.copy(videoOnly = pictures, audio = sounds, expiresAtMs = listOfNotNull(streams.expiresAtMs, expiresAtMs).minOrNull())
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun spec(session: SabrBootstrap, format: JsonObject, mime: String, identityToken: String, expiresAtMs: Long?): WebStreams.Spec {
        val id = SabrFormatId(format.value("itag")!!.toInt(), format.value("lastModified")!!.toLong(), format.str("xtags"))
        val length = format.value("contentLength")!!.toLong()
        val isPicture = mime.startsWith("video/")
        val track = if (isPicture) {
            session.copy(selectedVideoFormat = id, selectedVideoContentLengthBytes = length, selectedVideoMimeType = mime.substringBefore(';'),
                selectedVideoWidth = format.value("width")?.toIntOrNull(), selectedVideoHeight = format.value("height")?.toIntOrNull(), selectedVideoBitrate = format.value("bitrate")?.toIntOrNull())
        } else {
            session.copy(audioFormat = id, contentLengthBytes = length, mimeType = mime.substringBefore(';'), audioTrackId = format.obj("audioTrack").str("id"),
                isDrc = format.value("isDrc") == "true")
        }
        val other = runCatching { Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(identityToken) }.getOrNull()
        return WebStreams.Spec(
            length = length, durationMs = format.value("approxDurationMs")?.toLongOrNull() ?: session.durationMs, mimeType = mime.substringBefore(';').trim(),
            expiresAtMs = expiresAtMs, aheadBytes = if (isPicture) 8L shl 20 else 1L shl 20, behindBytes = if (isPicture) 4L shl 20 else 1L shl 20,
        ) { startMs, otherToken, readerMs ->
            transport.chunks(if (otherToken && other != null) track.copy(poToken = other) else track, isPicture, startMs, readerMs)
        }
    }

    /** A field's text, whether YouTube wrote it as a number or in quotes. */
    private fun JsonObject.value(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}

/** YouTube itself, over Video's kind of client: no cookies, nothing of the account. */
@OptIn(ExperimentalSabrApi::class)
private object YouTubeTransport : WebTransport {
    private val http by lazy {
        HttpClient(OkHttp) {
            engine {
                preconfigured = OkHttpClient.Builder().proxySelector(VideoProxy.selector)
                    .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
            }
            expectSuccess = false
        }
    }

    override fun chunks(session: SabrBootstrap, picture: Boolean, startMs: Long, readerMs: () -> Long): Flow<SabrChunk> =
        if (picture) SabrVideoStream(http, session, playbackPositionMs = readerMs, initialPlayerTimeMs = startMs).chunks()
        else SabrAudioStream(http, session, playbackPositionMs = readerMs, initialPlayerTimeMs = startMs).chunks()
}
