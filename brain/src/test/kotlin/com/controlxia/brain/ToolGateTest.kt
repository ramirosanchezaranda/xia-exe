package com.controlxia.brain

import com.controlxia.brain.agent.ActionStatus
import com.controlxia.brain.agent.ToolGate
import com.controlxia.brain.llm.ToolCall
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Confirmer
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.tool
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolGateTest {
    private fun call(name: String, args: String = "{}") = ToolCall("id", name, Json.parseToJsonElement(args).jsonObject)
    private fun fake(name: String, cat: ActionCategory, onRun: () -> Unit = {}) =
        tool(name, "x", cat) { onRun(); ToolResult("ok") }
    private class CountingConfirmer(var answer: Boolean = true) : Confirmer {
        var asked = 0
        override suspend fun confirm(question: String): Boolean { asked++; return answer }
    }

    @Test fun `allowed tool runs and reports DONE`() = runTest {
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer())
        val out = gate.run(fake("a", ActionCategory.INFO), call("a"))
        assertEquals("ok", out.result.text)
        assertEquals(ActionStatus.DONE, out.action!!.status)
    }

    @Test fun `blocked category never runs`() = runTest {
        var ran = false
        val gate = ToolGate({ PermissionPolicy.BLOCK }, CountingConfirmer())
        val out = gate.run(fake("a", ActionCategory.POWER) { ran = true }, call("a"))
        assertFalse(ran); assertTrue(out.result.isError)
        assertEquals(ActionStatus.BLOCKED, out.action!!.status)
        assertEquals("Acción bloqueada por el usuario en la configuración.", out.result.text)
    }

    @Test fun `ask approves a category once until reset`() = runTest {
        val c = CountingConfirmer()
        val gate = ToolGate({ PermissionPolicy.ASK }, c)
        gate.run(fake("a", ActionCategory.CLOSE_APPS), call("a", """{"n":1}"""))
        gate.run(fake("a", ActionCategory.CLOSE_APPS), call("a", """{"n":2}"""))
        assertEquals(1, c.asked)
        gate.reset()
        gate.run(fake("a", ActionCategory.CLOSE_APPS), call("a", """{"n":3}"""))
        assertEquals(2, c.asked)
    }

    @Test fun `sensitive asks every time`() = runTest {
        val c = CountingConfirmer()
        val gate = ToolGate({ PermissionPolicy.ASK }, c)
        repeat(2) { gate.run(fake("s", ActionCategory.SENSITIVE), call("s", """{"n":$it}""")) }
        assertEquals(2, c.asked)
    }

    @Test fun `the gate asks with the category computed now`() = runTest {
        val c = CountingConfirmer()
        val gate = ToolGate({ if (it == ActionCategory.SENSITIVE) PermissionPolicy.ASK else PermissionPolicy.ALLOW }, c)
        val dynamic = object : com.controlxia.brain.tools.DynamicCategory {
            private val base = fake("d", ActionCategory.INPUT_CONTROL)
            override val spec get() = base.spec
            override val category get() = base.category
            override suspend fun categoryNow(args: kotlinx.serialization.json.JsonObject) = ActionCategory.SENSITIVE
            override suspend fun confirmationQuestionNow(args: kotlinx.serialization.json.JsonObject) = "¿Toco «Pagar»?"
            override suspend fun run(args: kotlinx.serialization.json.JsonObject) = ToolResult("ok")
        }
        gate.run(dynamic, call("d"))
        assertEquals(1, c.asked)
    }

    @Test fun `denial is reported`() = runTest {
        val gate = ToolGate({ PermissionPolicy.ASK }, CountingConfirmer(answer = false))
        val out = gate.run(fake("a", ActionCategory.POWER), call("a"))
        assertTrue(out.denied); assertEquals(ActionStatus.DENIED, out.action!!.status)
    }

    @Test fun `third identical call is refused until resetRepeats`() = runTest {
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer(), maxIdenticalCalls = 2)
        val t = fake("a", ActionCategory.INFO)
        gate.run(t, call("a")); gate.run(t, call("a"))
        assertTrue(gate.run(t, call("a")).result.text.startsWith("No repitas esta acción"))
        gate.resetRepeats()
        assertEquals("ok", gate.run(t, call("a")).result.text)
    }

    @Test fun `beforeRun runs before the tool and exceptions become FAILED`() = runTest {
        val order = mutableListOf<String>()
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer(), beforeRun = { _, _ -> order += "before"; null })
        val boom = tool("b", "x", ActionCategory.INFO) { order += "run"; error("se rompió") }
        val out = gate.run(boom, call("b"))
        assertEquals(listOf("before", "run"), order)
        assertEquals(ActionStatus.FAILED, out.action!!.status)
        assertEquals("Error al ejecutar b: se rompió", out.result.text)
    }

    @Test fun `beforeRun can skip a tool with a reason`() = runTest {
        var ran = false
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer(), beforeRun = { _, _ -> "No lo hice: el usuario siguió usando la PC más de un minuto." })
        val out = gate.run(fake("a", ActionCategory.SCREEN_CONTROL) { ran = true }, call("a"))
        assertFalse(ran); assertTrue(out.result.isError)
        assertEquals(ActionStatus.FAILED, out.action!!.status)
        assertEquals("No lo hice: el usuario siguió usando la PC más de un minuto.", out.result.text)
    }

    @Test fun `unknown tool returns error without action`() = runTest {
        val out = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer()).run(null, call("zzz"))
        assertEquals("La herramienta zzz no existe o está bloqueada.", out.result.text)
        assertNull(out.action)
    }

    @Test fun `a tool can opt out of the repeat guard`() = runTest {
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer(), maxIdenticalCalls = 2)
        val scroll = object : com.controlxia.brain.tools.Tool {
            private val base = fake("scroll", ActionCategory.INFO)
            override val spec get() = base.spec
            override val category get() = base.category
            override fun countsAsRepeat(args: kotlinx.serialization.json.JsonObject) = false
            override suspend fun run(args: kotlinx.serialization.json.JsonObject) = ToolResult("ok")
        }
        repeat(5) { assertFalse(gate.run(scroll, call("scroll")).result.isError) }
    }

    @Test fun `calls inside a batch do not count as repeats`() = runTest {
        val gate = ToolGate({ PermissionPolicy.ALLOW }, CountingConfirmer())
        val t = fake("key", ActionCategory.INFO)
        repeat(5) { assertFalse(gate.run(t, call("key", """{"k":"left"}"""), countRepeats = false).result.isError) }
        // y tampoco gastan el cupo de la llamada suelta
        assertFalse(gate.run(t, call("key", """{"k":"left"}""")).result.isError)
    }
}
