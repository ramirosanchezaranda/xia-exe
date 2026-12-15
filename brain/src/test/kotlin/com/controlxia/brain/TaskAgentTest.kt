package com.controlxia.brain

import com.controlxia.brain.agent.Assistant
import com.controlxia.brain.agent.ConversationMemory
import com.controlxia.brain.llm.ChatMessage
import com.controlxia.brain.llm.ChatRole
import com.controlxia.brain.llm.ImageData
import com.controlxia.brain.llm.LlmConfig
import com.controlxia.brain.llm.LlmProvider
import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.brain.llm.LlmResponse
import com.controlxia.brain.llm.ToolCall
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.ToolGroup
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.tool
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TaskAgentTest {
    private class Recording(vararg r: LlmResponse) : LlmProvider {
        val queue = ArrayDeque(r.toList()); val seen = mutableListOf<List<ChatMessage>>()
        override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse { seen += messages; return queue.removeFirst() }
    }
    private fun call(name: String, n: Int = 0): LlmResponse {
        val c = ToolCall("id_${name}_$n", name, buildJsonObject { put("n", n) })
        return LlmResponse("", listOf(c), ChatMessage(ChatRole.ASSISTANT, "", toolCalls = listOf(c)))
    }
    private fun text(t: String) = LlmResponse(t, emptyList(), ChatMessage(ChatRole.ASSISTANT, t))
    private val img = ImageData("AAAA", "image/jpeg")
    private lateinit var agent: Assistant
    private fun agent(groups: List<ToolGroup>, byModel: Map<String, LlmProvider>, screen: Boolean = false) = Assistant(
        llmConfigs = { listOf(LlmConfig(LlmProviderType.OLLAMA, "", "main")) },
        tools = { emptyList() }, permissions = { PermissionPolicy.ALLOW }, confirmer = { true }, systemPrompt = { "s" },
        providerFactory = { byModel.getValue(it.model) }, toolGroups = { groups },
        screenConfigs = { if (screen) listOf(LlmConfig(LlmProviderType.GEMINI, "k", "vision")) else emptyList() },
    ).also { agent = it }

    @Test fun `steer adds the user's words between steps`() = runTest {
        val tap = tool("computer", "x", ActionCategory.INPUT_CONTROL) { agent.steer("agregá los números más rápido"); ToolResult("ok") }
        val p = Recording(call("computer"), text("Listo"))
        val progress = mutableListOf<String>()
        agent(listOf(ToolGroup("pantalla", "p", emptyList(), listOf(tap), alwaysOn = true)), mapOf("main" to p)).process("dibujá un reloj") { progress += it }
        assertTrue(p.seen[1].any { it.role == ChatRole.USER && it.content.contains("«agregá los números más rápido»") })
        assertTrue("Entendido: agregá los números más rápido" in progress)
        assertFalse(agent.steer("otra cosa"))
    }
    @Test fun `a correction that arrives with the final answer keeps the task going`() = runTest {
        val p = object : LlmProvider {
            var calls = 0
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse {
                calls++
                if (calls == 1) { agent.steer("y en rojo"); return text("¿Qué tamaño?") }
                return text("Lo hago en rojo")
            }
        }
        val reply = agent(emptyList(), mapOf("main" to p)).process("dibujá un círculo")
        assertEquals(2, p.calls); assertEquals("Lo hago en rojo", reply.spoken)
    }
    @Test fun `steer is refused when idle`() {
        agent(emptyList(), emptyMap()); assertFalse(agent.steer("hola"))
    }
    @Test fun `only the last three screenshots stay in context`() = runTest {
        val shot = tool("computer", "x", ActionCategory.SCREEN_READ) { ToolResult("captura", image = img) }
        val p = Recording(*(0 until 5).map { call("computer", it) }.toTypedArray(), text("Listo"))
        agent(listOf(ToolGroup("pantalla", "p", emptyList(), listOf(shot), alwaysOn = true)), mapOf("main" to p)).process("mirá")
        val last = p.seen.last()
        assertEquals(3, last.sumOf { it.images.size })
        assertEquals(2, last.count { it.content.endsWith("(captura anterior omitida)") })
    }
    @Test fun `memory keeps the newest images`() {
        val m = ConversationMemory(); m.startTurn("x")
        repeat(4) { m.add(ChatMessage(ChatRole.TOOL, "c$it", images = listOf(img))) }
        val h = m.history(maxImages = 2)
        assertEquals(listOf(0, 0, 1, 1), h.drop(1).map { it.images.size })
    }
    @Test fun `screen tasks get a bigger step budget`() = runTest {
        val act = tool("computer", "x", ActionCategory.INPUT_CONTROL) { ToolResult("ok") }
        val p = Recording(*(0 until 20).map { call("computer", it) }.toTypedArray(), text("Listo, dibujé el reloj."))
        val reply = agent(listOf(ToolGroup("pantalla", "p", emptyList(), listOf(act), alwaysOn = true)), mapOf("main" to p)).process("dibujá un reloj")
        assertEquals("Listo, dibujé el reloj.", reply.spoken)
    }
    @Test fun `ordinary requests keep the short budget`() = runTest {
        val other = tool("get_time", "x", ActionCategory.INFO) { ToolResult("10") }
        val p = Recording(*(0 until 20).map { call("get_time", it) }.toTypedArray(), text("Listo"))
        val reply = agent(listOf(ToolGroup("basico", "b", emptyList(), listOf(other), alwaysOn = true)), mapOf("main" to p)).process("hacé algo")
        assertEquals("Límite de 15 pasos", reply.error)
    }
    @Test fun `screen model is used when the vision group is active`() = runTest {
        val main = Recording(text("Son las 10")); val vision = Recording(text("¿De qué tamaño?"))
        val groups = listOf(
            ToolGroup("basico", "b", emptyList(), listOf(tool("get_time", "h", ActionCategory.INFO) { ToolResult("10") }), alwaysOn = true),
            ToolGroup("pantalla", "p", listOf("dibuja"), listOf(tool("computer", "x", ActionCategory.INPUT_CONTROL) { ToolResult("ok") }), needsVision = true),
        )
        val a = agent(groups, mapOf("main" to main, "vision" to vision), screen = true)
        a.process("dibujá un círculo"); assertEquals(1, vision.seen.size); assertEquals(0, main.seen.size)
        a.process("qué hora es"); assertEquals(1, main.seen.size)
    }
}
