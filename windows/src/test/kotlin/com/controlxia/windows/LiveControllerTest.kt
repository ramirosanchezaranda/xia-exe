package com.controlxia.windows

import com.controlxia.brain.live.LiveEvent
import com.controlxia.windows.live.LivePrompt
import com.controlxia.windows.live.LiveState
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveControllerTest {
    @Test fun `start without key explains and does not connect`() = runTest {
        val h = harness(withKey = false)
        assertTrue(h.controller.start()!!.contains("necesito una clave")); assertFalse(h.session.connected)
    }

    @Test fun `start refuses when the daily minutes are used`() = runTest {
        val h = harness(remainingSeconds = 0)
        assertEquals("Ya usaste los minutos de hoy del modo en vivo.", h.controller.start()); assertFalse(h.session.connected)
    }

    @Test fun `mic audio reaches the session`() = runTest {
        val h = harness(); h.controller.start(); h.audio.emit(shortArrayOf(5, 6))
        assertContentEquals(shortArrayOf(5, 6), h.session.audioSent.last())
    }

    @Test fun `tool calls run in order and results go back`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "fake_tap", JsonObject(emptyMap())))
        h.session.emit(LiveEvent.ToolCall("c2", "nope", JsonObject(emptyMap()))); settle()
        assertEquals("ok", h.session.results["c1"]!!.text)
        assertEquals("La herramienta nope no existe o está bloqueada.", h.session.results["c2"]!!.text)
    }

    @Test fun `audio plays and barge-in clears it`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.AudioOut(byteArrayOf(1, 2))); runCurrent()
        assertEquals(LiveState.SPEAKING, h.controller.ui.value.state)
        h.session.emit(LiveEvent.Interrupted); runCurrent()
        assertTrue(h.audio.cleared); assertEquals(LiveState.LISTENING, h.controller.ui.value.state)
    }

    @Test fun `echo while speaking is sent as silence`() = runTest {
        val h = harness(); h.controller.start(); h.audio.playing = true
        h.audio.emit(ShortArray(512) { 100 })
        assertTrue(h.session.audioSent.last().all { it == 0.toShort() })
    }

    @Test fun `going away reconnects and fatal failure stops cleanly`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.GoingAway(5_000)); runCurrent(); assertEquals(1, h.session.reconnects)
        h.session.emit(LiveEvent.Failed("clave inválida", retryable = false)); runCurrent()
        assertEquals(LiveState.OFF, h.controller.ui.value.state); assertTrue(h.audio.captureStopped); assertTrue(h.session.closed)
        assertEquals("clave inválida", h.controller.ui.value.status)
    }

    @Test fun `a retryable failure reconnects once and a second one stops`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.Failed("red", retryable = true)); runCurrent()
        assertEquals(1, h.session.reconnects); assertTrue(h.controller.isActive)
        h.session.emit(LiveEvent.Failed("red", retryable = true)); runCurrent()
        assertFalse(h.controller.isActive); assertEquals("Se cortó la conexión del modo en vivo.", h.controller.ui.value.status)
    }

    @Test fun `end_live tool stops the session`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "end_live", JsonObject(emptyMap()))); settle()
        assertFalse(h.controller.isActive)
    }

    @Test fun `app tools and end_live are offered once each`() = runTest {
        val h = harness(); h.controller.start()
        val names = h.session.setup!!.tools.map { it.name }
        assertTrue("fake_tap" in names); assertTrue("end_live" in names); assertEquals(names.size, names.toSet().size)
    }

    @Test fun `transcripts build the turn and are reported when it completes`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.UserTranscript("abrí ", false)); h.session.emit(LiveEvent.UserTranscript("word", false))
        h.session.emit(LiveEvent.ModelTranscript("Listo, ", false)); h.session.emit(LiveEvent.ModelTranscript("abierto", false)); runCurrent()
        assertEquals("abrí word", h.controller.ui.value.userText); assertEquals("Listo, abierto", h.controller.ui.value.modelText)
        h.session.emit(LiveEvent.TurnComplete); runCurrent()
        assertEquals(listOf("abrí word" to "Listo, abierto"), h.exchanges)
        h.session.emit(LiveEvent.UserTranscript("gracias", true)); runCurrent()          // un turno nuevo empieza de cero
        assertEquals("gracias", h.controller.ui.value.userText); assertEquals("", h.controller.ui.value.modelText)
    }

    @Test fun `identical tool calls are not refused in live mode until many repeats`() = runTest {
        val h = harness(); h.controller.start()
        repeat(5) { h.session.emit(LiveEvent.ToolCall("k$it", "fake_tap", JsonObject(emptyMap()))) }; settle()
        assertTrue((0 until 5).all { h.session.results["k$it"]!!.text == "ok" })
    }

    @Test fun `a cancelled queued call answers cancelled`() = runTest {
        val h = harness(); h.controller.start()
        h.session.emit(LiveEvent.ToolCancel(listOf("c9"))); runCurrent()
        h.session.emit(LiveEvent.ToolCall("c9", "fake_tap", JsonObject(emptyMap()))); settle()
        assertEquals("Cancelado.", h.session.results["c9"]!!.text)
    }

    @Test fun `typed text goes to the session and stop plays the chime and clears audio`() = runTest {
        val h = harness(); h.controller.start()
        h.controller.sendText("hacelo más grande"); assertEquals(listOf("hacelo más grande"), h.session.texts)
        h.controller.stop("fin"); assertTrue(h.audio.cleared); assertTrue(h.session.closed)
        assertEquals("fin", h.controller.ui.value.status); assertNull(h.session.results["x"])
    }

    @Test fun `prompt carries custom instructions and screen rule`() {
        val p = LivePrompt.build("Xia", "Hablame de usted", sendScreen = false)
        assertTrue(p.contains("Hablame de usted")); assertTrue(p.contains("No ves la pantalla"))
        assertFalse(LivePrompt.build("Xia", "", sendScreen = true).contains("No ves la pantalla"))
    }
}
