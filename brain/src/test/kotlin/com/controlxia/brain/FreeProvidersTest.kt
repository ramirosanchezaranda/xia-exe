package com.controlxia.brain

import com.controlxia.brain.llm.ChatMessage
import com.controlxia.brain.llm.ChatRole
import com.controlxia.brain.llm.ImageData
import com.controlxia.brain.llm.LlmConfig
import com.controlxia.brain.llm.LlmDiagnostics
import com.controlxia.brain.llm.LlmException
import com.controlxia.brain.llm.LlmProviderFactory
import com.controlxia.brain.llm.LlmProviderType
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FreeProvidersTest {
    private val ok = """{"choices":[{"message":{"content":"OK"}}]}"""
    private val toolFailed = """{"error":{"message":"Failed to call a function","type":"invalid_request_error","code":"tool_use_failed"}}"""

    @Test fun `free providers speak the OpenAI API with their own address`() {
        for (t in listOf(LlmProviderType.GROQ, LlmProviderType.OPENROUTER, LlmProviderType.CEREBRAS)) {
            assertTrue(t.openAiWire); assertTrue(t.defaultBaseUrl!!.startsWith("https://")); assertTrue(t.needsApiKey)
        }
    }

    @Test fun `lists chat models and leaves out audio and embeddings`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"whisper-large-v3"},{"id":"llama-x"},{"id":"nomic-embed-text"},{"id":"gemma:free"}]}"""))
            val models = LlmDiagnostics.listModels(LlmProviderType.GROQ, "k", server.url("/openai/v1").toString())
            assertEquals(listOf("gemma:free", "llama-x"), models)
            val req = server.takeRequest()
            assertEquals("/openai/v1/models", req.path)
            assertEquals("Bearer k", req.getHeader("Authorization"))
        }
    }

    @Test fun `groq tool_use_failed is retried once`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody(toolFailed))
            server.enqueue(MockResponse().setBody(ok))
            val p = LlmProviderFactory.create(LlmConfig(LlmProviderType.GROQ, "k", "llama-x", server.url("/v1").toString()))
            assertEquals("OK", p.complete(listOf(ChatMessage(ChatRole.USER, "hola"))).text)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun `twice tool_use_failed gives a clear message`() = runTest {
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setResponseCode(400).setBody(toolFailed)) }
            val p = LlmProviderFactory.create(LlmConfig(LlmProviderType.GROQ, "k", "llama-x", server.url("/v1").toString()))
            val e = assertFailsWith<LlmException> { p.complete(listOf(ChatMessage(ChatRole.USER, "hola"))) }
            assertTrue(e.message!!.contains("modelo más grande"))
            assertTrue(e.spokenMessage.contains("herramienta"))
        }
    }

    @Test fun `images are not sent to models that do not see them`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(ok))
            server.enqueue(MockResponse().setBody(ok))
            val shot = listOf(ChatMessage(ChatRole.USER, "mirá", images = listOf(ImageData("AAAA"))))
            LlmProviderFactory.create(LlmConfig(LlmProviderType.GROQ, "k", "openai/gpt-oss-120b", server.url("/v1").toString())).complete(shot)
            val textOnly = server.takeRequest().body.readUtf8()
            assertFalse(textOnly.contains("image_url")); assertTrue(textOnly.contains("no ve imágenes"))
            LlmProviderFactory.create(LlmConfig(LlmProviderType.GROQ, "k", "meta-llama/llama-4-scout", server.url("/v1").toString())).complete(shot)
            assertTrue(server.takeRequest().body.readUtf8().contains("image_url"))
        }
    }
}
