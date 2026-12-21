package com.controlxia.windows.live

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

/**
 * Reproduce la voz del agente (PCM de 16 bits, mono) a medida que llega. Un hilo propio escribe en la
 * salida de audio; [clear] corta lo que estaba sonando, para cuando el usuario habla encima.
 */
class AudioPlayer(private val sampleRate: Int = 24_000) : AutoCloseable {
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var generation = 0
    @Volatile private var writing = false
    @Volatile private var lastWriteAt = 0L
    @Volatile private var lastActivityAt = 0L

    /**
     * Hay voz en cola o sonando (el parlante sigue un rato después de la última escritura). Si la salida de audio se
     * traba y no escribe nada en [STALL_MS], no cuenta: si no, el filtro de eco silenciaba el micrófono para siempre.
     */
    val isPlaying: Boolean
        get() {
            val now = System.currentTimeMillis()
            if (now - lastWriteAt < TAIL_MS) return true
            return (queue.isNotEmpty() || writing) && now - maxOf(lastWriteAt, lastActivityAt) < STALL_MS
        }

    fun start() {
        if (line != null) return
        val format = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
        val info = DataLine.Info(SourceDataLine::class.java, format)
        val opened = try {
            if (!AudioSystem.isLineSupported(info)) throw IllegalStateException("No encontré una salida de audio")
            (AudioSystem.getLine(info) as SourceDataLine).also { it.open(format, sampleRate * 2 * BUFFER_MS / 1000) }
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException("No encontré una salida de audio", e)
        }
        opened.start()
        line = opened
        worker = Thread({ loop(opened) }, "live-audio-out").apply { isDaemon = true; start() }
    }

    fun play(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        lastActivityAt = System.currentTimeMillis()
        queue.put(pcm)
    }

    /** Vacía la cola y lo que ya estaba en la salida. */
    fun clear() {
        generation++
        queue.clear()
        line?.flush()
    }

    private fun loop(out: SourceDataLine) {
        try {
            while (!Thread.currentThread().isInterrupted) {
                val chunk = queue.poll(POLL_MS, TimeUnit.MILLISECONDS) ?: continue
                val mine = generation
                writing = true
                var offset = 0
                while (offset < chunk.size && mine == generation) {
                    // Pedazos cortos: si hay que cortar la voz, no se espera a que termine uno largo.
                    val size = minOf(PIECE_BYTES, chunk.size - offset)
                    out.write(chunk, offset, size)
                    offset += size
                    lastWriteAt = System.currentTimeMillis()
                }
                writing = false
            }
        } catch (_: InterruptedException) {
            // cerrando
        } catch (e: Exception) {
            // La salida de audio falló: se suelta todo para que no parezca que sigue hablando, y se reabre en el próximo play.
            com.controlxia.windows.assistant.Log.e("Salida de audio: se cortó", e)
            writing = false
            queue.clear()
            runCatching { out.close() }
            if (line === out) line = null
        }
    }

    override fun close() {
        worker?.interrupt()
        worker = null
        queue.clear()
        line?.let {
            runCatching { it.stop(); it.flush(); it.close() }
        }
        line = null
    }

    private companion object {
        const val TAIL_MS = 300L
        const val STALL_MS = 2_000L
        const val POLL_MS = 100L
        const val BUFFER_MS = 250
        const val PIECE_BYTES = 2_400
    }
}
