package com.controlxia.windows

import com.controlxia.windows.actions.ScreenElement
import com.controlxia.windows.config.OverlayStyle
import com.controlxia.windows.overlay.BoardCard
import com.controlxia.windows.overlay.BoardMark
import com.controlxia.windows.overlay.MarkShape
import com.controlxia.windows.overlay.OverlayBoard
import com.controlxia.windows.overlay.argb
import com.controlxia.windows.overlay.boardTools
import com.controlxia.windows.overlay.parseHexColor
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.awt.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverlayBoardTest {
    private var now = 0L
    private val board = OverlayBoard { now }
    private val el = ScreenElement(4, "Guardar", "botón", 100, 200, 80, 30)

    @Test fun `card with same id replaces previous`() {
        board.card("c", "A", "", listOf("1")); board.card("c", "B", "", listOf("1", "2"))
        val cards = board.state.value.items.filterIsInstance<BoardCard>()
        assertEquals(1, cards.size); assertEquals("B", cards[0].title)
    }
    @Test fun `check uses 1-based index and rejects out of range`() {
        board.card("c", "Ideas", "", listOf("Barras", "Agujas"))
        assertTrue(board.check("c", 2)); assertFalse(board.check("c", 3)); assertFalse(board.check("x", 1)); assertFalse(board.check("c", 0))
        assertEquals(setOf(2), (board.state.value.items[0] as BoardCard).checked)
        assertTrue(board.check("c", 2, done = false))
        assertEquals(emptySet(), (board.state.value.items[0] as BoardCard).checked)
    }
    @Test fun `replacing a card keeps the checks that still apply`() {
        board.card("c", "T", "", listOf("a", "b", "c")); board.check("c", 1); board.check("c", 3)
        board.card("c", "T", "", listOf("a", "b"))
        assertEquals(setOf(1), (board.state.value.items[0] as BoardCard).checked)
    }
    @Test fun `marks expire and cards stay`() {
        board.card("c", "T", "", emptyList()); board.mark("m", 1, 1, 5, 5, MarkShape.BOX, "x", null, seconds = 5)
        now = 6_000; board.prune()
        assertEquals(listOf("c"), board.state.value.items.map { it.id })
    }
    @Test fun `pulses fade after 700 ms`() {
        board.pulse(10, 10); now = 699; board.prune(); assertEquals(1, board.state.value.items.size)
        now = 701; board.prune(); assertTrue(board.state.value.items.isEmpty())
    }
    @Test fun `bullets are capped and items limited`() {
        board.card("c", "T", "", (1..20).map { "$it" })
        assertEquals(8, (board.state.value.items[0] as BoardCard).bullets.size)
        repeat(20) { board.point("p$it", it, it, "") }
        assertEquals(12, board.state.value.items.size)
        assertTrue(board.state.value.items.any { it.id == "c" })   // las tarjetas no se descartan
    }
    @Test fun `pulses do not push out marks`() {
        board.mark("m", 1, 1, 5, 5, MarkShape.BOX, "x", null)
        repeat(30) { board.pulse(it, it) }
        assertTrue(board.state.value.items.any { it.id == "m" })
    }
    @Test fun `overlay_mark by element uses its rectangle`() = runTest {
        val mark = boardTools(board, { if (it == 4) el else null }, { _, _ -> null }).first { it.spec.name == "overlay_mark" }
        mark.run(buildJsonObject { put("element", 4); put("shape", "circle"); put("step", 1) })
        val m = board.state.value.items.single() as BoardMark
        assertEquals(listOf(100, 200, 80, 30), listOf(m.x, m.y, m.width, m.height))
        assertEquals(MarkShape.CIRCLE, m.shape); assertEquals(1, m.step); assertEquals("Guardar", m.label)
    }
    @Test fun `overlay_mark without element or coordinates is an error`() = runTest {
        val mark = boardTools(board, { null }, { _, _ -> null }).first { it.spec.name == "overlay_mark" }
        assertTrue(mark.run(buildJsonObject { }).isError)
        assertTrue(mark.run(buildJsonObject { put("element", 9) }).isError)
        assertTrue(board.state.value.items.isEmpty())
    }
    @Test fun `overlay_mark by coordinates converts through toPhysical`() = runTest {
        val mark = boardTools(board, { null }, { x, y -> Point(x * 2, y * 2) }).first { it.spec.name == "overlay_mark" }
        mark.run(buildJsonObject { put("x", 10); put("y", 20); put("width", 30); put("height", 5) })
        val m = board.state.value.items.single() as BoardMark
        assertEquals(listOf(20, 40, 60, 10), listOf(m.x, m.y, m.width, m.height))
        board.clear()
        mark.run(buildJsonObject { put("x", 100); put("y", 100) })
        val c = board.state.value.items.single() as BoardMark
        assertEquals(listOf(200 - 28, 200 - 28, 56, 56), listOf(c.x, c.y, c.width, c.height))
    }
    @Test fun `card and check tools`() = runTest {
        val tools = boardTools(board, { null }, { _, _ -> null }).associateBy { it.spec.name }
        tools.getValue("overlay_card").run(buildJsonObject {
            put("title", "Ideas"); put("bullets", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("Barras")); add(kotlinx.serialization.json.JsonPrimitive("Agujas")) })
        })
        assertFalse(tools.getValue("overlay_check").run(buildJsonObject { put("item", 2) }).isError)
        assertTrue(tools.getValue("overlay_check").run(buildJsonObject { put("item", 5) }).isError)
        assertEquals(setOf(2), (board.state.value.items.single() as BoardCard).checked)
        tools.getValue("overlay_clear").run(buildJsonObject { })
        assertTrue(board.state.value.items.isEmpty())
    }
    @Test fun `hex colors`() {
        assertEquals(0xFF7C5CFF, parseHexColor("#7C5CFF")); assertEquals(0xFFFFFFFF, parseHexColor("ffffff"))
        assertNull(parseHexColor("#12")); assertNull(parseHexColor("rojo")); assertNull(parseHexColor("#GGGGGG"))
        assertEquals(0xFF1E1E2E, OverlayStyle(background = "nada").argb().first)
    }
}
