package com.controlxia.windows

import com.controlxia.brain.live.LiveEvent
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.tool
import com.controlxia.windows.live.Frame
import com.controlxia.windows.live.FrameSource
import com.controlxia.windows.screen.CoordinateMode
import com.controlxia.windows.screen.ShotMapping
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import java.awt.Rectangle
import com.controlxia.windows.live.LivePrompt
import com.controlxia.windows.live.LiveState
import com.controlxia.windows.live.TaskBackend
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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

    @Test fun `calls left in the queue do not run in the next session`() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var ran = 0
        val slow = tool("slow_tap", "x", ActionCategory.INFO) { ran++; gate.await(); ToolResult("tarde") }
        val h = harness(extraTools = listOf(slow)); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("a", "slow_tap", JsonObject(emptyMap())))
        h.session.emit(LiveEvent.ToolCall("b", "slow_tap", JsonObject(emptyMap()))); runCurrent()
        assertEquals(1, ran)
        h.controller.stop("Paré."); settle()
        h.controller.start(); settle()
        assertEquals(1, ran)                                     // «b» quedó en la sesión vieja
        assertEquals(LiveState.LISTENING, h.controller.ui.value.state)
        gate.complete(Unit)
        h.session.emit(LiveEvent.ToolCall("c", "slow_tap", JsonObject(emptyMap()))); settle()
        assertEquals("tarde", h.session.results["c"]!!.text)
        assertEquals(LiveState.LISTENING, h.controller.ui.value.state)
    }

    @Test fun `stopping while connecting leaves the session off`() = runTest {
        val h = harness(connectDelayMs = 5_000)
        val starting = backgroundScope.launch { h.controller.start() }
        runCurrent()
        assertEquals(LiveState.CONNECTING, h.controller.ui.value.state)
        h.controller.stop("Listo."); advanceTimeBy(6_000); runCurrent()
        assertTrue(starting.isCompleted)
        assertFalse(h.controller.isActive)
        assertEquals(LiveState.OFF, h.controller.ui.value.state)
        assertTrue(h.session.closed); assertTrue(h.audio.played.isEmpty())   // nunca llegó a abrir el micrófono
    }

    @Test fun `typed text goes to the session and stop plays the chime and clears audio`() = runTest {
        val h = harness(); h.controller.start()
        h.controller.sendText("hacelo más grande"); assertEquals(listOf("hacelo más grande"), h.session.textsSent)
        h.controller.stop("fin"); assertTrue(h.audio.cleared); assertTrue(h.session.closed)
        assertEquals("fin", h.controller.ui.value.status); assertNull(h.session.results["x"])
    }

    @Test fun `prompt carries custom instructions and screen rule`() {
        val p = LivePrompt.build("Xia", "Hablame de usted", sendScreen = false)
        assertTrue(p.contains("Hablame de usted")); assertTrue(p.contains("No ves la pantalla"))
        assertFalse(LivePrompt.build("Xia", "", sendScreen = true).contains("No ves la pantalla"))
    }

    private val mapping = ShotMapping(Rectangle(0, 0, 10, 10), 10, 10, CoordinateMode.PIXELS)

    @Test fun `sensitive tool asks locally and the model hears silence meanwhile`() = runTest {
        val h = harness(extraTools = listOf(tool("pay", "x", ActionCategory.SENSITIVE) { ToolResult("pagado") }), policy = PermissionPolicy.ASK)
        h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "pay", JsonObject(emptyMap())))
        h.session.emit(LiveEvent.UserTranscript("sí, aprobado", final = true)); runCurrent()
        assertEquals(LiveState.CONFIRMING, h.controller.ui.value.state)
        assertEquals("¿Ejecuto pay?", h.controller.ui.value.confirmQuestion)
        h.audio.emit(ShortArray(512) { 9_000 }); assertTrue(h.session.audioSent.last().all { it == 0.toShort() })
        assertNull(h.session.results["c1"])                // el transcript del servidor no aprueba nada
        h.confirmer.answer(false); settle()
        assertEquals("El usuario no autorizó la acción.", h.session.results["c1"]!!.text)
        assertNull(h.controller.ui.value.confirmQuestion)
    }

    @Test fun `the agent does not speak while a confirmation is pending`() = runTest {
        val h = harness(extraTools = listOf(tool("pay", "x", ActionCategory.SENSITIVE) { ToolResult("pagado") }), policy = PermissionPolicy.ASK)
        h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "pay", JsonObject(emptyMap()))); runCurrent()
        h.session.emit(LiveEvent.AudioOut(byteArrayOf(1, 2, 3))); runCurrent()
        assertTrue(h.audio.played.none { it.size == 3 }); assertEquals(LiveState.CONFIRMING, h.controller.ui.value.state)
        h.confirmer.answer(true); settle()
        assertEquals("pagado", h.session.results["c1"]!!.text)
    }

    @Test fun `ui tool waits while the user is active`() = runTest {
        val h = harness(); h.controller.start(); h.controller.onUserInput()
        h.session.emit(LiveEvent.ToolCall("c1", "fake_tap", JsonObject(emptyMap()))); runCurrent()
        assertEquals(LiveState.USER_HAS_CONTROL, h.controller.ui.value.state); assertNull(h.session.results["c1"])
        assertEquals("Tu turno: estás usando la PC", h.controller.ui.value.status)
        advanceTimeBy(2_100); runCurrent(); assertEquals("ok", h.session.results["c1"]!!.text)
    }

    @Test fun `double esc stops even during a running tool`() = runTest {
        val slow = tool("slow_tap", "x", ActionCategory.SCREEN_CONTROL) { delay(60_000); ToolResult("tarde") }
        val h = harness(extraTools = listOf(slow)); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "slow_tap", JsonObject(emptyMap()))); runCurrent()
        h.controller.onDoubleEsc(); runCurrent()
        assertFalse(h.controller.isActive); assertTrue(h.audio.captureStopped)
        assertEquals("Paré.", h.controller.ui.value.status); assertNull(h.session.results["c1"])
    }

    @Test fun `continuous provider sends changed frames about once per second`() = runTest {
        var calls = 0
        val h = harness(continuous = true, frames = FrameSource { force -> if (force || calls++ % 2 == 0) Frame(ByteArray(3), mapping) else null })
        h.controller.start(); advanceTimeBy(4_050); runCurrent()
        assertEquals(3, h.session.framesSent)                // pedidos en 0, 1, 2, 3 y 4 s; cambia uno de cada dos
        assertTrue(h.controller.ui.value.sharingScreen)
    }

    @Test fun `non continuous provider sends a frame after a ui tool`() = runTest {
        val h = harness(continuous = false, frames = FrameSource { Frame(ByteArray(3), mapping) }); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "fake_tap", JsonObject(emptyMap()))); settle()
        assertEquals(1, h.session.framesSent)
        h.session.emit(LiveEvent.Interrupted); runCurrent()
        assertEquals(2, h.session.framesSent)
    }

    @Test fun `no frames when the screen is not shared`() = runTest {
        val h = harness(continuous = true, frames = null); h.controller.start(); advanceTimeBy(3_000); runCurrent()
        assertEquals(0, h.session.framesSent); assertFalse(h.controller.ui.value.sharingScreen)
    }

    @Test fun `stops at the daily limit`() = runTest {
        val h = harness(remainingSeconds = 2); h.controller.start(); advanceTimeBy(3_100); runCurrent()
        assertFalse(h.controller.isActive); assertTrue(h.controller.ui.value.status.contains("límite"))
    }

    @Test fun `elapsed and remaining time are shown`() = runTest {
        val h = harness(remainingSeconds = 100); h.controller.start(); advanceTimeBy(5_050); runCurrent()
        assertEquals(5, h.controller.ui.value.elapsedSeconds); assertEquals(95, h.controller.ui.value.remainingSeconds)
    }

    private class FakeTasks : TaskBackend {
        override var running = false
        var goal = ""
        val steers = mutableListOf<String>()
        var stopped = false
        lateinit var done: (String) -> Unit
        override fun start(goal: String, onProgress: (String) -> Unit, onDone: (String) -> Unit): Boolean {
            if (running) return false
            running = true; this.goal = goal
            done = { running = false; onDone(it) }
            onProgress("Abriendo Illustrator…")
            return true
        }
        override fun steer(text: String) = running.also { if (it) steers += text }
        override fun stop() { stopped = true; running = false }
    }

    @Test fun `do_task starts in background and reports when done`() = runTest {
        val tasks = FakeTasks(); val h = harness(tasks = tasks); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "do_task", buildJsonObject { put("goal", "dibujá un reloj escolar") })); settle()
        assertEquals("dibujá un reloj escolar", tasks.goal)
        assertTrue(h.session.results["c1"]!!.text.startsWith("La tarea EMPEZÓ"))
        assertEquals("Abriendo Illustrator…", h.controller.ui.value.status)
        tasks.done("Listo, dibujé el reloj."); settle()
        assertTrue(h.session.textsSent.last().endsWith("La tarea terminó: Listo, dibujé el reloj."))
        assertEquals("", h.controller.ui.value.status)
    }

    @Test fun `steer and stop reach the running task`() = runTest {
        val tasks = FakeTasks(); val h = harness(tasks = tasks); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "do_task", buildJsonObject { put("goal", "reloj") }))
        h.session.emit(LiveEvent.ToolCall("c2", "steer_task", buildJsonObject { put("text", "agregá los números más rápido") })); settle()
        assertEquals(listOf("agregá los números más rápido"), tasks.steers)
        h.controller.onDoubleEsc(); runCurrent(); assertTrue(tasks.stopped)
    }

    @Test fun `realtime ui actions wait for the running task`() = runTest {
        val tasks = FakeTasks(); val h = harness(tasks = tasks); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "do_task", buildJsonObject { put("goal", "reloj") }))
        h.session.emit(LiveEvent.ToolCall("c2", "fake_tap", JsonObject(emptyMap()))); settle()
        assertEquals("Hay una tarea en curso; para cambiarla usá steer_task o stop_task.", h.session.results["c2"]!!.text)
    }

    @Test fun `a second do_task while one runs is refused and stop_task ends it`() = runTest {
        val tasks = FakeTasks(); val h = harness(tasks = tasks); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "do_task", buildJsonObject { put("goal", "reloj") }))
        h.session.emit(LiveEvent.ToolCall("c2", "do_task", buildJsonObject { put("goal", "otra") }))
        h.session.emit(LiveEvent.ToolCall("c3", "stop_task", JsonObject(emptyMap()))); settle()
        assertTrue(h.session.results["c2"]!!.text.startsWith("Ya hay una tarea en curso"))
        assertTrue(tasks.stopped)
        assertEquals("", h.controller.ui.value.status)         // el último avance de la tarea cortada ya no se muestra
    }

    @Test fun `stopping the session stops the task`() = runTest {
        val tasks = FakeTasks(); val h = harness(tasks = tasks); h.controller.start()
        h.session.emit(LiveEvent.ToolCall("c1", "do_task", buildJsonObject { put("goal", "reloj") })); settle()
        h.controller.stop("Listo."); assertTrue(tasks.stopped)
    }

    @Test fun `when the microphone stops sending audio it is taken back and the user is told`() = runTest {
        val h = harness()
        h.controller.start()
        h.audio.emit(ShortArray(512) { 2_000 })
        settle()
        assertEquals(0, h.audio.reclaims)
        repeat(5) { settle() }
        assertTrue(h.audio.reclaims >= 1)
        assertTrue(h.controller.ui.value.status.contains("micrófono"), h.controller.ui.value.status)
        h.controller.stop()
    }

    @Test fun `progress from the session shows what the agent is doing`() = runTest {
        val h = harness()
        h.controller.start()
        h.session.emit(LiveEvent.Working("Pensando con llama…"))
        runCurrent()
        assertEquals(LiveState.THINKING, h.controller.ui.value.state)
        assertEquals("Pensando con llama…", h.controller.ui.value.status)
        h.session.emit(LiveEvent.TurnComplete)
        runCurrent()
        assertEquals(LiveState.LISTENING, h.controller.ui.value.state)
        h.controller.stop()
    }
}
