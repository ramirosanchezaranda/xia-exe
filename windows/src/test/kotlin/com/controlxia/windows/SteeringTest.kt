package com.controlxia.windows

import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.windows.config.LlmConfigResolver
import com.controlxia.windows.config.SecretStore
import com.controlxia.windows.config.SettingsRepository
import com.controlxia.windows.voice.isStopPhrase
import kotlin.io.path.createTempFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SteeringTest {
    @Test fun `stop phrases`() {
        listOf("pará", "Pará, pará", "basta", "cancelá todo", "detenete por favor", "frená ya", "stop", "Xia, pará", "pará ya por favor")
            .forEach { assertTrue(isStopPhrase(it, "Xia"), it) }
        listOf("pará de usar negrita", "basta de rojo, usá azul", "cancelá la suscripción en la página", "agregá los números", "")
            .forEach { assertFalse(isStopPhrase(it, "Xia"), it) }
    }

    private class MemorySecrets : SecretStore {
        val m = mutableMapOf<String, String>()
        override fun get(key: String) = m[key].orEmpty()
        override fun set(key: String, value: String) { m[key] = value }
    }

    @Test fun `screen chain needs a configured model with key`() {
        val settings = SettingsRepository(createTempFile().toFile())
        val secrets = MemorySecrets()
        val r = LlmConfigResolver(settings, secrets)
        assertTrue(r.screenChain().isEmpty())
        settings.update { it.copy(llm = it.llm.copy(screenProvider = LlmProviderType.GEMINI, screenModel = "gemini-3.8-flash")) }
        assertTrue(r.screenChain().isEmpty())
        secrets.set(SecretStore.llmKey(LlmProviderType.GEMINI), "k")
        assertEquals("gemini-3.8-flash", r.screenChain().single().model)
    }
}
