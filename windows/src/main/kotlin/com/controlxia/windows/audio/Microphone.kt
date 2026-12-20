package com.controlxia.windows.audio

import com.controlxia.windows.assistant.Log
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.math.abs
import kotlin.math.sqrt

/** Recibe cuadros de audio PCM 16 kHz, 16 bits, mono. */
fun interface AudioSink {
    fun onFrame(frame: ShortArray)
}

/**
 * Captura única del micrófono que reparte los cuadros al consumidor de turno
 * (palabra de activación o transcripción). Así no se abre y cierra el
 * dispositivo en cada cambio y se puede cortar al asistente mientras habla.
 *
 * Con [stop] se libera el micrófono: con la escucha pausada no se procesa
 * audio (criterio de aceptación 5).
 *
 * [device] elige el micrófono por nombre (vacío = el predeterminado de Windows) y [gain] amplifica la señal: hay
 * micrófonos de notebook que llegan tan bajos que ni Vosk ni el detector de voz los oyen.
 */
class Microphone(
    private val frameLength: Int = FRAME_LENGTH,
    private val device: () -> String = { "" },
    private val gain: () -> Float = { 1f },
) {

    @Volatile var sink: AudioSink? = null

    private var line: TargetDataLine? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    val isRunning: Boolean get() = running

    /** El micrófono que quedó abierto (puede no ser el elegido si ese no se encontró). */
    @Volatile var openedDevice: String = ""
        private set

    /** Volumen del último cuadro ya amplificado, de 0 a 1 (para el medidor de la configuración). */
    @Volatile var level: Float = 0f
        private set

    /** El pico sin amplificar desde el último [resetPeak] (de 0 a 32.767): sirve para calibrar y diagnosticar. */
    @Volatile var rawPeak: Int = 0
        private set

    fun resetPeak() {
        rawPeak = 0
    }

    @Synchronized
    fun start() {
        if (running) return
        val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
        val info = DataLine.Info(TargetDataLine::class.java, format)
        val (l, name) = open(info, device())
        l.open(format, frameLength * 2 * 8)
        l.start()
        line = l
        openedDevice = name
        running = true
        Log.i("Micrófono: abierto «$name»")
        thread = Thread({ loop(l) }, "controlxia-mic").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        line?.run { stop(); close() }
        line = null
        thread?.join(500)
        thread = null
        level = 0f
    }

    /** Vuelve a abrir el micrófono (ej. si se eligió otro); el consumidor de turno no cambia. */
    @Synchronized
    fun restart() {
        if (!running) return
        stop()
        start()
    }

    private fun open(info: DataLine.Info, wanted: String): Pair<TargetDataLine, String> {
        if (wanted.isNotBlank()) {
            val mixer = AudioSystem.getMixerInfo().firstOrNull { it.name == wanted }
            if (mixer != null) {
                runCatching { return AudioSystem.getMixer(mixer).getLine(info) as TargetDataLine to mixer.name }
                    .onFailure { Log.e("Micrófono: no pude abrir «$wanted»; uso el predeterminado", it) }
            } else {
                Log.i("Micrófono: no encontré «$wanted»; uso el predeterminado")
            }
        }
        if (!AudioSystem.isLineSupported(info)) throw IllegalStateException("No se encontró un micrófono compatible")
        return AudioSystem.getLine(info) as TargetDataLine to DEFAULT_NAME
    }

    private var errors = 0

    private fun loop(l: TargetDataLine) {
        val bytes = ByteArray(frameLength * 2)
        while (running) {
            var read = 0
            while (read < bytes.size && running) {
                val n = l.read(bytes, read, bytes.size - read)
                if (n <= 0) break
                read += n
            }
            if (read < bytes.size) continue
            val g = gain().coerceIn(MIN_GAIN, MAX_GAIN)
            var peak = 0
            var sum = 0.0
            val frame = ShortArray(frameLength) { i ->
                val raw = (bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)
                val r = abs(raw.toShort().toInt())
                if (r > peak) peak = r
                val v = (raw.toShort() * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                sum += v.toDouble() * v
                v.toShort()
            }
            if (peak > rawPeak) rawPeak = peak
            level = (sqrt(sum / frameLength) / 32768.0).toFloat()
            runCatching { sink?.onFrame(frame) }.onFailure {
                // Antes se tragaba en silencio: si el consumidor falla en cada cuadro, nadie se enteraba.
                if (++errors == 1 || errors % 500 == 0) Log.e("Micrófono: el consumidor falló ($errors veces)", it)
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        /** Coincide con el cuadro de Porcupine (512 muestras = 32 ms). */
        const val FRAME_LENGTH = 512
        const val MIN_GAIN = 1f
        const val MAX_GAIN = 30f
        const val DEFAULT_NAME = "Predeterminado de Windows"

        /** Los micrófonos que pueden grabar en el formato de la app (nombres para la configuración). */
        fun devices(): List<String> {
            val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
            val info = DataLine.Info(TargetDataLine::class.java, format)
            return runCatching {
                AudioSystem.getMixerInfo()
                    .filter { runCatching { AudioSystem.getMixer(it).isLineSupported(info) }.getOrDefault(false) }
                    .map { it.name }
                    // El "Primary Sound Capture Driver" es el predeterminado: ya está como opción vacía.
                    .filterNot { it.contains("Primary Sound Capture", ignoreCase = true) }
                    .distinct()
            }.getOrDefault(emptyList())
        }

        /** La ganancia para que un pico de voz de [rawPeak] quede cerca de [target]. */
        fun gainFor(rawPeak: Int, target: Int = 6_000): Float =
            if (rawPeak <= 0) MAX_GAIN else (target.toFloat() / rawPeak).coerceIn(MIN_GAIN, MAX_GAIN)
    }
}
