package com.controlxia.windows.live

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** Volumen medio (valor eficaz) de un cuadro de audio. */
fun rms(frame: ShortArray): Double {
    if (frame.isEmpty()) return 0.0
    var sum = 0.0
    for (s in frame) sum += s.toDouble() * s
    return sqrt(sum / frame.size)
}

/**
 * Con parlantes, el micrófono escucha al propio agente y se interrumpiría solo. Mientras suena su voz, deja pasar
 * el micrófono solo si el volumen supera [bargeInLevel] (el usuario hablando fuerte o cerca); si no, manda silencio.
 * Con [bargeInLevel] en 0 o menos no filtra nada (para auriculares).
 */
class EchoGate(@Volatile var bargeInLevel: Int = 1_800) {
    fun filter(frame: ShortArray, playing: Boolean): ShortArray {
        if (!playing || bargeInLevel <= 0) return frame
        return if (rms(frame) >= bargeInLevel) frame else ShortArray(frame.size)
    }
}

/** Los avisos que suenan al empezar y terminar el modo en vivo. */
object Tones {
    private const val FADE_MS = 10
    private const val LEVEL = 0.3

    /** Un seno de [frequencyHz] durante [ms], con 10 ms de fundido al principio y al final; PCM16 mono. */
    fun chime(frequencyHz: Int, ms: Int, sampleRate: Int = 24_000): ByteArray {
        val samples = sampleRate * ms / 1000
        val fade = sampleRate * FADE_MS / 1000
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val envelope = minOf(1.0, i / fade.toDouble(), (samples - 1 - i) / fade.toDouble()).coerceAtLeast(0.0)
            val v = (sin(2 * PI * frequencyHz * i / sampleRate) * envelope * LEVEL * Short.MAX_VALUE).toInt()
            out[i * 2] = v.toByte()
            out[i * 2 + 1] = (v shr 8).toByte()
        }
        return out
    }

    val START: ByteArray by lazy { chime(880, 120) }
    val STOP: ByteArray by lazy { chime(660, 120) }
}
