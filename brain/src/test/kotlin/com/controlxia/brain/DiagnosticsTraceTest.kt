package com.controlxia.brain

import com.controlxia.brain.agent.Assistant
import com.controlxia.brain.llm.ChatMessage
import com.controlxia.brain.llm.ChatRole
import com.controlxia.brain.llm.HttpJson
import com.controlxia.brain.llm.LlmConfig
import com.controlxia.brain.llm.LlmProvider
import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.brain.llm.LlmResponse
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.PermissionPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import kotlin.test.Test
import kotlin.test.assertTrue

class DiagnosticsTraceTest {

    @Test
    fun `a cancelled request is cut at once instead of holding the assistant until the timeout`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.start()
        try {
            val call = async(Dispatchers.Default) { HttpJson.post(server.url("/x").toString(), emptyMap(), JsonObject(emptyMap())) }
            delay(300)
            val started = System.currentTimeMillis()
            withTimeout(2_000) {
                call.cancel()
                call.join()
            }
            assertTrue(System.currentTimeMillis() - started < 2_000)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `the assistant writes each step to the log, and says it is still thinking when the model is slow`() = runBlocking {
        val log = mutableListOf<String>()
        val progress = mutableListOf<String>()
        val slow = object : LlmProvider {
            override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse {
                delay(7_000)
                return LlmResponse("Hola.", emptyList(), ChatMessage(ChatRole.ASSISTANT, "Hola."))
            }
        }
        val assistant = Assistant(
            llmConfigs = { listOf(LlmConfig(LlmProviderType.OLLAMA, "", "qwen3:8b")) },
            tools = { emptyList() },
            permissions = { PermissionPolicy.ALLOW },
            confirmer = { true },
            systemPrompt = { "Sos Xia." },
            providerFactory = { slow },
            trace = { synchronized(log) { log += it } },
        )
        val reply = assistant.process("hola") { synchronized(progress) { progress += it } }
        assertTrue(reply.spoken.contains("Hola"))
        assertTrue(log.any { it.startsWith("pedido: «hola»") }, log.toString())
        assertTrue(log.any { it.startsWith("paso 1: OLLAMA/qwen3:8b") }, log.toString())
        assertTrue(log.any { it.startsWith("qwen3:8b respondió en") }, log.toString())
        assertTrue(log.any { it.startsWith("listo en") }, log.toString())
        assertTrue(progress.any { it.startsWith("qwen3:8b sigue pensando") }, progress.toString())
    }
}
