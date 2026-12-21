package com.controlxia.windows

import com.controlxia.brain.agent.ToolGate
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.tool
import com.controlxia.windows.actions.SceneDiff
import com.controlxia.windows.actions.ScreenElement
import com.controlxia.windows.actions.ScreenSnapshot
import com.controlxia.windows.actions.StepsTool
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StepsTest {
    private fun snap(title: String, vararg names: String) =
        ScreenSnapshot("word", title, names.mapIndexed { i, n -> ScreenElement(i + 1, n, "botón", 0, 0, 1, 1) })
    private val log = mutableListOf<String>()
    private fun fake(name: String, cat: ActionCategory = ActionCategory.SCREEN_CONTROL, fail: Boolean = false) =
        tool(name, "x", cat) { args -> log += "$name $args"; ToolResult(if (fail) "falló" else "ok", isError = fail) }
    private val tools = listOf(fake("screen_tap"), fake("type_text"), fake("press_keys", fail = true), fake("computer")).associateBy { it.spec.name }
    private fun steps(json: String) = buildJsonObject { put("steps", Json.parseToJsonElement(json)) }
    private fun stepsTool(policy: PermissionPolicy = PermissionPolicy.ALLOW) =
        StepsTool({ tools[it] }, { ToolGate({ policy }, { true }) }, { snap("Doc1", "Guardar") })

    @Test fun `scene diff`() {
        assertEquals("Ahora la ventana activa es «Guardar como» (word).", SceneDiff.between(snap("Doc1"), snap("Guardar como")))
        assertTrue(SceneDiff.between(snap("D", "A"), snap("D", "A", "B")).contains("Apareció: «B»"))
        assertTrue(SceneDiff.between(snap("D", "A"), snap("D")).contains("Ya no está: «A»"))
        assertEquals("La pantalla no cambió.", SceneDiff.between(snap("D", "A"), snap("D", "A")))
        assertEquals("", SceneDiff.between(snap("D"), null))
    }

    @Test fun `runs steps in order with flat arguments`() = runTest {
        val r = stepsTool().run(steps("""[{"tool":"screen_tap","number":3},{"tool":"wait","ms":10},{"tool":"type_text","text":"hola"}]"""))
        assertFalse(r.isError)
        assertEquals(listOf("""screen_tap {"number":3}""", """type_text {"text":"hola"}"""), log)
        assertTrue(r.text.startsWith("Hecho: 1) screen_tap 3; 2) esperé; 3) type_text hola"))
    }

    @Test fun `stops at first failure and says which step`() = runTest {
        val r = stepsTool().run(steps("""[{"tool":"screen_tap","number":1},{"tool":"press_keys","keys":"ctrl+s"},{"tool":"type_text","text":"x"}]"""))
        assertTrue(r.isError); assertTrue(r.text.contains("Paso 2")); assertEquals(2, log.size)
    }

    @Test fun `rejects tools outside the list and too many steps`() = runTest {
        assertTrue(stepsTool().run(steps("""[{"tool":"power_off"}]""")).isError)
        val many = (1..13).joinToString(",", "[", "]") { """{"tool":"screen_tap","number":1}""" }
        assertTrue(stepsTool().run(steps(many)).isError); assertTrue(log.isEmpty())
    }

    @Test fun `numbered steps stop when another window shows up in the middle`() = runTest {
        var fg = "word — Doc1"
        val tap = tool("screen_tap", "x", ActionCategory.SCREEN_CONTROL) { args -> log += "screen_tap $args"; fg = "word — Guardar como"; ToolResult("ok") }
        val all = tools + ("screen_tap" to tap)
        val tool = StepsTool({ all[it] }, { ToolGate({ PermissionPolicy.ALLOW }, { true }) }, { snap("Doc1") }, foreground = { fg })
        val r = tool.run(steps("""[{"tool":"screen_tap","number":3},{"tool":"screen_tap","number":5}]"""))
        assertTrue(r.isError)
        assertTrue(r.text.contains("La ventana cambió a «word — Guardar como»"), r.text)
        assertTrue(r.text.contains("1) screen_tap 3"))
        assertEquals(1, log.size)
        // Por nombre sí sigue: el elemento se busca en la ventana nueva.
        fg = "word — Doc1"; log.clear()
        assertFalse(tool.run(steps("""[{"tool":"screen_tap","number":3},{"tool":"screen_tap","label":"Guardar"}]""")).isError)
        assertEquals(2, log.size)
    }

    @Test fun `opening a program in the batch does not count as an unexpected window`() = runTest {
        var fg = "explorer — Escritorio"
        val open = tool("open_app", "x", ActionCategory.OPEN_APPS) { fg = "notepad — Sin título"; ToolResult("ok") }
        val all = tools + ("open_app" to open)
        val tool = StepsTool({ all[it] }, { ToolGate({ PermissionPolicy.ALLOW }, { true }) }, { snap("x") }, foreground = { fg })
        assertFalse(tool.run(steps("""[{"tool":"open_app","app_name":"bloc de notas"},{"tool":"screen_tap","number":2}]""")).isError)
    }

    @Test fun `each step goes through the gate`() = runTest {
        val r = stepsTool(PermissionPolicy.BLOCK).run(steps("""[{"tool":"screen_tap","number":1}]"""))
        assertTrue(r.isError); assertTrue(log.isEmpty())
    }

    @Test fun `validates everything before running anything and refuses looking inside a batch`() = runTest {
        val r = stepsTool().run(steps("""[{"tool":"screen_tap","number":1},{"tool":"computer","action":"screenshot"}]"""))
        assertTrue(r.isError); assertTrue(r.text.contains("Paso 2")); assertTrue(log.isEmpty())
    }

    @Test fun `the same key can repeat inside a batch`() = runTest {
        val five = (1..5).joinToString(",", "[", "]") { """{"tool":"computer","action":"key","keys":"left"}""" }
        val r = stepsTool().run(steps(five))
        assertFalse(r.isError); assertEquals(5, log.size)
    }

    @Test fun `waits are capped`() = runTest {
        val r = stepsTool().run(steps("""[{"tool":"wait","ms":999999}]"""))
        assertFalse(r.isError)
        assertEquals(3000, testScheduler.currentTime)
    }
}
