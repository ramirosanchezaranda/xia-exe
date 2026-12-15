package com.controlxia.windows.config

import com.controlxia.brain.llm.LlmConfig
import com.controlxia.brain.llm.LlmProviderType

/** Arma la configuración lista para usar combinando preferencias y claves guardadas. */
class LlmConfigResolver(private val settings: SettingsRepository, private val secrets: SecretStore) {

    /** Principal y, si hay, respaldo. Vacío = falta configurar. */
    fun activeChain(): List<LlmConfig> {
        val s = settings.current
        return listOfNotNull(s.llm.active, s.llm.fallback).distinct().mapNotNull { resolve(it) }
    }

    /**
     * El modelo elegido para manejar la pantalla. Vacío si no se eligió o falta
     * la clave o la URL: ahí se usa el modelo de siempre.
     */
    fun screenChain(): List<LlmConfig> {
        val llm = settings.current.llm
        val type = llm.screenProvider ?: return emptyList()
        if (llm.screenModel.isBlank()) return emptyList()
        val key = secrets.get(SecretStore.llmKey(type))
        if (type.needsApiKey && key.isBlank()) return emptyList()
        val baseUrl = llm.forType(type).baseUrl.ifBlank { type.defaultBaseUrl.orEmpty() }
        if (type.needsBaseUrl && baseUrl.isBlank()) return emptyList()
        return listOf(LlmConfig(type, key, llm.screenModel.trim(), baseUrl.ifBlank { null }))
    }

    /** Config de [type], o null si faltan datos (modelo, clave o URL). */
    fun resolve(type: LlmProviderType): LlmConfig? {
        val p = settings.current.llm.forType(type)
        val key = secrets.get(SecretStore.llmKey(type))
        if (p.model.isBlank()) return null
        if (type.needsApiKey && key.isBlank()) return null
        val baseUrl = p.baseUrl.ifBlank { type.defaultBaseUrl.orEmpty() }
        if (type.needsBaseUrl && baseUrl.isBlank()) return null
        return LlmConfig(type, key, p.model, baseUrl.ifBlank { null }, p.effort.ifBlank { null })
    }

    /**
     * Key para Whisper en la nube: la propia si se cargó; si no, la de un
     * proveedor del cerebro que use el mismo servidor (ej. la de Groq).
     */
    fun sttCloudKey(): String {
        secrets.get(SecretStore.STT_CLOUD_KEY).takeIf { it.isNotBlank() }?.let { return it }
        val host = hostOf(settings.current.stt.cloudBaseUrl) ?: return ""
        return LlmProviderType.values().firstNotNullOfOrNull { type ->
            val url = settings.current.llm.forType(type).baseUrl.ifBlank { type.defaultBaseUrl.orEmpty() }
            secrets.get(SecretStore.llmKey(type)).takeIf { it.isNotBlank() && hostOf(url) == host }
        }.orEmpty()
    }

    private fun hostOf(url: String): String? = runCatching { java.net.URI(url.trim()).host?.lowercase() }.getOrNull()

    /** Qué falta para poder usar [type], para mostrarlo en la UI. */
    fun missing(type: LlmProviderType): String? {
        val p = settings.current.llm.forType(type)
        return when {
            p.model.isBlank() -> "Falta el modelo"
            type.needsApiKey && secrets.get(SecretStore.llmKey(type)).isBlank() -> "Falta la API key"
            type.needsBaseUrl && p.baseUrl.ifBlank { type.defaultBaseUrl.orEmpty() }.isBlank() -> "Falta la URL"
            else -> null
        }
    }
}
