package com.controlxia.brain.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Utilidades para la pantalla de configuración del LLM (RF-21). */
object LlmDiagnostics {

    /**
     * Manda un pedido mínimo al proveedor. Devuelve un texto de éxito o el
     * error real de la API (clave inválida, modelo inexistente, sin red…).
     */
    suspend fun testConnection(
        config: LlmConfig,
        factory: (LlmConfig) -> LlmProvider = LlmProviderFactory::create,
    ): Result<String> = runCatching {
        val started = System.currentTimeMillis()
        val response = factory(config).complete(
            listOf(ChatMessage(ChatRole.USER, "Respondé solamente con la palabra OK.")),
        )
        val ms = System.currentTimeMillis() - started
        "Conectado a ${config.model} en $ms ms. Respuesta: \"${response.text.trim().take(40)}\""
    }

    /** Modelos instalados en un servidor Ollama (GET /api/tags). */
    suspend fun ollamaModels(baseUrl: String): List<String> {
        val response = HttpJson.get(OllamaProvider.rootUrl(baseUrl) + "/api/tags")
        return (response["models"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("name").stringOrNull }
    }

    /**
     * Los modelos que el proveedor tiene disponibles para esta clave (para elegir uno que exista de verdad).
     * Para los servicios compatibles con OpenAI (Groq, OpenRouter…) quedan afuera los de audio, imágenes y embeddings.
     */
    suspend fun listModels(type: LlmProviderType, apiKey: String, baseUrl: String = ""): List<String> {
        val ids: List<String> = when (type) {
            LlmProviderType.OLLAMA -> return ollamaModels(baseUrl.ifBlank { type.defaultBaseUrl!! })
            LlmProviderType.ANTHROPIC -> HttpJson.get(
                "https://api.anthropic.com/v1/models?limit=100",
                mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01"),
            )["data"].arrayOrEmpty.mapNotNull { (it as? JsonObject)?.get("id").stringOrNull }
            LlmProviderType.GEMINI -> HttpJson.get(
                "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200",
                mapOf("x-goog-api-key" to apiKey),
            )["models"].arrayOrEmpty.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val methods = obj["supportedGenerationMethods"].arrayOrEmpty.mapNotNull { it.stringOrNull }
                obj["name"].stringOrNull?.removePrefix("models/")?.takeIf { "generateContent" in methods }
            }
            LlmProviderType.OPENAI, LlmProviderType.GROQ, LlmProviderType.OPENROUTER, LlmProviderType.CEREBRAS,
            LlmProviderType.OPENAI_COMPATIBLE -> {
                val base = baseUrl.ifBlank { type.defaultBaseUrl.orEmpty() }.trimEnd('/')
                if (base.isBlank()) throw LlmException("Falta la URL base del proveedor")
                HttpJson.get("$base/models", if (apiKey.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey"))["data"]
                    .arrayOrEmpty.mapNotNull { (it as? JsonObject)?.get("id").stringOrNull }
            }
        }
        return ids.filterNot { id -> NOT_CHAT.any { it in id.lowercase() } }.distinct().sorted()
    }

    /** Modelos que no sirven para conversar con herramientas. */
    private val NOT_CHAT = listOf(
        "whisper", "tts", "embedding", "embed", "dall-e", "moderation", "transcribe", "audio", "image", "guard",
        "davinci", "babbage", "realtime", "search", "orpheus", "playai", "aqa", "veo", "imagen", "lyria",
    )
}
