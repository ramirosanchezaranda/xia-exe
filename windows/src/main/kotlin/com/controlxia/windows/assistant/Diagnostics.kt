package com.controlxia.windows.assistant

import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.windows.config.AppPaths
import com.controlxia.windows.config.AppSettings
import com.controlxia.windows.config.SttEngine
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * El informe para encontrar por qué algo no anduvo: la configuración que importa (sin claves) y las últimas
 * líneas del registro, con todo lo que parezca una clave o un correo tapado. Se copia o se guarda en el Escritorio.
 */
object Diagnostics {

    private val secretPatterns = listOf(
        Regex("sk-ant-[A-Za-z0-9_\\-]{8,}"),
        Regex("sk-[A-Za-z0-9_\\-]{12,}"),
        Regex("gsk_[A-Za-z0-9]{12,}"),
        Regex("csk-[A-Za-z0-9]{12,}"),
        Regex("AIza[0-9A-Za-z_\\-]{20,}"),
        Regex("(?i)(bearer|x-api-key|x-goog-api-key|api[_-]?key|access[_-]?key|token)([\"'=: ]+)[A-Za-z0-9._\\-]{12,}"),
        Regex("(?i)([?&]key=)[A-Za-z0-9._\\-]{12,}"),
    )
    private val email = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")

    /** Tapa claves, tokens y correos. */
    fun redact(text: String): String {
        var out = text
        for (p in secretPatterns) {
            out = p.replace(out) { m ->
                if (m.groupValues.size >= 3 && m.groupValues[2].isNotEmpty()) m.groupValues[1] + m.groupValues[2] + "[CLAVE]"
                else if (m.groupValues.size == 2) m.groupValues[1] + "[CLAVE]"
                else "[CLAVE]"
            }
        }
        return email.replace(out, "[correo]")
    }

    /** Las últimas [lines] líneas del registro. */
    fun tail(file: File = AppPaths.logFile, lines: Int = 400): List<String> =
        runCatching { file.readLines().takeLast(lines) }.getOrDefault(emptyList())

    fun report(
        s: AppSettings,
        hasKey: (LlmProviderType) -> Boolean,
        status: List<String>,
        log: List<String>,
        now: LocalDateTime = LocalDateTime.now(),
    ): String = redact(buildString {
        appendLine("== Informe de eterControl · ${now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))} ==")
        appendLine("Windows: ${System.getProperty("os.name")} ${System.getProperty("os.version")} · Java ${System.getProperty("java.version")}")
        appendLine()
        appendLine("-- Cerebro --")
        val brain = s.llm.forType(s.llm.active)
        appendLine("Principal: ${s.llm.active.displayName} · modelo ${brain.model.ifBlank { "(sin elegir)" }} · clave ${keyState(s.llm.active, hasKey)}" +
            if (brain.baseUrl.isNotBlank()) " · URL ${brain.baseUrl}" else "")
        s.llm.fallback?.let { f -> appendLine("Respaldo: ${f.displayName} · modelo ${s.llm.forType(f).model} · clave ${keyState(f, hasKey)}") }
        s.llm.screenProvider?.let { p -> appendLine("Para la pantalla: ${p.displayName} · ${s.llm.screenModel}") }
        appendLine()
        appendLine("-- Voz --")
        appendLine("Transcripción: ${s.stt.engine.displayName}" + when (s.stt.engine) {
            SttEngine.WHISPER_CLOUD -> " · ${s.stt.cloudModel} · ${s.stt.cloudBaseUrl}"
            SttEngine.WHISPER_LOCAL -> " · ${s.stt.localModel}"
            SttEngine.VOSK -> ""
        })
        appendLine("Activación: ${s.wake.engine} · escucha ${if (s.listeningPaused) "PAUSADA" else "activa"} · modo conversación ${s.conversationMode}")
        appendLine()
        appendLine("-- En vivo --")
        appendLine("Servicio: ${s.live.provider.displayName} · modelo ${s.live.modelOrDefault().ifBlank { "(el del cerebro)" }} · pantalla ${s.live.sendScreen} · clics estrictos ${s.live.strictTargets}")
        appendLine("Modo del agente: ${s.agentMode.displayName}")
        if (s.permissions.isNotEmpty()) appendLine("Permisos cambiados: ${s.permissions.entries.joinToString { "${it.key.displayName}=${it.value.displayName}" }}")
        appendLine()
        if (status.isNotEmpty()) {
            appendLine("-- Estado ahora --")
            status.forEach { appendLine(it) }
            appendLine()
        }
        appendLine("-- Registro (últimas ${log.size} líneas) --")
        log.forEach { appendLine(it) }
    })

    private fun keyState(type: LlmProviderType, hasKey: (LlmProviderType) -> Boolean) = when {
        !type.needsApiKey -> "no hace falta"
        hasKey(type) -> "cargada"
        else -> "FALTA"
    }

    /** Dónde guardarlo: el Escritorio (también el de OneDrive) o, si no hay, la carpeta de datos. */
    fun saveToDesktop(text: String, now: LocalDateTime = LocalDateTime.now()): File {
        val home = File(System.getProperty("user.home"))
        val desktop = listOf(File(home, "Desktop"), File(home, "OneDrive/Desktop"), File(home, "Escritorio"), File(home, "OneDrive/Escritorio"))
            .firstOrNull { it.isDirectory } ?: AppPaths.dataDir
        val file = File(desktop, "eterControl-informe-${now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))}.txt")
        file.writeText(text)
        return file
    }
}
