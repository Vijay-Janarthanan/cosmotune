package com.cosmotune.music.desktop

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * A room's live connection on the engine [DesktopListenTogether] uses, over a real socket. The engine, the WebSocket plugin and the
 * core of Ktor can reach the app in different versions (other libraries raise them); a mix that does not link fails here, not in a room.
 */
class DesktopLiveConnectionTest {
    @Test fun aRoomsEngineSendsAndReceivesOverARealSocket() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) { runCatching { echoOnce(server) } }
            HttpClient(CIO) { install(WebSockets) }.use { client ->
                val heard = runBlocking {
                    withTimeout(20_000) {
                        var text = ""
                        client.webSocket("ws://127.0.0.1:${server.localPort}/") {
                            send(Frame.Text("வணக்கம் room"))
                            text = (incoming.receive() as Frame.Text).readText()
                        }
                        text
                    }
                }
                assertEquals("வணக்கம் room", heard)
            }
        }
    }

    /** Accepts one client, answers its handshake and sends its first (short, masked) text frame back. */
    private fun echoOnce(server: ServerSocket) = server.accept().use { socket ->
        val input = DataInputStream(socket.getInputStream())
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(input.readUnsignedByte().toChar())
        val key = head.lines().first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }.substringAfter(':').trim()
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
        )
        val output = socket.getOutputStream()
        output.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
        input.readUnsignedByte()
        val size = input.readUnsignedByte() and 0x7F
        val mask = ByteArray(4).also(input::readFully)
        val body = ByteArray(size).also(input::readFully)
        for (i in body.indices) body[i] = (body[i].toInt() xor mask[i % 4].toInt()).toByte()
        output.write(byteArrayOf(0x81.toByte(), size.toByte()) + body)
        output.flush()
        runCatching { input.readUnsignedByte() } // the client's close
    }
}
