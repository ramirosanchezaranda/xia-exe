package com.controlxia.brain.live

import com.controlxia.brain.llm.geminiFunctionDeclarations
import com.controlxia.brain.tools.ToolResult
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64

const val GEMINI_LIVE_URL =
    "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

/**
 * Sesión de voz en vivo con Gemini Live (BidiGenerateContent): audio de 16 kHz hacia el
 * servidor y de 24 kHz de vuelta, capturas de la pantalla como video y llamadas a herramientas.
 */
class GeminiLiveSession(
    client: OkHttpClient,
    private val url: String = GEMINI_LIVE_URL,
    clock: () -> Long = System::currentTimeMillis,
) : WebSocketLiveSession(client, clock) {

    override val capabilities = LiveCapabilities(continuousVideo = true, minFrameIntervalMs = 1_000, inputSampleRate = 16_000)

    @Volatile private var handle: String? = null
    @Volatile private var lastFrameAt = Long.MIN_VALUE

    override fun request(setup: LiveSetup): Request =
        Request.Builder().url(url).header("x-goog-api-key", setup.apiKey).build()

    override fun greeting(setup: LiveSetup, resuming: Boolean): JsonObject = setupMessage(setup, if (resuming) handle else null)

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
                if (s.tools.isNotEmpty()) add(buildJsonObject { put("functionDeclarations", geminiFunctionDeclarations(s.tools, blockingFor(s.model))) })
                if (s.googleSearch) add(buildJsonObject { put("googleSearch", buildJsonObject { }) })
            })
            put("inputAudioTranscription", buildJsonObject { })
            put("outputAudioTranscription", buildJsonObject { })
            put("contextWindowCompression", buildJsonObject { put("slidingWindow", buildJsonObject { }) })
            put("sessionResumption", buildJsonObject { if (resumeWith != null) put("handle", resumeWith) })
        })
    }

    override fun onServerMessage(msg: JsonObject) {
        if ("setupComplete" in msg) markReady()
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

    companion object {
        const val MAX_FRAME_BYTES = 700_000

        /**
         * Los modelos en vivo nuevos (gemini-live-1, gemini-4-live, gemini-3.8-live) corren las funciones sin esperar
         * el resultado y siguen hablando: el agente decía "listo" sin haber hecho nada. Con BLOCKING esperan, que es
         * como funciona la app (una acción, su resultado, la siguiente). El 3.1 viejo ya espera y no conoce el campo.
         */
        fun blockingFor(model: String): String? = if ("3.1-flash-live" in model) null else "BLOCKING"
    }
}
