package com.controlxia.windows

import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.windows.assistant.Diagnostics
import com.controlxia.windows.config.AppSettings
import com.controlxia.windows.config.LlmPreferences
import com.controlxia.windows.config.SettingsRepository
import java.io.File
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticsTest {

    @Test
    fun `keys, tokens and emails never reach the report`() {
        val raw = "HTTP 401 key gsk_abcdefghijklmnop1234 Authorization: Bearer sk-proj-ABCDEFGHIJKLMNOP " +
            "url ?key=AIzaSyA1234567890abcdefghijk user someone@example.com sk-ant-api03-xyzxyzxyzxyz"
        val out = Diagnostics.redact(raw)
        listOf("gsk_abcdef", "sk-proj-ABC", "AIzaSyA123", "someone@example.com", "sk-ant-api03").forEach {
            assertFalse(it in out, "quedó $it en: $out")
        }
        assertTrue("HTTP 401" in out && "[CLAVE]" in out && "[correo]" in out)
    }

    @Test
    fun `the report says which brain, model and keys are set and carries the log`() {
        val s = AppSettings(llm = LlmPreferences(active = LlmProviderType.GROQ, fallback = LlmProviderType.OLLAMA))
        val text = Diagnostics.report(
            s, hasKey = { false }, status = listOf("Asistente: fase THINKING"),
            log = listOf("2026-12-20T10:00:00 INFO Cerebro: paso 1: GROQ/x · 3 mensajes"),
            now = LocalDateTime.of(2026, 12, 20, 10, 0),
        )
        assertTrue("Principal: Groq" in text && "clave FALTA" in text, text)
        assertTrue("Respaldo: Ollama" in text && "clave no hace falta" in text, text)
        assertTrue("fase THINKING" in text && "paso 1: GROQ" in text, text)
    }

    @Test
    fun `saving shows when it happened, and the save button writes again`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val repo = SettingsRepository(File(dir, "settings.json"))
        assertEquals(0, repo.saved.value.at)
        repo.update { it.copy(agentName = "Lola") }
        assertTrue(repo.saved.value.at > 0 && repo.saved.value.error == null)
        assertTrue(repo.saveNow())
        assertTrue("Lola" in File(dir, "settings.json").readText())
        dir.deleteRecursively()
    }
}
