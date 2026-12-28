package com.controlxia.windows

import com.controlxia.windows.live.EchoGate
import com.controlxia.windows.live.Tones
import com.controlxia.windows.live.rms
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LiveAudioTest {
    private val quiet = ShortArray(512) { 100 }
    private val loud = ShortArray(512) { if (it % 2 == 0) 8_000 else -8_000 }

    @Test fun `gate passes everything when nothing is playing`() { assertContentEquals(quiet, EchoGate().filter(quiet, playing = false)) }

    @Test fun `gate silences echo but lets the user barge in`() {
        val g = EchoGate(1_800)
        assertTrue(g.filter(quiet, playing = true).all { it == 0.toShort() })
        assertContentEquals(loud, g.filter(loud, playing = true))
        assertContentEquals(quiet, EchoGate(0).filter(quiet, playing = true))
    }

    @Test fun `rms of silence and of a constant signal`() {
        assertEquals(0.0, rms(ShortArray(0))); assertEquals(0.0, rms(ShortArray(10)))
        assertEquals(100.0, rms(quiet), 0.001)
    }

    @Test fun `chime length and fade`() {
        val bytes = Tones.chime(880, 120)
        assertEquals(24_000 * 120 / 1000 * 2, bytes.size)
        assertEquals(0, bytes[0].toInt()); assertEquals(0, bytes[1].toInt())      // empieza en silencio
        assertEquals(0, bytes[bytes.size - 1].toInt())                           // y termina en silencio
        assertTrue(bytes.any { it.toInt() != 0 })
    }
}
