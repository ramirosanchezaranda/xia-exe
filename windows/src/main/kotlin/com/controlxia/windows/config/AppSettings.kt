package com.controlxia.windows.config

import com.controlxia.brain.live.LiveProvider
import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.windows.actions.MouseSpeed
import com.controlxia.windows.mcp.McpServerConfig
import com.controlxia.windows.voice.WhisperModel
import kotlinx.serialization.Serializable

/** Motor de palabra de activación. */
@Serializable
enum class WakeEngineType(val displayName: String) {
    PORCUPINE("Porcupine (Picovoice, requiere AccessKey)"),
    VOSK("Vosk (sin cuenta, cualquier nombre)"),
    NONE("Ninguno (solo atajo de teclado)"),
}

@Serializable
data class ProviderSettings(
    val model: String = "",
    val baseUrl: String = "",
    /** Solo Anthropic: "low" | "medium" | "high". Vacío = no se envía. */
    val effort: String = "",
)

@Serializable
data class LlmPreferences(
    val active: LlmProviderType = LlmProviderType.ANTHROPIC,
    /** Proveedor de respaldo si el principal falla (null = sin respaldo). */
    val fallback: LlmProviderType? = null,
    val providers: Map<LlmProviderType, ProviderSettings> = mapOf(
        LlmProviderType.ANTHROPIC to ProviderSettings(model = "claude-opus-5-5", effort = "low"),
    ),
    /** Modelo con visión solo para manejar la pantalla (null = el mismo de siempre). Usa la clave de ese proveedor. */
    val screenProvider: LlmProviderType? = null,
    val screenModel: String = "",
) {
    fun forType(type: LlmProviderType): ProviderSettings =
        providers[type] ?: ProviderSettings(
            model = type.suggestedModels.firstOrNull().orEmpty(),
            baseUrl = type.defaultBaseUrl.orEmpty(),
        )
}

@Serializable
data class VoicePreferences(
    /** Nombre de la voz SAPI, o vacío para la voz por defecto. */
    val voiceName: String = "",
    /** -10 (lento) a 10 (rápido). */
    val rate: Int = 0,
    /** -10 (grave) a 10 (agudo). */
    val pitch: Int = 0,
    /** 0 a 100. */
    val volume: Int = 100,
)

/** Quién hace la transcripción final de cada frase. */
@Serializable
enum class SttEngine(val displayName: String) {
    WHISPER_CLOUD("Whisper en la nube (Groq u OpenAI) · el más preciso"),
    WHISPER_LOCAL("Whisper local · preciso y sin internet"),
    VOSK("Vosk · rápido y sin internet, menos preciso"),
}

@Serializable
data class SttPreferences(
    val engine: SttEngine = SttEngine.WHISPER_CLOUD,
    /** API compatible con OpenAI: Groq por defecto. */
    val cloudBaseUrl: String = "https://api.groq.com/openai/v1",
    val cloudModel: String = "whisper-large-v3-turbo",
    val localModel: WhisperModel = WhisperModel.SMALL,
    /** Nombre del micrófono; vacío = el predeterminado de Windows. */
    val micDevice: String = "",
    /** Cuánto se amplifica el micrófono (1 = nada, hasta 30). */
    val micGain: Float = 1f,
)

@Serializable
data class WakePreferences(
    val engine: WakeEngineType = WakeEngineType.VOSK,
    /** Palabra de fábrica de Porcupine (nombre del enum BuiltInKeyword). */
    val porcupineKeyword: String = "JARVIS",
    /** Modelo propio .ppn para Windows (ej. "Xia"); vacío = palabra de fábrica. */
    val customKeywordPath: String = "",
    /** Modelo de idioma de Porcupine (ej. porcupine_params_es.pv) para el .ppn propio. */
    val porcupineModelPath: String = "",
    /** 0.0 a 1.0: más alto detecta más, pero con más falsos positivos. */
    val sensitivity: Float = 0.5f,
    /** Frase que busca Vosk (puede ser el nombre del asistente). */
    val voskPhrase: String = "xia",
)

/** Colores y transparencia de lo que el agente dibuja sobre la pantalla (tarjetas, marcas, flechas). */
@Serializable
data class OverlayStyle(
    val background: String = "#1E1E2E",
    val text: String = "#FFFFFF",
    val accent: String = "#7C5CFF",
    val opacity: Float = 0.92f,
)

/** Cómo trabaja el agente con la pantalla (ideas de freefall). */
@Serializable
enum class AgentMode(val displayName: String) {
    ACT("Actuar: hace las cosas"),
    GUIDE("Guía: señala y explica, no toca nada"),
    DRY_RUN("Prueba: muestra dónde actuaría, sin hacer clic"),
}

/** Modo en vivo: hablar de corrido con el agente mientras ve la pantalla. */
@Serializable
data class LivePreferences(
    val provider: LiveProvider = LiveProvider.GEMINI,
    /** Vacío = el primero de la lista del servicio. */
    val model: String = "",
    val voice: String = "",
    val hotkey: String = "Ctrl+Alt+Space",
    /** Mandar capturas de la pantalla mientras dura la sesión. */
    val sendScreen: Boolean = true,
    /** Cuánto tiene que estar quieto el usuario para que el agente siga usando el mouse. */
    val resumeAfterMs: Long = 2_000,
    /** Tope de minutos por día (0 = sin tope): el audio en vivo se cobra por minuto. */
    val dailyMinutes: Int = 60,
    /** Nivel de volumen del micrófono con el que se corta al agente cuando habla (con parlantes). */
    val bargeInLevel: Int = 1_800,
    /** Un clic por coordenadas tiene que caer cerca de un botón o campo conocido (evita tocar cualquier cosa). */
    val strictTargets: Boolean = true,
) {
    fun modelOrDefault() = model.takeUnless { it.isBlank() || it in LiveProvider.RETIRED } ?: provider.models.first()
    fun voiceOrDefault() = voice.ifBlank { provider.voices.first() }
}

@Serializable
data class AppSettings(
    val agentName: String = "Xia",
    val wake: WakePreferences = WakePreferences(),
    val hotkey: String = "Ctrl+Alt+X",
    val listeningPaused: Boolean = false,
    val autostart: Boolean = true,
    /** Carpeta del modelo de Vosk; vacío = el descargado por la app. */
    val voskModelPath: String = "",
    val llm: LlmPreferences = LlmPreferences(),
    val voice: VoicePreferences = VoicePreferences(),
    val stt: SttPreferences = SttPreferences(),
    /** Dejar que la app del teléfono maneje esta PC por la red de casa. */
    val phoneLink: Boolean = false,
    /** Nombre con el que aparece la PC en el teléfono; vacío = nombre de Windows. */
    val pcName: String = "",
    /** Servidores MCP configurados (integraciones con programas). */
    val mcpServers: List<McpServerConfig> = emptyList(),
    val permissions: Map<ActionCategory, PermissionPolicy> = emptyMap(),
    val historyEnabled: Boolean = true,
    /** Después de responder sigue escuchando sin la palabra de activación. */
    val conversationMode: Boolean = true,
    /** Cuántos segundos de silencio cierran la conversación (4 a 15). */
    val followUpSeconds: Int = 8,
    val onboardingDone: Boolean = false,
    /** Velocidad con la que el agente mueve el mouse. */
    val mouseSpeed: MouseSpeed = MouseSpeed.FAST,
    /** Ya se le explicó al usuario que el agente usa el mouse y el teclado sin preguntar cada clic. */
    val agentIntroShown: Boolean = false,
    /** Aspecto de la pizarra que el agente muestra sobre la pantalla. */
    val overlay: OverlayStyle = OverlayStyle(),
    val live: LivePreferences = LivePreferences(),
    /** Instrucciones propias que se suman al comportamiento del agente (tono, costumbres, datos). */
    val customInstructions: String = "",
    /** Actuar, solo guiar o probar sin hacer clic. */
    val agentMode: AgentMode = AgentMode.ACT,
    /** Apariencia de las ventanas: "system" (la de Windows), "light" o "dark". */
    val appearance: String = "system",
) {
    fun policy(category: ActionCategory): PermissionPolicy =
        permissions[category] ?: category.defaultPolicy
}
