package com.controlxia.brain.llm

/**
 * Abstracción de proveedor de LLM. El resto de la app solo habla con esta
 * interfaz: cambiar de proveedor es cuestión de configuración, no de código.
 */
interface LlmProvider {

    /**
     * Envía la conversación (más las tools disponibles) y devuelve la decisión
     * del modelo.
     * @throws LlmException si la API falla (key inválida, red, modelo inexistente).
     */
    suspend fun complete(
        messages: List<ChatMessage>,
        tools: List<ToolSpec> = emptyList(),
    ): LlmResponse
}

/**
 * Proveedores soportados, con sus modelos sugeridos. El usuario también puede
 * escribir a mano cualquier ID de modelo nuevo sin actualizar la app.
 */
enum class LlmProviderType(
    val displayName: String,
    val suggestedModels: List<String>,
    val needsApiKey: Boolean = true,
    val needsBaseUrl: Boolean = false,
    val defaultBaseUrl: String? = null,
    /** Dónde se saca la clave. */
    val keyUrl: String? = null,
    /** Si tiene uso gratis, en qué condiciones (para mostrarlo al elegir). */
    val freeNote: String? = null,
    /** Habla la API de OpenAI (Chat Completions) en [defaultBaseUrl]. */
    val openAiWire: Boolean = false,
) {
    ANTHROPIC(
        displayName = "Anthropic (Claude)",
        suggestedModels = listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"),
        keyUrl = "https://console.anthropic.com/settings/keys",
    ),
    OPENAI(
        displayName = "OpenAI (GPT)",
        suggestedModels = listOf("gpt-4o-mini", "gpt-4o"),
        defaultBaseUrl = "https://api.openai.com/v1",
        keyUrl = "https://platform.openai.com/api-keys",
        openAiWire = true,
    ),
    GEMINI(
        displayName = "Google (Gemini)",
        suggestedModels = listOf("gemini-2.5-flash", "gemini-2.5-pro"),
        keyUrl = "https://aistudio.google.com/apikey",
        freeNote = "Tiene plan gratis con límites por minuto y por día.",
    ),
    GROQ(
        displayName = "Groq (gratis, muy rápido)",
        suggestedModels = emptyList(),
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        keyUrl = "https://console.groq.com/keys",
        freeNote = "Plan gratis sin tarjeta; los límites se ven en tu cuenta.",
        openAiWire = true,
    ),
    OPENROUTER(
        displayName = "OpenRouter (modelos gratis)",
        suggestedModels = emptyList(),
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        keyUrl = "https://openrouter.ai/settings/keys",
        freeNote = "Los modelos que terminan en «:free» son gratis (unos 50 pedidos por día).",
        openAiWire = true,
    ),
    CEREBRAS(
        displayName = "Cerebras (crédito de prueba)",
        suggestedModels = emptyList(),
        defaultBaseUrl = "https://api.cerebras.ai/v1",
        keyUrl = "https://cloud.cerebras.ai",
        freeNote = "Da un crédito de prueba que vence; después es pago.",
        openAiWire = true,
    ),
    OLLAMA(
        displayName = "Ollama (local, sin internet)",
        suggestedModels = listOf("qwen3:8b", "gpt-oss:20b", "qwen3:4b", "qwen2.5vl:7b"),
        needsApiKey = false,
        needsBaseUrl = true,
        defaultBaseUrl = "http://localhost:11434",
    ),
    OPENAI_COMPATIBLE(
        displayName = "Compatible OpenAI (Groq, OpenRouter…)",
        suggestedModels = emptyList(),
        needsApiKey = false,
        needsBaseUrl = true,
    );
}

/** Configuración resuelta de un proveedor, lista para crear el cliente. */
data class LlmConfig(
    val type: LlmProviderType,
    val apiKey: String,
    val model: String,
    /** Para OLLAMA / OPENAI_COMPATIBLE, ej: "https://api.groq.com/openai/v1". */
    val baseUrl: String? = null,
    /**
     * Esfuerzo de razonamiento para Anthropic ("low", "medium", "high"…).
     * Vacío = no se envía. "low" da respuestas más rápidas, ideal para voz.
     */
    val effort: String? = null,
)

object LlmProviderFactory {

    fun create(config: LlmConfig): LlmProvider = when (config.type) {
        LlmProviderType.ANTHROPIC -> AnthropicProvider(config.apiKey, config.model, config.effort)
        LlmProviderType.GEMINI -> GeminiProvider(config.apiKey, config.model)
        LlmProviderType.OLLAMA -> OllamaProvider(
            model = config.model,
            baseUrl = config.baseUrl?.ifBlank { null } ?: LlmProviderType.OLLAMA.defaultBaseUrl!!,
        )
        LlmProviderType.OPENAI, LlmProviderType.GROQ, LlmProviderType.OPENROUTER, LlmProviderType.CEREBRAS,
        LlmProviderType.OPENAI_COMPATIBLE -> OpenAiCompatibleProvider(
            apiKey = config.apiKey,
            model = config.model,
            baseUrl = config.baseUrl?.ifBlank { null }
                ?: config.type.defaultBaseUrl
                ?: throw LlmException("Falta la base URL del proveedor"),
            providerType = config.type,
        )
    }
}
