package com.controlxia.brain.live

import com.controlxia.brain.llm.geminiFunctionDeclarations
import com.controlxia.brain.tools.ToolResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.Base64

const val GEMINI_LIVE_URL =
    "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

/**
 * Sesión de voz en vivo con Gemini Live (BidiGenerateContent): audio de 16 kHz hacia el
 * servidor y de 24 kHz de vuelta, capturas de la pantalla como video y llamadas a herramientas.
 */
class GeminiLiveSession(
    private val client: OkHttpClient,
    private val url: String = GEMINI_LIVE_URL,
    private val clock: () -> Long = System::currentTimeMillis,
) : RealtimeSession {

    override val capabilities = LiveCapabilities(continuousVideo = true, minFrameIntervalMs = 1_000, inputSampleRate = 16_000)

    private val channel = Channel<LiveEvent>(Channel.UNLIMITED)
    override val events: Flow<LiveEvent> = channel.receiveAsFlow()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var setup: LiveSetup? = null
    @Volatile private var handle: String? = null
    @Volatile private var lastFrameAt = Long.MIN_VALUE

    override suspend fun connect(setup: LiveSetup) {
        this.setup = setup
        open(resumeWith = null)
    }

    override suspend fun reconnect() {
        open(resumeWith = handle)
    }

    private suspend fun open(resumeWith: String?) {
        val config = setup ?: throw LiveException("Falta la configuración de la sesión.")
        // El socket viejo deja de ser el actual antes de cerrarlo: sus avisos de cierre no cuentan.
        socket?.let { old ->
            socket = null
            old.close(1000, "reconectando")
        }
        val ready = CompletableDeferred<Unit>()
        val request = Request.Builder().url(url).header("x-goog-api-key", config.apiKey).build()
        lateinit var ws: WebSocket
        ws = client.newWebSocket(request, Listener(ready, { ws }, setupMessage(config, resumeWith).toString()))
        socket = ws
        try {
            withTimeout(CONNECT_TIMEOUT_MS) { ready.await() }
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

    override fun sendAudio(pcm16k: ShortArray) {
        val data = Base64.getEncoder().encodeToString(Pcm.toBytes(pcm16k))
        send(buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("audio", buildJsonObject {
                    put("data", data)
                    put("mimeType", "audio/pcm;rate=16000")
                })
            })
        })
    }

    override fun sendFrame(jpeg: ByteArray): Boolean {
        if (jpeg.size > MAX_FRAME_BYTES) return false
        val now = clock()
        if (lastFrameAt != Long.MIN_VALUE && now - lastFrameAt < capabilities.minFrameIntervalMs) return false
        lastFrameAt = now
        send(buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("video", buildJsonObject {
                    put("data", Base64.getEncoder().encodeToString(jpeg))
                    put("mimeType", "image/jpeg")
                })
            })
        })
        return true
    }

    override fun sendText(text: String) {
        send(buildJsonObject { put("realtimeInput", buildJsonObject { put("text", text) }) })
    }

    override fun sendToolResult(id: String, name: String, result: ToolResult) {
        send(buildJsonObject {
            put("toolResponse", buildJsonObject {
                put("functionResponses", buildJsonArray {
                    add(buildJsonObject {
                        put("id", id)
                        put("name", name)
                        put("response", buildJsonObject { put(if (result.isError) "error" else "result", result.text.ifBlank { "ok" }) })
                    })
                })
            })
        })
    }

    override fun close() {
        socket?.let {
            socket = null
            it.close(1000, "fin")
        }
        channel.close()
    }

    private fun send(message: JsonObject) {
        socket?.send(message.toString())
    }

    private fun setupMessage(s: LiveSetup, resumeWith: String?): JsonObject = buildJsonObject {
        put("setup", buildJsonObject {
            put("model", "models/${s.model}")
            put("generationConfig", buildJsonObject {
                put("responseModalities", buildJsonArray { add(JsonPrimitive("AUDIO")) })
                put("speechConfig", buildJsonObject {
                    put("voiceConfig", buildJsonObject {
                        put("prebuiltVoiceConfig", buildJsonObject { put("voiceName", s.voice) })
                    })
                    put("languageCode", s.languageCode)
                })
            })
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", s.instructions) }) })
            })
            put("tools", buildJsonArray {
                if (s.tools.isNotEmpty()) add(buildJsonObject { put("functionDeclarations", geminiFunctionDeclarations(s.tools)) })
                if (s.googleSearch) add(buildJsonObject { put("googleSearch", buildJsonObject { }) })
            })
            put("inputAudioTranscription", buildJsonObject { })
            put("outputAudioTranscription", buildJsonObject { })
            put("contextWindowCompression", buildJsonObject { put("slidingWindow", buildJsonObject { }) })
            put("sessionResumption", buildJsonObject { if (resumeWith != null) put("handle", resumeWith) })
        })
    }

    private inner class Listener(
        private val ready: CompletableDeferred<Unit>,
        private val self: () -> WebSocket,
        private val setupJson: String,
    ) : WebSocketListener() {
        private fun current(ws: WebSocket) = ws === socket

        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(setupJson)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (current(webSocket)) handle(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (current(webSocket)) handle(bytes.utf8())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (!current(webSocket)) return
            if (!ready.isCompleted) ready.completeExceptionally(LiveException("El servidor cerró la conexión: $reason ($code)."))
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
            if (!ready.isCompleted) ready.completeExceptionally(LiveException(message))
            else channel.trySend(LiveEvent.Failed(message, retryable = code == null || code !in 400..499))
        }

        private fun handle(text: String) {
            val msg = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
            if ("setupComplete" in msg) ready.complete(Unit)
            (msg["serverContent"] as? JsonObject)?.let(::serverContent)
            (msg["toolCall"] as? JsonObject)?.let { call ->
                (call["functionCalls"] as? JsonArray)?.forEach { f ->
                    val fn = f as? JsonObject ?: return@forEach
                    channel.trySend(
                        LiveEvent.ToolCall(
                            id = fn["id"].text().ifBlank { "live_${clock()}" },
                            name = fn["name"].text(),
                            arguments = fn["args"] as? JsonObject ?: JsonObject(emptyMap()),
                        ),
                    )
                }
            }
            (msg["toolCallCancellation"] as? JsonObject)?.let { c ->
                channel.trySend(LiveEvent.ToolCancel((c["ids"] as? JsonArray).orEmpty().mapNotNull { it.text().ifBlank { null } }))
            }
            (msg["goAway"] as? JsonObject)?.let { channel.trySend(LiveEvent.GoingAway(Pcm.durationMs(it["timeLeft"].text()))) }
            (msg["sessionResumptionUpdate"] as? JsonObject)?.let { u ->
                val resumable = (u["resumable"] as? JsonPrimitive)?.booleanOrNull != false
                u["newHandle"].text().takeIf { resumable && it.isNotBlank() }?.let { handle = it }
            }
            (msg["usageMetadata"] as? JsonObject)?.let { u ->
                val input = (u["promptTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0
                val output = (u["responseTokenCount"] as? JsonPrimitive)?.intOrNull ?: 0
                channel.trySend(LiveEvent.Usage(input, output))
            }
        }

        private fun serverContent(sc: JsonObject) {
            val parts = ((sc["modelTurn"] as? JsonObject)?.get("parts") as? JsonArray).orEmpty()
            for (part in parts) {
                val data = ((part as? JsonObject)?.get("inlineData") as? JsonObject)?.get("data").text()
                if (data.isNotEmpty()) {
                    runCatching { Base64.getDecoder().decode(data) }.getOrNull()?.let { channel.trySend(LiveEvent.AudioOut(it)) }
                }
            }
            ((sc["outputTranscription"] as? JsonObject)?.get("text")).text().takeIf { it.isNotEmpty() }
                ?.let { channel.trySend(LiveEvent.ModelTranscript(it, final = false)) }
            ((sc["inputTranscription"] as? JsonObject)?.get("text")).text().takeIf { it.isNotEmpty() }
                ?.let { channel.trySend(LiveEvent.UserTranscript(it, final = false)) }
            if (sc.flag("interrupted")) channel.trySend(LiveEvent.Interrupted)
            if (sc.flag("turnComplete")) channel.trySend(LiveEvent.TurnComplete)
        }
    }

    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true

    private fun JsonElement?.text(): String = (this as? JsonPrimitive)?.contentOrNull.orEmpty()

    companion object {
        const val MAX_FRAME_BYTES = 700_000
        const val CONNECT_TIMEOUT_MS = 15_000L
    }
}
