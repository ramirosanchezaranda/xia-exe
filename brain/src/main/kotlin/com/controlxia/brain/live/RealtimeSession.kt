package com.controlxia.brain.live

import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ToolResult
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Servicios de voz en vivo. Gemini y OpenAI mandan audio de ida y vuelta por WebSocket con la misma clave que su chat;
 * [CASCADE] encadena transcripción, el cerebro elegido (Groq, Ollama…) y la voz de Windows, sin clave propia.
 */
@Serializable
enum class LiveProvider(
    val displayName: String,
    /** De qué proveedor sale la clave; null = no necesita una propia. */
    val keyFrom: LlmProviderType?,
    val models: List<String>,
    val voices: List<String>,
) {
    GEMINI("Gemini Live (Google)", LlmProviderType.GEMINI, listOf("gemini-live-1", "gemini-4-live"), listOf("Kore", "Puck", "Aoede", "Charon")),
    OPENAI("OpenAI Realtime", LlmProviderType.OPENAI, listOf("gpt-realtime-2.1", "gpt-realtime-2.1-mini"), listOf("marin", "cedar")),
    CASCADE("Groq o modelo local (encadenado)", null, listOf(""), listOf("")),
    ;

    companion object {
        /** Modelos que ya no conviene usar: se cambian solos por el de por defecto. */
        val RETIRED = setOf("gemini-3.1-flash-live-preview", "gemini-2.5-flash-live-preview")
    }
}

/** Lo que pasa en una sesión en vivo, ya traducido a un vocabulario común a todos los servicios. */
sealed interface LiveEvent {
    /** Audio de la voz del agente: PCM de 16 bits a 24 kHz. */
    data class AudioOut(val pcm24k: ByteArray) : LiveEvent
    data class UserTranscript(val text: String, val final: Boolean) : LiveEvent
    data class ModelTranscript(val text: String, val final: Boolean) : LiveEvent
    data class ToolCall(val id: String, val name: String, val arguments: JsonObject) : LiveEvent
    data class ToolCancel(val ids: List<String>) : LiveEvent
    /** El usuario habló encima: hay que cortar el audio que se estaba reproduciendo. */
    data object Interrupted : LiveEvent
    data object TurnComplete : LiveEvent
    /**
     * En qué anda el agente cuando todavía no hay nada que decir (ej. "Transcribiendo…", "Pensando con X… 12 s"),
     * para que el indicador no quede quieto. [listening] = sigue escuchando (ej. "Te escucho…").
     */
    data class Working(val text: String, val listening: Boolean = false) : LiveEvent
    data class Usage(val inputTokens: Int, val outputTokens: Int) : LiveEvent
    /** El servidor va a cortar la conexión en [timeLeftMs]: conviene reconectar. */
    data class GoingAway(val timeLeftMs: Long) : LiveEvent
    data class Failed(val message: String, val retryable: Boolean) : LiveEvent
    data object Closed : LiveEvent
}

data class LiveSetup(
    val model: String,
    val apiKey: String,
    val instructions: String,
    val tools: List<ToolSpec>,
    val voice: String,
    val languageCode: String = "es-US",
    val googleSearch: Boolean = true,
)

/** Lo que admite cada servicio: cambia cada cuánto se le pueden mandar capturas y a qué frecuencia va el audio. */
data class LiveCapabilities(val continuousVideo: Boolean, val minFrameIntervalMs: Long, val inputSampleRate: Int)

class LiveException(message: String) : Exception(message)

/** Una conversación de voz en vivo con un servicio: audio, capturas y herramientas, todo por una conexión. */
interface RealtimeSession {
    val capabilities: LiveCapabilities
    val events: Flow<LiveEvent>

    /** Vuelve cuando el servidor confirma; [LiveException] si falla (15 s como máximo). */
    suspend fun connect(setup: LiveSetup)

    /** Misma configuración, reanudando la conversación si el servidor dio un identificador. */
    suspend fun reconnect()

    fun sendAudio(pcm16k: ShortArray)

    /** False si la captura se descartó (por tamaño o por ritmo). */
    fun sendFrame(jpeg: ByteArray): Boolean

    fun sendText(text: String)
    fun sendToolResult(id: String, name: String, result: ToolResult)
    fun close()
}
