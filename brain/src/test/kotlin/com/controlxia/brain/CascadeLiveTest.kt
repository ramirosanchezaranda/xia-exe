package com.controlxia.brain

import com.controlxia.brain.live.CascadeLiveSession
import com.controlxia.brain.live.LiveEvent
import com.controlxia.brain.live.LiveException
import com.controlxia.brain.live.LiveSetup
import com.controlxia.brain.live.SpeechSegmenter
import com.controlxia.brain.llm.ChatMessage
import com.controlxia.brain.llm.ChatRole
import com.controlxia.brain.llm.LlmConfig
import com.controlxia.brain.llm.LlmProvider
import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.brain.llm.LlmResponse
import com.controlxia.brain.llm.ToolCall
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CascadeLiveTest {

    private fun tone(ms: Int, amp: Int = 6_000) = ShortArray(16 * ms) { (sin(2 * PI * 220 * it / 16_000) * amp).toInt().toShort() }
    private fun quiet(ms: Int, amp: Int = 60) = ShortArray(16 * ms) { ((it % 7) - 3).times(amp / 3).toShort() }

    /** Pasa [pcm] en cuadros de 20 ms y junta los eventos. */
    private fun feed(seg: SpeechSegmenter, pcm: ShortArray): List<SpeechSegmenter.Event> =
        pcm.toList().chunked(320).mapNotNull { seg.accept(it.toShortArray()) }

    @Test
    fun `segmenter finds one utterance with its start and keeps a bit before it`() {
        val seg = SpeechSegmenter()
        val events = feed(seg, quiet(500) + tone(800) + quiet(900))
        assertIs<SpeechSegmenter.Event.Started>(events[0])
        val ended = assertIs<SpeechSegmenter.Event.Ended>(events[1])
        assertEquals(2, events.size)
        // 800 ms de voz + preámbulo + el silencio final hasta cortar.
        assertTrue(ended.pcm.size in 16 * 1_500..16 * 2_000, "muestras: ${ended.pcm.size}")
    }

    @Test
    fun `segmenter ignores clicks, background noise and the muted microphone`() {
        val seg = SpeechSegmenter()
        assertTrue(feed(seg, quiet(1_000, amp = 300) + tone(100) + quiet(1_000) + ShortArray(16_000)).isEmpty())
        assertTrue(!seg.speaking)
    }

    @Test
    fun `segmenter cuts very long speech`() {
        val seg = SpeechSegmenter(maxUtteranceMs = 2_000)
        val events = feed(seg, tone(5_000))
        assertTrue(events.count { it is SpeechSegmenter.Event.Ended } >= 2)
    }

    @Test
    fun `speakable text drops markdown and sentences stay whole`() {
        assertEquals("Listo, abrí el Bloc de notas.", CascadeLiveSession.speakable("**Listo**, abrí el `Bloc de notas`."))
        assertEquals(listOf("Listo, ya abrí el navegador.", "Ahora busco el clima de hoy. Ok."),
            CascadeLiveSession.sentences("Listo, ya abrí el navegador. Ahora busco el clima de hoy. Ok."))
        assertEquals(listOf("Sí. Ya está abierto."), CascadeLiveSession.sentences("Sí. Ya está abierto."))
    }

    private class ScriptedLlm(private vararg val replies: LlmResponse) : LlmProvider {
        val seen = mutableListOf<List<ChatMessage>>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse {
            seen += messages
            return replies[seen.size - 1]
        }
    }

    private fun text(t: String) = LlmResponse(t, emptyList(), ChatMessage(ChatRole.ASSISTANT, t))
    private fun call(name: String) = ToolCall("1", name, JsonObject(mapOf("x" to JsonPrimitive(1)))).let {
        LlmResponse("", listOf(it), ChatMessage(ChatRole.ASSISTANT, "", toolCalls = listOf(it)))
    }

    private val setup = LiveSetup("", "", "Sos Xia.", listOf(ToolSpec("open_app", "abre", JsonObject(emptyMap()))), "")
    private val groq = LlmConfig(LlmProviderType.GROQ, "k", "llama-3.3-70b-versatile")

    @Test
    fun `a spoken request becomes a tool call for the controller and then a spoken answer`() = runBlocking {
        val llm = ScriptedLlm(call("open_app"), text("Listo, abrí el Bloc de notas."))
        val spoken = mutableListOf<String>()
        val session = CascadeLiveSession(
            configs = { listOf(groq) },
            transcribe = { "abrí el bloc de notas" },
            synthesize = { spoken += it; ByteArray(48) },
            providerFactory = { llm },
            dispatcher = Dispatchers.Default,
        )
        session.connect(setup)
        val got = mutableListOf<LiveEvent>()
        val done = CompletableDeferred<Unit>()
        val collector = launch {
            session.events.takeWhile { it != LiveEvent.TurnComplete }.collect { e ->
                got += e
                if (e is LiveEvent.ToolCall) session.sendToolResult(e.id, e.name, ToolResult("Abrí notepad."))
            }
            done.complete(Unit)
        }
        quiet(300).toList().chunked(320).forEach { session.sendAudio(it.toShortArray()) }
        (tone(700) + quiet(900)).toList().chunked(320).forEach { session.sendAudio(it.toShortArray()) }
        withTimeout(5_000) { done.await() }
        collector.cancel()
        session.close()

        assertTrue(got.any { it is LiveEvent.Interrupted })
        assertEquals("abrí el bloc de notas", got.filterIsInstance<LiveEvent.UserTranscript>().single().text)
        assertEquals("open_app", got.filterIsInstance<LiveEvent.ToolCall>().single().name)
        assertEquals("Listo, abrí el Bloc de notas.", got.filterIsInstance<LiveEvent.ModelTranscript>().single().text)
        assertTrue(got.any { it is LiveEvent.AudioOut })
        assertEquals(listOf("Listo, abrí el Bloc de notas."), spoken)
        // El segundo pedido al modelo lleva el resultado de la herramienta con el id original.
        val toolMsg = llm.seen[1].last { it.role == ChatRole.TOOL }
        assertEquals("1", toolMsg.toolCallId)
        assertEquals("Abrí notepad.", toolMsg.content)
        assertTrue(llm.seen[0].first().content.contains("transcripto"))
        // Mientras tanto el indicador muestra en qué anda: escuchando, transcribiendo y pensando con el modelo.
        val working = got.filterIsInstance<LiveEvent.Working>().map { it.text }
        assertTrue("Te escucho…" in working && "Transcribiendo…" in working, working.toString())
        assertTrue(working.any { it.startsWith("Pensando con llama-3.3-70b-versatile") }, working.toString())
    }

    @Test
    fun `a quiet laptop microphone still counts as speech`() {
        val seg = SpeechSegmenter()
        val events = feed(seg, quiet(500) + tone(800, amp = 700) + quiet(900))
        assertIs<SpeechSegmenter.Event.Started>(events.first())
        assertIs<SpeechSegmenter.Event.Ended>(events.last())
    }

    @Test
    fun `typed text works too and a provider error is said out loud instead of closing`() = runBlocking {
        val failing = object : LlmProvider {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse =
                throw com.controlxia.brain.llm.LlmException("rate", statusCode = 429)
        }
        val session = CascadeLiveSession({ listOf(groq) }, { "" }, { ByteArray(2) }, providerFactory = { failing })
        session.connect(setup)
        val events = async(Dispatchers.Default) { session.events.takeWhile { it != LiveEvent.TurnComplete }.toList() }
        session.sendText("hola")
        val got = withTimeout(5_000) { events.await() }
        session.close()
        assertTrue(got.filterIsInstance<LiveEvent.ModelTranscript>().single().text.contains("limitando"))
        assertTrue(got.none { it is LiveEvent.Failed || it is LiveEvent.Closed })
    }

    @Test
    fun `it refuses to start without a brain or without transcription`() = runBlocking {
        val noBrain = CascadeLiveSession({ emptyList() }, { "" }, { null })
        assertTrue(assertFailsWith<LiveException> { noBrain.connect(setup) }.message!!.contains("Cerebro"))
        val noWhisper = CascadeLiveSession({ listOf(groq) }, { "" }, { null }, readiness = { "Falta Whisper" })
        assertEquals("Falta Whisper", assertFailsWith<LiveException> { noWhisper.connect(setup) }.message)
        assertNull(CascadeLiveSession({ listOf(groq) }, { "" }, { null }).let { it.connect(setup); null })
    }

    private class RecordingLlm(private val replies: List<LlmResponse>) : LlmProvider {
        val tools = mutableListOf<List<String>>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse {
            this.tools += tools.map { it.name }
            return replies[this.tools.size - 1]
        }
    }

    private fun fakeTool(name: String) = com.controlxia.brain.tools.tool(name, name, com.controlxia.brain.tools.ActionCategory.INFO) { ToolResult("ok") }

    @Test
    fun `only the groups the request needs are sent, and load_tools adds more without bothering the controller`() = runBlocking {
        val groups = listOf(
            com.controlxia.brain.tools.ToolGroup("basico", "lo básico", emptyList(), listOf(fakeTool("open_app")), alwaysOn = true),
            com.controlxia.brain.tools.ToolGroup("pantalla", "tocar botones", listOf("boton"), listOf(fakeTool("screen_tap"))),
            com.controlxia.brain.tools.ToolGroup("pizarra", "tarjetas", listOf("tarjeta"), listOf(fakeTool("overlay_card"))),
        )
        val all = listOf("open_app", "screen_tap", "overlay_card", "end_live").map { ToolSpec(it, it, JsonObject(emptyMap())) }
        val load = ToolCall("9", "load_tools", JsonObject(mapOf("group" to JsonPrimitive("pizarra"))))
        val llm = RecordingLlm(listOf(
            LlmResponse("", listOf(load), ChatMessage(ChatRole.ASSISTANT, "", toolCalls = listOf(load))),
            text("Listo."),
        ))
        val session = CascadeLiveSession({ listOf(groq) }, { "" }, { ByteArray(2) }, providerFactory = { llm }, toolGroups = { groups })
        session.connect(setup.copy(tools = all))
        val events = async(Dispatchers.Default) { session.events.takeWhile { it != LiveEvent.TurnComplete }.toList() }
        session.sendText("tocá el botón aceptar")
        val got = withTimeout(5_000) { events.await() }
        session.close()

        assertEquals(listOf("open_app", "screen_tap", "end_live", "load_tools"), llm.tools[0])
        assertTrue("overlay_card" in llm.tools[1] && "load_tools" !in llm.tools[1])
        assertTrue(got.none { it is LiveEvent.ToolCall })
    }
}
