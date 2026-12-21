package com.controlxia.windows

import com.controlxia.windows.audio.Microphone
import com.controlxia.windows.config.AppSettings
import com.controlxia.windows.config.SettingsRepository
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class MicrophoneGainTest {
    @Test fun `a very quiet microphone gets boosted, a loud one is left alone`() {
        assertEquals(30f, Microphone.gainFor(64))
        assertEquals(10f, Microphone.gainFor(600))
        assertEquals(1f, Microphone.gainFor(12_000))
        assertEquals(30f, Microphone.gainFor(0))
    }

    @Test fun `old settings without microphone fields load with the default device and no boost`() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val f = File(dir, "settings.json").apply { writeText("""{"agentName":"Beto","stt":{"engine":"WHISPER_CLOUD"}}""") }
        val s = SettingsRepository(f).current
        assertEquals("Beto", s.agentName)
        assertEquals("", s.stt.micDevice)
        assertEquals(1f, s.stt.micGain)
        assertEquals(AppSettings().stt.micGain, s.stt.micGain)
        dir.deleteRecursively()
    }
}
