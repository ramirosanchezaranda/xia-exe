package com.controlxia.windows.live

import com.controlxia.brain.tools.Confirmer
import com.controlxia.windows.voice.SttSession
import com.controlxia.windows.voice.parseYesNo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

/**
 * Las confirmaciones del modo en vivo se hacen en la app, nunca con lo que el servidor "escuchó": mientras hay una pregunta
 * pendiente, el micrófono va a un reconocedor local (Vosk) y al modelo le llega silencio. La respuesta es un "sí" o "no"
 * dicho en voz alta, o un botón de la pantalla. Sin respuesta en [timeoutMs], es un no.
 */
class LiveConfirmer(
    private val recognizer: () -> SttSession?,
    private val timeoutMs: Long = 20_000,
) : Confirmer {

    private val _pending = MutableStateFlow<String?>(null)

    /** La pregunta que espera respuesta, o null. */
    val pending: StateFlow<String?> = _pending.asStateFlow()

    /** Hay una pregunta pendiente: el audio del micrófono tiene que ir acá y no al servidor. */
    val listening: Boolean get() = _pending.value != null

    @Volatile private var session: SttSession? = null
    @Volatile private var buttons: CompletableDeferred<Boolean>? = null

    fun onFrame(frame: ShortArray) {
        session?.onFrame(frame)
    }

    /** La respuesta por botón. */
    fun answer(yes: Boolean) {
        buttons?.complete(yes)
    }

    override suspend fun confirm(question: String): Boolean {
        val button = CompletableDeferred<Boolean>()
        buttons = button
        _pending.value = question
        try {
            return withTimeoutOrNull(timeoutMs) {
                coroutineScope {
                    val voice = async { listenForAnswer() }
                    select<Boolean> {
                        button.onAwait { it }
                        voice.onAwait { it }
                    }.also { coroutineContext.cancelChildren() }
                }
            } ?: false
        } finally {
            _pending.value = null
            buttons = null
            session?.let { runCatching { it.close() } }
            session = null
        }
    }

    /** Abre una sesión tras otra hasta entender un sí o un no (o hasta que se cancele). */
    private suspend fun listenForAnswer(): Boolean {
        while (coroutineContext.isActive) {
            val stt = recognizer() ?: awaitCancellation()
            session = stt
            val heard = try {
                stt.await(silenceTimeoutMs = 4_000, maxMs = 8_000)
            } finally {
                session = null
                runCatching { stt.close() }
            }
            parseYesNo(heard)?.let { return it }
            delay(RETRY_MS)
        }
        awaitCancellation()
    }

    private companion object {
        const val RETRY_MS = 150L
    }
}
