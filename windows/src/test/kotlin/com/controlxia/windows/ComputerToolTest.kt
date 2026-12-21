package com.controlxia.windows

import com.controlxia.brain.tools.ActionCategory
import com.controlxia.windows.actions.ComputerTool
import com.controlxia.windows.actions.CursorAnimator
import com.controlxia.windows.actions.HeldInputTracker
import com.controlxia.windows.actions.InputDriver
import com.controlxia.windows.actions.MouseButton
import com.controlxia.windows.actions.MouseSpeed
import com.controlxia.windows.actions.ScreenElement
import com.controlxia.windows.screen.CoordinateMode
import com.controlxia.windows.screen.ScreenShooter
import com.controlxia.windows.screen.ShotMapping
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.awt.Point
import java.awt.Rectangle
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ComputerToolTest {
    private class FakeInput : InputDriver {
        val log = mutableListOf<String>(); var pos = Point(0, 0)
        override fun position() = pos
        override fun move(p: Point) { pos = p; log += "move ${p.x},${p.y}" }
        override fun press(b: MouseButton) { log += "press $b" }
        override fun release(b: MouseButton) { log += "release $b" }
        override fun click(b: MouseButton, count: Int) { log += "click $b $count" }
        override fun wheel(notches: Int, horizontal: Boolean) { log += "wheel $notches $horizontal" }
        override fun type(text: String) { log += "type $text" }
        override fun keys(codes: List<Int>) { log += "keys $codes" }
        override fun keyDown(code: Int) { log += "down $code" }
        override fun keyUp(code: Int) { log += "up $code" }
    }
    private val input = FakeInput()
    private val send = ScreenElement(12, "Enviar", "botón", 900, 500, 100, 40)
    private val save = ScreenElement(3, "Guardar", "botón", 100, 100, 80, 30)
    private val shooter = ScreenShooter({ BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB) }, { Rectangle(0, 0, 1920, 1080) }, { listOf(send, save) }, { 1.0 })
    private fun computer(live: Boolean = false) = ComputerTool(shooter, input, CursorAnimator(input::move, input::position) { MouseSpeed.INSTANT },
        { CoordinateMode.NORMALIZED_1000 }, live = live, settleMs = 0)
    private fun args(vararg p: Pair<String, Any>) = buildJsonObject { p.forEach { (k, v) -> when (v) { is Int -> put(k, v); is Boolean -> put(k, v); else -> put(k, v.toString()) } } }
    private suspend fun ComputerTool.shot() = run(args("action" to "screenshot"))

    @Test fun `screenshot returns an image and lists the marks`() = runTest {
        val r = computer().shot(); assertNotNull(r.image); assertTrue(r.text.contains("12 botón «Enviar»"))
    }
    @Test fun `click with normalized coordinates`() = runTest {
        val c = computer(); c.shot(); c.run(args("action" to "click", "x" to 500, "y" to 500))
        assertEquals(listOf("move 960,540", "click LEFT 1"), input.log.takeLast(2))
    }
    @Test fun `live clicks by coordinates must land near a known element`() = runTest {
        val c = ComputerTool(shooter, input, CursorAnimator(input::move, input::position) { MouseSpeed.INSTANT },
            { CoordinateMode.NORMALIZED_1000 }, live = true, settleMs = 0, strictTargets = { true })
        shooter.shoot(CoordinateMode.NORMALIZED_1000, true)
        val far = c.run(args("action" to "click", "x" to 10, "y" to 990))
        assertTrue(far.isError); assertTrue(far.text.contains("no hice clic"))
        assertTrue(input.log.none { it.startsWith("click") })
        assertFalse(c.run(args("action" to "click", "x" to 500, "y" to 500)).isError)
        assertTrue(input.log.last().startsWith("click"))
    }
    @Test fun `click by element uses its center`() = runTest {
        val c = computer(); c.shot(); c.run(args("action" to "click", "element" to 3))
        assertEquals("move 140,115", input.log[input.log.size - 2])
        assertTrue(c.run(args("action" to "click", "element" to 99)).isError)
    }
    @Test fun `double and right click`() = runTest {
        val c = computer(); c.shot()
        c.run(args("action" to "double_click", "x" to 10, "y" to 10)); c.run(args("action" to "right_click", "x" to 10, "y" to 10))
        assertTrue("click LEFT 2" in input.log && "click RIGHT 1" in input.log)
    }
    @Test fun `drag along a path draws`() = runTest {
        val c = computer(); c.shot(); input.log.clear()
        c.run(args("action" to "drag", "path" to "0,0 500,0 500,500"))
        assertEquals(listOf("move 0,0", "press LEFT", "move 960,0", "move 960,540", "release LEFT"), input.log)
    }
    @Test fun `drag from a point to an end point`() = runTest {
        val c = computer(); c.shot(); input.log.clear()
        c.run(args("action" to "drag", "x" to 0, "y" to 0, "end_x" to 500, "end_y" to 500))
        assertEquals(listOf("move 0,0", "press LEFT", "move 960,540", "release LEFT"), input.log)
        assertTrue(c.run(args("action" to "drag", "path" to "1,1")).isError)
    }
    @Test fun `keys and typing`() = runTest {
        val c = computer(); c.shot()
        c.run(args("action" to "key", "keys" to "ctrl+shift+s")); assertEquals("keys [17, 16, 83]", input.log.last())
        c.run(args("action" to "type", "text" to "hola", "press_enter" to true)); assertEquals(listOf("type hola", "keys [10]"), input.log.takeLast(2))
        assertTrue(c.run(args("action" to "key", "keys" to "nada+x")).isError)
        c.run(args("action" to "key_down", "keys" to "shift")); assertEquals("down 16", input.log.last())
        assertTrue(c.run(args("action" to "key_down", "keys" to "ctrl+a")).isError)
    }
    @Test fun `long text is typed in pieces and capped`() = runTest {
        val c = computer(); c.shot(); input.log.clear()
        val r = c.run(args("action" to "type", "text" to "a".repeat(100)))
        assertEquals(listOf(40, 40, 20), input.log.map { it.removePrefix("type ").length })
        assertTrue(r.text.contains("100 caracteres"))
        input.log.clear()
        val capped = c.run(args("action" to "type", "text" to "b".repeat(ComputerTool.MAX_TYPE_CHARS + 500)))
        assertEquals(ComputerTool.MAX_TYPE_CHARS, input.log.sumOf { it.removePrefix("type ").length })
        assertTrue(capped.text.contains("demasiado largo"))
    }
    @Test fun `held inputs are released together`() {
        val tracker = HeldInputTracker(input)
        tracker.press(MouseButton.LEFT); tracker.keyDown(16); tracker.keyDown(17); tracker.keyUp(17); input.log.clear()
        tracker.releaseAll()
        assertEquals(listOf("release LEFT", "up 16"), input.log)
        input.log.clear(); tracker.releaseAll()
        assertTrue(input.log.isEmpty())
    }
    @Test fun `scroll at a point`() = runTest {
        val c = computer(); c.shot()
        c.run(args("action" to "scroll", "x" to 500, "y" to 500, "direction" to "down", "amount" to 3))
        assertEquals(listOf("move 960,540", "wheel 3 false"), input.log.takeLast(2))
        c.run(args("action" to "scroll", "x" to 500, "y" to 500, "direction" to "left", "amount" to 3)); assertEquals("wheel -3 true", input.log.last())
    }
    @Test fun `sensitive targets ask`() = runTest {
        val c = computer(); c.shot()
        assertEquals(ActionCategory.SENSITIVE, c.categoryFor(args("action" to "click", "element" to 12)))
        assertEquals(ActionCategory.SENSITIVE, c.categoryFor(args("action" to "click", "x" to 495, "y" to 480)))   // cae dentro de «Enviar»
        assertEquals(ActionCategory.INPUT_CONTROL, c.categoryFor(args("action" to "click", "x" to 100, "y" to 100)))
        assertEquals(ActionCategory.SCREEN_READ, c.categoryFor(args("action" to "screenshot")))
        assertEquals(ActionCategory.INFO, c.categoryFor(args("action" to "wait")))
        assertEquals("¿Toco «Enviar»?", c.confirmationQuestion(args("action" to "click", "element" to 12)))
    }
    @Test fun `live mode detects a sensitive button without marks`() = runTest {
        // En vivo la captura se adopta sin marcas: la categoría sale de leer UI Automation ahora.
        shooter.adopt(ShotMapping(Rectangle(0, 0, 1920, 1080), 1366, 768, CoordinateMode.NORMALIZED_1000))
        val c = computer(live = true)
        val onSend = args("action" to "click", "x" to 495, "y" to 480)
        assertEquals(ActionCategory.INPUT_CONTROL, c.categoryFor(onSend))                 // la versión sin consulta no lo ve
        assertEquals(ActionCategory.SENSITIVE, c.categoryNow(onSend))
        assertEquals("¿Toco «Enviar»?", c.confirmationQuestionNow(onSend))
        assertEquals(ActionCategory.SENSITIVE, c.categoryNow(args("action" to "drag", "path" to "495,480 600,600")))
        assertEquals(ActionCategory.INPUT_CONTROL, c.categoryNow(args("action" to "click", "x" to 100, "y" to 100)))
        assertEquals(ActionCategory.INPUT_CONTROL, c.categoryNow(args("action" to "scroll", "x" to 495, "y" to 480)))
        assertEquals(ActionCategory.INFO, c.categoryNow(args("action" to "wait")))
    }
    @Test fun `scrolls and keys may repeat but clicks count`() {
        val c = computer()
        assertFalse(c.countsAsRepeat(args("action" to "scroll", "direction" to "down")))
        assertFalse(c.countsAsRepeat(args("action" to "key", "keys" to "down")))
        assertTrue(c.countsAsRepeat(args("action" to "click", "x" to 1, "y" to 1)))
        assertTrue(c.countsAsRepeat(args("action" to "type", "text" to "a")))
    }
    @Test fun `fresh screenshot after acting except in live mode`() = runTest {
        val c = computer(); c.shot(); assertNotNull(c.run(args("action" to "click", "x" to 1, "y" to 1)).image)
        val live = computer(live = true)
        assertNull(live.run(args("action" to "click", "x" to 1, "y" to 1)).image)
        assertFalse(live.spec.parameters.toString().contains("\"screenshot\""))
        assertTrue(live.run(args("action" to "screenshot")).isError)
    }
    @Test fun `out of range coordinates are clamped`() = runTest {
        val c = computer(); c.shot(); c.run(args("action" to "click", "x" to 1_500, "y" to -20))
        assertEquals("move 1918,0", input.log[input.log.size - 2])
    }
    @Test fun `zoom returns a crop and a click without target is an error`() = runTest {
        val c = computer(); c.shot()
        val z = c.run(args("action" to "zoom", "x" to 0, "y" to 0, "end_x" to 300, "end_y" to 300))
        assertNotNull(z.image); assertTrue(z.text.contains("captura completa"))
        assertTrue(c.run(args("action" to "click")).isError)
    }
}
