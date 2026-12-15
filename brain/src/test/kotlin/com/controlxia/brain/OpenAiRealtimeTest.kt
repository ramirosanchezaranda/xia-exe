package com.controlxia.brain

import com.controlxia.brain.live.LiveEvent
import com.controlxia.brain.live.LiveSetup
import com.controlxia.brain.live.OpenAiRealtimeSession
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.schema
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenAiRealtimeTest {
    private val server = MockWebServer()
    private val received = LinkedBlockingQueue<JsonObject>()
    private fun session(clock: () -> Long = { 0L }, onUpdate: (WebSocket) -> Unit = { it.send("""{"type":"session.updated"}""") }): OpenAiRealtimeSession {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = Json.parseToJsonElement(text).jsonObject; received += msg
                if (msg.str("type") == "session.update") onUpdate(webSocket)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }))
        return OpenAiRealtimeSession(OkHttpClient(), server.url("/v1/realtime").toString().replace("http", "ws"), clock)
    }
    private val setup = LiveSetup("gpt-x", "k", "Sos Xia", listOf(ToolSpec("screen_tap", "Toca", schema { integer("number", "n") })), "marin")
    private fun JsonObject.str(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.path(vararg keys: String): JsonObject = keys.fold(this) { o, k -> o[k]!!.jsonObject }
    @AfterTest fun stop() = server.shutdown()

    @Test fun `session update shape`() = runBlocking {
        val s = session(); s.connect(setup)
        val u = received.take(); assertEquals("session.update", u.str("type"))
        val sess = u["session"]!!.jsonObject
        assertEquals("realtime", sess.str("type"))
        assertEquals(24000, sess.path("audio", "input", "format")["rate"]!!.jsonPrimitive.int)
        assertEquals("semantic_vad", sess.path("audio", "input", "turn_detection").str("type"))
        assertEquals("marin", sess.path("audio", "output").str("voice"))
        assertEquals("function", sess["tools"]!!.jsonArray[0].jsonObject.str("type"))
        val request = server.takeRequest()
        assertEquals("Bearer k", request.getHeader("Authorization"))
        assertTrue(request.path!!.contains("model=gpt-x"))
        s.close()
    }

    @Test fun `audio is resampled to 24 kHz`() = runBlocking {
        val s = session(); s.connect(setup); received.take()
        s.sendAudio(ShortArray(512))
        val m = received.poll(2, SECONDS)!!; assertEquals("input_audio_buffer.append", m.str("type"))
        assertEquals(768 * 2, Base64.getDecoder().decode(m.str("audio")).size)
        s.close()
    }

    @Test fun `events map from server types`() = runBlocking {
        val s = session(onUpdate = { ws ->
            ws.send("""{"type":"session.updated"}""")
            ws.send("""{"type":"response.output_audio.delta","delta":"AQIDBA=="}""")
            ws.send("""{"type":"response.output_audio_transcript.done","transcript":"Listo"}""")
            ws.send("""{"type":"conversation.item.input_audio_transcription.completed","transcript":"abrí word"}""")
            ws.send("""{"type":"input_audio_buffer.speech_started"}""")
            ws.send("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"screen_tap","arguments":"{\"number\":3}"}""")
            ws.send("""{"type":"response.done","response":{"usage":{"input_tokens":10,"output_tokens":5}}}""")
            ws.send("""{"type":"error","error":{"message":"clave inválida"}}""")
        })
        s.connect(setup)
        val ev = withTimeout(5_000) { s.events.take(8).toList() }
        assertEquals(4, (ev[0] as LiveEvent.AudioOut).pcm24k.size)
        assertEquals(LiveEvent.ModelTranscript("Listo", true), ev[1])
        assertEquals(LiveEvent.UserTranscript("abrí word", true), ev[2])
        assertEquals(LiveEvent.Interrupted, ev[3])
        assertEquals(LiveEvent.ToolCall("c1", "screen_tap", buildJsonObject { put("number", 3) }), ev[4])
        assertEquals(listOf(LiveEvent.Usage(10, 5), LiveEvent.TurnComplete, LiveEvent.Failed("clave inválida", false)), ev.drop(5))
        s.close()
    }

    @Test fun `one response create after all tool results and response done`() = runBlocking {
        val s = session(onUpdate = { ws ->
            ws.send("""{"type":"session.updated"}""")
            ws.send("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"a","arguments":"{}"}""")
            ws.send("""{"type":"response.function_call_arguments.done","call_id":"c2","name":"b","arguments":"{}"}""")
            ws.send("""{"type":"response.done","response":{}}""")
        })
        s.connect(setup); received.take()
        withTimeout(5_000) { s.events.take(3).toList() }      // ToolCall, ToolCall, TurnComplete (sin usage no hay Usage)
        s.sendToolResult("c1", "a", ToolResult("uno"))
        assertEquals("function_call_output", received.poll(2, SECONDS)!!.path("item").str("type"))
        assertNull(received.poll(300, MILLISECONDS))          // todavía falta c2
        s.sendToolResult("c2", "b", ToolResult("dos"))
        assertEquals("function_call_output", received.poll(2, SECONDS)!!.path("item").str("type"))
        assertEquals("response.create", received.poll(2, SECONDS)!!.str("type"))
        assertNull(received.poll(300, MILLISECONDS))
        s.close()
    }

    @Test fun `a result that arrives before response done still asks once`() = runBlocking {
        val s = session(onUpdate = { ws ->
            ws.send("""{"type":"session.updated"}""")
            ws.send("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"a","arguments":"{}"}""")
        })
        s.connect(setup); received.take()
        withTimeout(5_000) { s.events.take(1).toList() }
        s.sendToolResult("c1", "a", ToolResult("uno"))
        assertEquals("function_call_output", received.poll(2, SECONDS)!!.path("item").str("type"))
        assertNull(received.poll(300, MILLISECONDS))          // la respuesta anterior todavía no terminó
        s.close()
    }

    @Test fun `a request error keeps the session and a server error fails it`() = runBlocking {
        val s = session(onUpdate = { ws ->
            ws.send("""{"type":"session.updated"}""")
            ws.send("""{"type":"error","error":{"type":"invalid_request_error","code":"conversation_already_has_active_response","message":"ya hay una respuesta"}}""")
            ws.send("""{"type":"error","error":{"type":"server_error","message":"se cayó"}}""")
        })
        s.connect(setup)
        val first = withTimeout(5_000) { s.events.take(1).toList() }
        assertEquals(listOf<LiveEvent>(LiveEvent.Failed("se cayó", retryable = true)), first)   // el primero se ignoró
        s.close()
    }

    @Test fun `text waits for the running response before asking for another`() = runBlocking {
        val s = session(onUpdate = { ws ->
            ws.send("""{"type":"session.updated"}""")
            ws.send("""{"type":"response.created"}""")
        })
        s.connect(setup); received.take()
        delay(200)
        s.sendText("(Aviso) terminó la tarea")
        assertEquals("conversation.item.create", received.poll(2, SECONDS)!!.str("type"))
        assertNull(received.poll(300, MILLISECONDS))          // hay una respuesta en curso: no se pide otra todavía
        s.close()
    }

    @Test fun `text asks right away when nothing is running`() = runBlocking {
        val s = session(); s.connect(setup); received.take()
        s.sendText("hola")
        assertEquals("conversation.item.create", received.poll(2, SECONDS)!!.str("type"))
        assertEquals("response.create", received.poll(2, SECONDS)!!.str("type"))
        s.close()
    }

    @Test fun `frames are throttled to one every 3 s`() = runBlocking {
        var now = 0L
        val s = session(clock = { now }); s.connect(setup); received.take()
        assertTrue(s.sendFrame(ByteArray(10))); now = 2_000; assertFalse(s.sendFrame(ByteArray(10)))
        now = 3_100; assertTrue(s.sendFrame(ByteArray(10)))
        assertTrue(received.poll(2, SECONDS)!!.path("item")["content"]!!.jsonArray[0].jsonObject.str("image_url").startsWith("data:image/jpeg;base64,"))
        assertFalse(s.sendFrame(ByteArray(800_000)))
        s.close()
    }

    @Test fun `an error before the session is ready fails the connection`() = runBlocking {
        val s = session(onUpdate = { it.send("""{"type":"error","error":{"message":"modelo inexistente"}}""") })
        val e = assertFailsWith<com.controlxia.brain.live.LiveException> { s.connect(setup) }
        assertTrue(e.message!!.contains("modelo inexistente"))
        s.close()
    }
}
