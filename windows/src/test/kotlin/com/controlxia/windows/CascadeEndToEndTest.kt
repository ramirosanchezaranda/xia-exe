package com.controlxia.windows

import com.controlxia.brain.live.CascadeLiveSession
import com.controlxia.brain.live.LiveProvider
import com.controlxia.brain.llm.ChatMessage
import com.controlxia.brain.llm.ChatRole
import com.controlxia.brain.llm.LlmConfig
import com.controlxia.brain.llm.LlmProvider
import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.brain.llm.LlmResponse
import com.controlxia.brain.llm.ToolCall
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.tool
import com.controlxia.windows.input.UserActivity
import com.controlxia.windows.live.LiveConfig
import com.controlxia.windows.live.LiveConfirmer
import com.controlxia.windows.live.LiveController
import com.controlxia.windows.live.LiveUsage
import com.controlxia.windows.overlay.OverlayBoard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/** El modo en vivo encadenado de punta a punta: micrófono (cuadros de 32 ms) → controlador → sesión → herramienta → voz. */
class CascadeEndToEndTest {

    @Test
    fun `speaking into the microphone runs the tool and the agent answers`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val opened = mutableListOf<String>()
        val openApp = tool("open_app", "Abre un programa", ActionCategory.OPEN_APPS) { opened += "notepad"; ToolResult("Abrí notepad.") }
        var asked = 0
        val llm = object : LlmProvider {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse {
                asked++
                return if (messages.none { it.role == ChatRole.TOOL }) {
                    val c = ToolCall("x", "open_app", JsonObject(emptyMap()))
                    LlmResponse("", listOf(c), ChatMessage(ChatRole.ASSISTANT, "", toolCalls = listOf(c)))
                } else LlmResponse("Listo.", emptyList(), ChatMessage(ChatRole.ASSISTANT, "Listo."))
            }
        }
        val audio = FakeAudio()
        val usageFile = Files.createTempFile("cxia-e2e", ".json").toFile().apply { delete() }
        val controller = LiveController(
            scope = scope,
            sessionFactory = {
                CascadeLiveSession(
                    configs = { listOf(LlmConfig(LlmProviderType.OPENAI_COMPATIBLE, "k", "m")) },
                    transcribe = { "abrí el bloc de notas" },
                    synthesize = { ByteArray(4_800) },
                    providerFactory = { llm },
                )
            },
            config = { LiveConfig(LiveProvider.CASCADE, "", "", "", "Xia", "") },
            tools = { listOf(openApp) },
            permissions = { PermissionPolicy.ALLOW },
            audio = audio,
            frameSource = { null },
            activity = UserActivity(System::currentTimeMillis),
            confirmer = LiveConfirmer({ null }),
            usage = LiveUsage(usageFile),
            dailyMinutes = { 0 },
            board = OverlayBoard(),
        )
        assertTrue(controller.start() == null)
        fun frames(ms: Int, amp: Int) = (0 until ms / 32).map { f ->
            ShortArray(512) { i -> (sin(2 * PI * 200 * (f * 512 + i) / 16_000) * amp).toInt().toShort() }
        }
        // Un micrófono de notebook normal: voz con poco volumen.
        (frames(400, 30) + frames(900, 1_500) + frames(1_200, 30)).forEach { audio.emit(it); delay(2) }
        val done = withTimeoutOrNull(5_000) { while (audio.played.size < 2) delay(20); true }
        controller.stop()
        scope.cancel()
        assertTrue(done == true, "no habló; preguntas al modelo: $asked, abrió: $opened, ui: ${controller.ui.value}")
        assertTrue(opened == listOf("notepad"))
    }
}
