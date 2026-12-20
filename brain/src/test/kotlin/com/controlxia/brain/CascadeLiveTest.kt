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
}
