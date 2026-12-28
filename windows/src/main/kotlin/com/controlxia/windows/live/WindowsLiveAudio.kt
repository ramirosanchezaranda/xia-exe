package com.controlxia.windows.live

import com.controlxia.windows.assistant.Log
import com.controlxia.windows.audio.AudioSink
import com.controlxia.windows.audio.Microphone

/**
 * El audio del modo en vivo en Windows: usa el micrófono compartido de la app (sin abrirlo dos veces) y un
 * [AudioPlayer] para la voz. Mientras captura, el micrófono le entrega los cuadros solo al modo en vivo;
 * al terminar vuelve a quien lo tenía antes (la palabra de activación).
 */
class WindowsLiveAudio(
    private val mic: Microphone,
    private val player: AudioPlayer,
    /** A quién se le devuelve el micrófono si nadie más lo tenía. */
    private val restoreSink: () -> AudioSink?,
) : LiveAudio {
    private var previous: AudioSink? = null
    private var startedMic = false
    private var mine: AudioSink? = null
    @Volatile private var playerFailed = false

    @Synchronized
    override fun startCapture(onFrame: (ShortArray) -> Unit) {
        playerFailed = false
        previous = mic.sink
        val sink = AudioSink { frame -> onFrame(frame) }
        mine = sink
        mic.sink = sink
        if (!mic.isRunning) {
            try {
                mic.start()
                startedMic = true
            } catch (e: Exception) {
                mic.sink = previous
                throw e
            }
        }
    }

    @Synchronized
    override fun reclaim() {
        val sink = mine ?: return
        if (mic.sink !== sink) {
            Log.i("En vivo: el micrófono lo tenía otro consumidor; lo retomo")
            mic.sink = sink
        }
        if (!mic.isRunning) {
            mic.start()
            startedMic = true
        }
    }

    @Synchronized
    override fun stopCapture() {
        // Siempre se vuelve a la palabra de activación: lo que tenía antes pudo ser una escucha que ya terminó.
        mic.sink = restoreSink() ?: previous
        previous = null
        mine = null
        // Si el micrófono estaba apagado (escucha pausada) lo dejamos como estaba.
        if (startedMic) {
            mic.stop()
            startedMic = false
        }
    }

    override fun play(pcm: ByteArray) {
        if (!ensurePlayer()) return
        player.play(pcm)
    }

    override fun clearPlayback() {
        player.clear()
    }

    override val isPlaying: Boolean get() = player.isPlaying

    @Synchronized
    private fun ensurePlayer(): Boolean {
        if (playerFailed) return false
        return try {
            player.start()
            true
        } catch (e: Exception) {
            playerFailed = true
            Log.e("Salida de audio del modo en vivo", e)
            false
        }
    }
}
