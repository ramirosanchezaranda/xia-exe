package com.controlxia.brain

import com.controlxia.brain.agent.ToolGate
import com.controlxia.brain.llm.LlmProgress
import com.controlxia.brain.llm.ToolCall
import com.controlxia.brain.llm.TokenBudget
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Confirmer
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.tool
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TokenBudgetTest {
    @AfterTest fun reset() {
        TokenBudget.clear()
        TokenBudget.clock = System::currentTimeMillis
    }

    @Test
    fun `after learning the limit, a request that would pass it waits and says so`() = runTest {
        var now = 0L
        TokenBudget.clock = { now }
        val key = TokenBudget.key("https://api.groq.com/openai/v1/chat/completions", "openai/gpt-oss-20b")
        // Sin límite conocido no se espera nada.
        TokenBudget.reserve(key, 3_000)
        TokenBudget.onRateLimited(key, "Limit 8000, Used 7688, Requested 3614. Please try again in 2s", 2_000)
        val notices = mutableListOf<String>()
        val clockDriver = backgroundScope.launch {
            while (true) { kotlinx.coroutines.delay(1_000); now += 1_000 }
        }
        withContext(LlmProgress { notices += it }) { TokenBudget.reserve(key, 3_000) }
        // 3.000 + 3.000 entra en el 85 % de 8.000; un tercero de 3.000 ya no: espera a que salga el primero.
        val before = now
        withContext(LlmProgress { notices += it }) { TokenBudget.reserve(key, 3_000) }
        clockDriver.cancel()
        assertTrue(before >= 2_000, "esperó el bloqueo del 429: $before")
        assertTrue(now >= 60_000, "esperó a que se libere el minuto: $now")
        assertTrue(notices.any { it.startsWith("Espero") && it.contains("límite gratis") }, notices.toString())
    }

    @Test
    fun `looking at the screen again after an action is not a repeat`() = runBlocking {
        val gate = ToolGate({ PermissionPolicy.ALLOW }, object : Confirmer { override suspend fun confirm(question: String) = true })
        val read = tool("screen_read", "lee", ActionCategory.SCREEN_CONTROL) { ToolResult("ventana") }
        val keys = tool("press_keys", "teclas", ActionCategory.SCREEN_CONTROL) { ToolResult("ok") }
        val empty = JsonObject(emptyMap())
        repeat(2) { assertFalse(gate.run(read, ToolCall("r", "screen_read", empty)).result.isError) }
        assertTrue(gate.run(read, ToolCall("r", "screen_read", empty)).result.isError, "tres lecturas seguidas sin hacer nada sí es repetir")
        gate.run(keys, ToolCall("k", "press_keys", empty))
        assertEquals("ventana", gate.run(read, ToolCall("r", "screen_read", empty)).result.text)
    }
}
