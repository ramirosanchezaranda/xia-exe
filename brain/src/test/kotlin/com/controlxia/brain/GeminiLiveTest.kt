package com.controlxia.brain

import com.controlxia.brain.live.GeminiLiveSession
import com.controlxia.brain.live.LiveEvent
import com.controlxia.brain.live.LiveException
import com.controlxia.brain.live.LiveSetup
import com.controlxia.brain.live.Pcm
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.schema
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeminiLiveTest {
    private val server = MockWebServer()
    private val received = LinkedBlockingQueue<JsonObject>()
    private fun start(onSetup: (WebSocket) -> Unit = { it.send("""{"setupComplete":{}}""") }): String {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = Json.parseToJsonElement(text).jsonObject
                received += msg
                if ("setup" in msg) onSetup(webSocket)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }))
        return server.url("/live").toString().replace("http", "ws")
    }
    private val setup = LiveSetup("gemini-x", "k", "Sos Xia", listOf(ToolSpec("screen_tap", "Toca", schema { integer("number", "n") })), "Kore")

    @AfterTest fun stop() = server.shutdown()

    @Test fun `connect sends setup first and waits for setupComplete`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start())
        s.connect(setup)
        val first = received.take()["setup"]!!.jsonObject
        assertEquals("models/gemini-x", first["model"]!!.jsonPrimitive.content)
        assertEquals("AUDIO", first["generationConfig"]!!.jsonObject["responseModalities"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("screen_tap", first["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray[0].jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue("googleSearch" in first["tools"]!!.jsonArray[1].jsonObject)
        assertTrue("inputAudioTranscription" in first && "contextWindowCompression" in first)
        assertEquals("k", server.takeRequest().getHeader("x-goog-api-key"))
        s.close()
    }

    @Test fun `nothing is sent while reconnecting before the setup`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start())
        s.connect(setup); received.take()
        start { ws -> Thread { Thread.sleep(400); ws.send("""{"setupComplete":{}}""") }.start() }
        val again = async(kotlinx.coroutines.Dispatchers.IO) { s.reconnect() }
        delay(150)
        s.sendAudio(shortArrayOf(1, 2))
        s.sendToolResult("c1", "screen_tap", ToolResult("ok"))
        again.await()
        assertTrue("setup" in received.poll(2, SECONDS)!!)            // lo primero que ve el servidor es la configuración
        assertNull(received.poll(300, MILLISECONDS))                  // y el audio y el resultado de esos instantes se descartaron
        s.sendAudio(shortArrayOf(3))
        assertTrue("realtimeInput" in received.poll(2, SECONDS)!!)    // ya conectado, vuelve a andar
        s.close()
    }

    @Test fun `audio is pcm16 little endian at 16 kHz`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start()); s.connect(setup); received.take()
        s.sendAudio(shortArrayOf(1, -2))
        val audio = received.poll(2, SECONDS)!!["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
        assertEquals("audio/pcm;rate=16000", audio["mimeType"]!!.jsonPrimitive.content)
        assertContentEquals(byteArrayOf(1, 0, 0xFE.toByte(), 0xFF.toByte()), Base64.getDecoder().decode(audio["data"]!!.jsonPrimitive.content))
        s.close()
    }

    @Test fun `server messages become events, also binary frames`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start { ws ->
            ws.send("""{"setupComplete":{}}""")
            ws.send("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQIDBA=="}}]}}}""")
            ws.send("""{"serverContent":{"outputTranscription":{"text":"Hola"}}}""".encodeUtf8())
            ws.send("""{"serverContent":{"inputTranscription":{"text":"abrí"}}}""")
            ws.send("""{"toolCall":{"functionCalls":[{"id":"c1","name":"screen_tap","args":{"number":3}}]}}""")
            ws.send("""{"serverContent":{"interrupted":true}}""")
            ws.send("""{"serverContent":{"turnComplete":true}}""")
            ws.send("""{"goAway":{"timeLeft":"5s"}}""")
            ws.send("""{"toolCallCancellation":{"ids":["c1"]}}""")
        })
        s.connect(setup)
        val ev = s.events.take(8).toList()
        assertEquals(4, (ev[0] as LiveEvent.AudioOut).pcm24k.size)
        assertEquals(LiveEvent.ModelTranscript("Hola", false), ev[1])
        assertEquals(LiveEvent.UserTranscript("abrí", false), ev[2])
        assertEquals(LiveEvent.ToolCall("c1", "screen_tap", buildJsonObject { put("number", 3) }), ev[3])
        assertEquals(listOf(LiveEvent.Interrupted, LiveEvent.TurnComplete, LiveEvent.GoingAway(5_000), LiveEvent.ToolCancel(listOf("c1"))), ev.drop(4))
        s.close()
    }

    @Test fun `tool results and oversized frames`() = runBlocking {
        val s = GeminiLiveSession(OkHttpClient(), start()); s.connect(setup); received.take()
        s.sendToolResult("c1", "screen_tap", ToolResult("Tocado"))
        val r = received.poll(2, SECONDS)!!["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("c1", r["id"]!!.jsonPrimitive.content)
        assertEquals("Tocado", r["response"]!!.jsonObject["result"]!!.jsonPrimitive.content)
        assertFalse(s.sendFrame(ByteArray(800_000))); assertNull(received.poll(300, MILLISECONDS))
        s.close()
    }

    @Test fun `errors go under error and frames are rate limited`() = runBlocking {
        var now = 0L
        val s = GeminiLiveSession(OkHttpClient(), start()) { now }; s.connect(setup); received.take()
        s.sendToolResult("c2", "x", ToolResult("falló", isError = true))
        val r = received.poll(2, SECONDS)!!["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("falló", r["response"]!!.jsonObject["error"]!!.jsonPrimitive.content)
        assertTrue(s.sendFrame(ByteArray(10))); now = 500; assertFalse(s.sendFrame(ByteArray(10)))
        now = 1_200; assertTrue(s.sendFrame(ByteArray(10)))
        val video = received.poll(2, SECONDS)!!["realtimeInput"]!!.jsonObject["video"]!!.jsonObject
        assertEquals("image/jpeg", video["mimeType"]!!.jsonPrimitive.content)
        s.close()
    }

    @Test fun `reconnect resumes with the last handle`() = runBlocking {
        val url = start { ws -> ws.send("""{"setupComplete":{}}"""); ws.send("""{"sessionResumptionUpdate":{"newHandle":"h1","resumable":true}}""") }
        start()   // segunda conexión
        val s = GeminiLiveSession(OkHttpClient(), url); s.connect(setup); received.take()
        delay(200); s.reconnect()
        val second = received.take()["setup"]!!.jsonObject
        assertEquals("h1", second["sessionResumption"]!!.jsonObject["handle"]!!.jsonPrimitive.content)
        s.close()
    }

    @Test fun `a rejected connection fails with a readable error`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(403).setBody("API key not valid"))
        val s = GeminiLiveSession(OkHttpClient(), server.url("/live").toString().replace("http", "ws"))
        val e = assertFailsWith<LiveException> { s.connect(setup) }
        assertTrue(e.message!!.contains("403")); assertTrue(e.message!!.contains("API key not valid"))
        s.close()
    }

    @Test fun `pcm helpers`() {
        assertContentEquals(shortArrayOf(0, 200, 300), Pcm.upsample16kTo24k(shortArrayOf(0, 300)))
        assertEquals(768, Pcm.upsample16kTo24k(ShortArray(512)).size)
        assertEquals(1_500, Pcm.durationMs("1.5s")); assertEquals(0, Pcm.durationMs("x"))
    }
}
