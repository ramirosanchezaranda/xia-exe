package com.controlxia.brain.live

import com.controlxia.brain.llm.LlmProviderType
import kotlinx.serialization.Serializable

/** Servicios de voz en vivo (audio de ida y vuelta por WebSocket). Usan la misma clave que su chat. */
@Serializable
enum class LiveProvider(
    val displayName: String,
    val keyFrom: LlmProviderType,
    val models: List<String>,
    val voices: List<String>,
) {
    GEMINI("Gemini Live (Google)", LlmProviderType.GEMINI, listOf("gemini-3.1-flash-live-preview"), listOf("Kore", "Puck", "Aoede", "Charon")),
    OPENAI("OpenAI Realtime", LlmProviderType.OPENAI, listOf("gpt-realtime-2.1", "gpt-realtime-2.1-mini"), listOf("marin", "cedar")),
}
