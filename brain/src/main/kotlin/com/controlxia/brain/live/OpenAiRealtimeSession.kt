package com.controlxia.brain.live

import com.controlxia.brain.tools.ToolResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64

/**
 * Sesión de voz en vivo con OpenAI Realtime. El audio va y viene a 24 kHz (lo que entra a 16 kHz se
 * re-muestrea acá), las capturas van como imágenes sueltas (no hay video continuo, una cada 3 s como
 * mucho) y las respuestas a herramientas piden una sola respuesta nueva cuando ya llegaron todas.
 */
class OpenAiRealtimeSession(
    client: OkHttpClient,
    private val baseUrl: String = "wss://api.openai.com/v1/realtime",
    clock: () -> Long = System::currentTimeMillis,
) : WebSocketLiveSession(client, clock) {

    override val capabilities = LiveCapabilities(continuousVideo = false, minFrameIntervalMs = 3_000, inputSampleRate = 16_000)

    private val lock = Any()
    private val pendingCalls = mutableSetOf<String>()
    private var responseDone = false
    /** Hay una respuesta en curso (entre response.created y response.done). */
    private var responseActive = false
    private var needsResponse = false
    @Volatile private var lastFrameAt = Long.MIN_VALUE

    override fun request(setup: LiveSetup): Request =
        Request.Builder().url("$baseUrl?model=${setup.model}").header("Authorization", "Bearer ${setup.apiKey}").build()

    /** OpenAI no reanuda: reconectar es empezar una sesión nueva con la misma configuración. */
    override fun greeting(setup: LiveSetup, resuming: Boolean): JsonObject = buildJsonObject {
        put("type", "session.update")
        put("session", buildJsonObject {
            put("type", "realtime")
            put("instructions", setup.instructions)
            put("output_modalities", buildJsonArray { add(JsonPrimitive("audio")) })
            put("audio", buildJsonObject {
                put("input", buildJsonObject {
                    put("format", buildJsonObject { put("type", "audio/pcm"); put("rate", SAMPLE_RATE) })
                    put("turn_detection", buildJsonObject { put("type", "semantic_vad") })
                    put("transcription", buildJsonObject { put("model", "gpt-4o-mini-transcribe") })
                })
                put("output", buildJsonObject {
                    put("format", buildJsonObject { put("type", "audio/pcm"); put("rate", SAMPLE_RATE) })
                    put("voice", setup.voice)
                })
            })
            put("tools", buildJsonArray {
                setup.tools.forEach { tool ->
                    add(buildJsonObject {
                        put("type", "function")
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", tool.parameters)
                    })
                }
            })
            put("tool_choice", "auto")
        })
    }

    override fun onNewConnection() = synchronized(lock) {
        pendingCalls.clear()
        responseDone = false
        responseActive = false
        needsResponse = false
    }

    override fun sendAudio(pcm16k: ShortArray) {
        val bytes = Pcm.toBytes(Pcm.upsample16kTo24k(pcm16k))
        send(buildJsonObject {
            put("type", "input_audio_buffer.append")
            put("audio", Base64.getEncoder().encodeToString(bytes))
        })
    }

    override fun sendFrame(jpeg: ByteArray): Boolean {
        if (jpeg.size > MAX_FRAME_BYTES) return false
        val now = clock()
        if (lastFrameAt != Long.MIN_VALUE && now - lastFrameAt < capabilities.minFrameIntervalMs) return false
        lastFrameAt = now
        send(userItem(buildJsonObject {
            put("type", "input_image")
            put("image_url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg))
        }))
        return true
    }

    override fun sendText(text: String) {
        send(userItem(buildJsonObject { put("type", "input_text"); put("text", text) }))
        synchronized(lock) {
            // Con una respuesta en curso (o resultados por entregar) un response.create se pisa con ella: se pide al terminar.
            if (responseActive || pendingCalls.isNotEmpty()) needsResponse = true
            else send(buildJsonObject { put("type", "response.create") })
        }
    }

    override fun sendToolResult(id: String, name: String, result: ToolResult) {
        send(buildJsonObject {
            put("type", "conversation.item.create")
            put("item", buildJsonObject {
                put("type", "function_call_output")
                put("call_id", id)
                put("output", result.text.ifBlank { "ok" })
            })
        })
        synchronized(lock) {
            pendingCalls -= id
            needsResponse = true
            respondIfReady()
        }
    }

    /** Pide la respuesta cuando terminó la anterior y ya están todos los resultados (una sola vez). */
    private fun respondIfReady() {
        if (needsResponse && responseDone && pendingCalls.isEmpty()) {
            needsResponse = false
            responseDone = false
            send(buildJsonObject { put("type", "response.create") })
        }
    }

    private fun userItem(content: JsonObject) = buildJsonObject {
        put("type", "conversation.item.create")
        put("item", buildJsonObject {
            put("type", "message")
            put("role", "user")
            put("content", JsonArray(listOf(content)))
        })
    }

    override fun onServerMessage(msg: JsonObject) {
        when (msg["type"].text()) {
            "session.updated" -> markReady()
            "response.created" -> synchronized(lock) { responseDone = false; responseActive = true }
            "response.output_audio.delta" -> {
                runCatching { Base64.getDecoder().decode(msg["delta"].text()) }.getOrNull()
                    ?.let { channel.trySend(LiveEvent.AudioOut(it)) }
            }
            "response.output_audio_transcript.delta" ->
                msg["delta"].text().takeIf { it.isNotEmpty() }?.let { channel.trySend(LiveEvent.ModelTranscript(it, final = false)) }
            "response.output_audio_transcript.done" ->
                msg["transcript"].text().takeIf { it.isNotEmpty() }?.let { channel.trySend(LiveEvent.ModelTranscript(it, final = true)) }
            "conversation.item.input_audio_transcription.completed" ->
                msg["transcript"].text().takeIf { it.isNotBlank() }?.let { channel.trySend(LiveEvent.UserTranscript(it.trim(), final = true)) }
            "input_audio_buffer.speech_started" -> channel.trySend(LiveEvent.Interrupted)
            "response.function_call_arguments.done" -> {
                val id = msg["call_id"].text()
                synchronized(lock) { pendingCalls += id }
                val args = runCatching { Json.parseToJsonElement(msg["arguments"].text()) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
                channel.trySend(LiveEvent.ToolCall(id, msg["name"].text(), args))
            }
            "response.done" -> {
                val usage = (msg["response"] as? JsonObject)?.get("usage") as? JsonObject
                if (usage != null) {
                    channel.trySend(
                        LiveEvent.Usage(
                            (usage["input_tokens"] as? JsonPrimitive)?.intOrNull ?: 0,
                            (usage["output_tokens"] as? JsonPrimitive)?.intOrNull ?: 0,
                        ),
                    )
                }
                channel.trySend(LiveEvent.TurnComplete)
                synchronized(lock) {
                    responseDone = true
                    responseActive = false
                    respondIfReady()
                }
            }
            "error" -> {
                val error = msg["error"] as? JsonObject
                val message = error?.get("message").text().ifBlank { "Error del servidor" }
                val type = error?.get("type").text()
                val code = error?.get("code").text()
                when {
                    isConnecting -> failConnect(message)
                    // Un pedido suelto que no pudo (ej. ya había una respuesta en curso): la sesión sigue sana.
                    type == "invalid_request_error" || code in RECOVERABLE_CODES -> Unit
                    else -> channel.trySend(LiveEvent.Failed(message, retryable = type == "server_error"))
                }
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 24_000
        const val MAX_FRAME_BYTES = 700_000
        private val RECOVERABLE_CODES = setOf(
            "conversation_already_has_active_response", "response_cancel_not_active", "input_audio_buffer_commit_empty",
        )
    }
}
