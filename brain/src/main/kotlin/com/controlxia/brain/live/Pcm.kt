package com.controlxia.brain.live

/** Utilidades de audio PCM de 16 bits para las sesiones en vivo. */
object Pcm {
    /** Muestras como bytes, little endian (el formato que esperan los servicios). */
    fun toBytes(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = samples[i].toInt()
            out[i * 2] = v.toByte()
            out[i * 2 + 1] = (v shr 8).toByte()
        }
        return out
    }

    /** De 16 kHz a 24 kHz por interpolación lineal; pasado el final se repite la última muestra. */
    fun upsample16kTo24k(samples: ShortArray): ShortArray {
        if (samples.isEmpty()) return samples
        val out = ShortArray(samples.size * 3 / 2)
        val last = samples.size - 1
        for (i in out.indices) {
            val index = i * 2 / 3
            val remainder = (i * 2) % 3
            val a = samples[minOf(index, last)].toInt()
            val b = samples[minOf(index + 1, last)].toInt()
            out[i] = (a + (b - a) * remainder / 3).toShort()
        }
        return out
    }

    /** "5s" → 5000, "1.5s" → 1500; lo que no se entienda da 0. */
    fun durationMs(text: String): Long {
        val seconds = text.trim().removeSuffix("s").toDoubleOrNull() ?: return 0
        return if (seconds.isFinite() && seconds >= 0) (seconds * 1000).toLong() else 0
    }
}
