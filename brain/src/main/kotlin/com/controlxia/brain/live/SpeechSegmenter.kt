package com.controlxia.brain.live

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Detector de voz por energía para el modo en vivo encadenado: recibe el micrófono a 16 kHz cuadro por cuadro y
 * avisa cuándo el usuario empezó a hablar y cuándo terminó una frase (con el audio de toda la frase).
 * El umbral se adapta al ruido de fondo de la habitación. Los cuadros en cero (micrófono silenciado o filtrado
 * mientras habla el agente) cuentan como silencio y no mueven el piso de ruido.
 */
class SpeechSegmenter(
    private val sampleRate: Int = 16_000,
    private val minSpeechMs: Int = 200,
    private val endSilenceMs: Int = 700,
    private val maxUtteranceMs: Int = 20_000,
    private val preRollMs: Int = 300,
    /** Volumen mínimo para contar como voz, aunque el ambiente sea muy silencioso. */
    private val minLevel: Double = 450.0,
    /** Cuántas veces por encima del ruido de fondo tiene que estar la voz. */
    private val ratio: Double = 3.0,
) {
    sealed interface Event {
        data object Started : Event
        class Ended(val pcm: ShortArray) : Event
    }

    private var floor = 200.0
    private var inSpeech = false
    private var voicedMs = 0.0
    private var silenceMs = 0.0
    private var utteranceMs = 0.0
    private val preRoll = ArrayDeque<ShortArray>()
    private var preRollSamples = 0
    private val buffer = ArrayList<ShortArray>()

    val speaking: Boolean get() = inSpeech

    fun reset() {
        inSpeech = false
        voicedMs = 0.0; silenceMs = 0.0; utteranceMs = 0.0
        preRoll.clear(); preRollSamples = 0
        buffer.clear()
    }

    /** Procesa un cuadro; devuelve un evento si empezó o terminó una frase. */
    fun accept(frame: ShortArray): Event? {
        if (frame.isEmpty()) return null
        val ms = frame.size * 1000.0 / sampleRate
        val level = level(frame)
        val threshold = max(minLevel, floor * ratio)
        val voiced = level >= threshold

        if (!inSpeech) {
            if (!voiced && level > 0) floor = floor * 0.95 + level * 0.05
            keepPreRoll(frame)
            voicedMs = if (voiced) voicedMs + ms else 0.0
            if (voicedMs >= minSpeechMs) {
                inSpeech = true
                silenceMs = 0.0
                buffer.clear()
                buffer.addAll(preRoll)
                utteranceMs = preRollSamples * 1000.0 / sampleRate
                preRoll.clear(); preRollSamples = 0
                return Event.Started
            }
            return null
        }

        buffer += frame
        utteranceMs += ms
        silenceMs = if (voiced) 0.0 else silenceMs + ms
        if (silenceMs >= endSilenceMs || utteranceMs >= maxUtteranceMs) {
            val pcm = join(buffer)
            reset()
            return Event.Ended(pcm)
        }
        return null
    }

    private fun keepPreRoll(frame: ShortArray) {
        preRoll.addLast(frame)
        preRollSamples += frame.size
        val limit = sampleRate * preRollMs / 1000
        while (preRollSamples - preRoll.first().size >= limit) preRollSamples -= preRoll.removeFirst().size
    }

    private companion object {
        fun level(frame: ShortArray): Double {
            var sum = 0.0
            for (s in frame) sum += s.toDouble() * s
            return sqrt(sum / frame.size)
        }

        fun join(parts: List<ShortArray>): ShortArray {
            val out = ShortArray(parts.sumOf { it.size })
            var at = 0
            for (p in parts) { p.copyInto(out, at); at += p.size }
            return out
        }
    }
}
