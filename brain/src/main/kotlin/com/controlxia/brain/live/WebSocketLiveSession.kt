package com.controlxia.brain.live

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Lo común de las sesiones en vivo por WebSocket: conectar y esperar la confirmación,
 * reconectar, cerrar y traducir los cortes a eventos. Cada servicio pone su pedido, su
 * primer mensaje y cómo entiende lo que llega.
 */
abstract class WebSocketLiveSession(
    private val client: OkHttpClient,
    protected val clock: () -> Long,
) : RealtimeSession {

    protected val channel = Channel<LiveEvent>(Channel.UNLIMITED)
    override val events: Flow<LiveEvent> = channel.receiveAsFlow()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var ready: CompletableDeferred<Unit>? = null
    @Volatile protected var setup: LiveSetup? = null
        private set

    /** El pedido HTTP que abre la conexión (URL y claves). */
    protected abstract fun request(setup: LiveSetup): Request

    /** El primer mensaje, que se manda apenas abre; [resuming] es true al reconectar. */
    protected abstract fun greeting(setup: LiveSetup, resuming: Boolean): JsonObject

    /** Un mensaje del servidor; llamar a [markReady] cuando confirma la configuración. */
    protected abstract fun onServerMessage(msg: JsonObject)

    /** Antes de abrir una conexión nueva: olvidar lo que quedó pendiente de la anterior. */
    protected open fun onNewConnection() {}

    protected fun markReady() {
        ready?.complete(Unit)
    }

    protected fun failConnect(message: String) {
        ready?.completeExceptionally(LiveException(message))
    }

    protected val isConnecting: Boolean get() = ready?.isCompleted == false

    /**
     * Manda un mensaje por el socket actual. Mientras se conecta (o reconecta) no manda nada:
     * lo que se mandara antes del primer mensaje de configuración lo rechaza el servidor, y
     * el audio de esos instantes ya no sirve.
     */
    protected fun send(message: JsonObject) {
        if (isConnecting) return
        socket?.send(message.toString())
    }

    override suspend fun connect(setup: LiveSetup) {
        this.setup = setup
        open(resuming = false)
    }

    override suspend fun reconnect() = open(resuming = true)

    private suspend fun open(resuming: Boolean) {
        val config = setup ?: throw LiveException("Falta la configuración de la sesión.")
        // El socket viejo deja de ser el actual antes de cerrarlo: sus avisos de cierre no cuentan.
        socket?.let { old ->
            socket = null
            old.close(1000, "reconectando")
        }
        onNewConnection()
        val gate = CompletableDeferred<Unit>()
        ready = gate
        val ws = client.newWebSocket(request(config), Listener(gate, greeting(config, resuming).toString()))
        socket = ws
        try {
            withTimeout(CONNECT_TIMEOUT_MS) { gate.await() }
        } catch (e: TimeoutCancellationException) {
            socket = null
            ws.cancel()
            throw LiveException("El servidor no respondió en ${CONNECT_TIMEOUT_MS / 1000} segundos.")
        } catch (e: LiveException) {
            socket = null
            ws.cancel()
            throw e
        }
    }

    override fun close() {
        socket?.let {
            socket = null
            it.close(1000, "fin")
        }
        channel.close()
    }

    private inner class Listener(private val gate: CompletableDeferred<Unit>, private val greeting: String) : WebSocketListener() {
        private fun current(ws: WebSocket) = ws === socket

        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(greeting)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (!current(webSocket)) return
            val msg = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
            onServerMessage(msg)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!current(webSocket)) return
            if (!gate.isCompleted) gate.completeExceptionally(LiveException("El servidor cerró la conexión: $reason ($code)."))
            else channel.trySend(LiveEvent.Closed)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (!current(webSocket)) return
            val code = response?.code
            val detail = runCatching { response?.body?.string() }.getOrNull()?.take(300).orEmpty()
            val message = buildString {
                append(t.message ?: "Se cortó la conexión")
                if (code != null) append(" (HTTP $code)")
                if (detail.isNotBlank()) append(": $detail")
            }
            if (!gate.isCompleted) gate.completeExceptionally(LiveException(message))
            else channel.trySend(LiveEvent.Failed(message, retryable = code == null || code !in 400..499))
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000L
    }
}
