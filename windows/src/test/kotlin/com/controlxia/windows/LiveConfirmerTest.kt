package com.controlxia.windows

import com.controlxia.windows.live.LiveConfirmer
import com.controlxia.windows.voice.SttSession
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveConfirmerTest {
    private class FakeStt(private val heard: String, private val waitMs: Long = 100) : SttSession {
        var closed = false
        val frames = mutableListOf<ShortArray>()
        override fun onFrame(frame: ShortArray) { frames += frame }
        override fun recordedAudio() = ShortArray(0)
        override suspend fun await(silenceTimeoutMs: Long, maxMs: Long): String { delay(waitMs); return heard }
        override fun close() { closed = true }
    }

    @Test fun `voice yes and no`() = runTest {
        assertTrue(LiveConfirmer({ FakeStt("sí, dale") }).confirm("¿Toco «Enviar»?"))
        assertFalse(LiveConfirmer({ FakeStt("no") }).confirm("¿Toco «Enviar»?"))
    }

    @Test fun `button answer wins and pending is visible meanwhile`() = runTest {
        val c = LiveConfirmer({ FakeStt("", waitMs = 60_000) })
        val result = async { c.confirm("¿Borro el archivo?") }
        runCurrent(); assertEquals("¿Borro el archivo?", c.pending.value); assertTrue(c.listening)
        c.answer(true); assertTrue(result.await()); assertNull(c.pending.value)
    }

    @Test fun `no answer means no`() = runTest {
        assertFalse(LiveConfirmer({ null }, timeoutMs = 20_000).confirm("¿Pago?"))
        assertTrue(testScheduler.currentTime >= 20_000)
    }

    @Test fun `something not understood opens another session until it hears yes or no`() = runTest {
        val heard = ArrayDeque(listOf("mmm", "eh", "sí"))
        var opened = 0
        val c = LiveConfirmer({ opened++; FakeStt(heard.removeFirst()) })
        assertTrue(c.confirm("¿Toco?")); assertEquals(3, opened)
    }

    @Test fun `audio goes to the recognizer only while a question is pending, and sessions are closed`() = runTest {
        val stt = FakeStt("", waitMs = 60_000)
        val c = LiveConfirmer({ stt })
        c.onFrame(ShortArray(1)); assertTrue(stt.frames.isEmpty())
        val result = async { c.confirm("¿Borro?") }
        runCurrent(); c.onFrame(ShortArray(2)); assertEquals(1, stt.frames.size)
        c.answer(false); assertFalse(result.await())
        assertTrue(stt.closed); assertFalse(c.listening)
    }
}
