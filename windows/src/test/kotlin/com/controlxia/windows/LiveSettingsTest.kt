package com.controlxia.windows

import com.controlxia.brain.live.LiveProvider
import com.controlxia.windows.config.SettingsRepository
import com.controlxia.windows.live.LiveUsage
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class LiveSettingsTest {
    private val dir = Files.createTempDirectory("cxia-live").toFile()

    @Test fun `old settings file loads with live defaults`() {
        val f = dir.resolve("settings.json").apply { writeText("""{"agentName":"Lola"}""") }
        val s = SettingsRepository(f).current
        assertEquals("Lola", s.agentName); assertEquals(LiveProvider.GEMINI, s.live.provider)
        assertEquals("gemini-3.1-flash-live-preview", s.live.modelOrDefault()); assertEquals("Ctrl+Alt+Space", s.live.hotkey)
        assertEquals("Kore", s.live.voiceOrDefault()); assertEquals("", s.customInstructions)
    }

    @Test fun `usage accumulates per day and resets the next day`() {
        var day = LocalDate.of(2026, 12, 15)
        val u = LiveUsage(dir.resolve("u.json")) { day }
        u.add(90); u.add(30)
        assertEquals(120, u.usedTodaySeconds()); assertEquals(60 * 60 - 120, u.remainingSeconds(60))
        day = day.plusDays(1); assertEquals(0, u.usedTodaySeconds())
        u.add(10); assertEquals(10, u.usedTodaySeconds())
    }

    @Test fun `corrupt usage file counts as zero and zero limit is unlimited`() {
        val f = dir.resolve("u2.json").apply { writeText("{roto") }
        val u = LiveUsage(f) { LocalDate.of(2026, 12, 15) }
        assertEquals(0, u.usedTodaySeconds()); assertEquals(Long.MAX_VALUE, u.remainingSeconds(0))
        u.add(5); assertEquals(5, u.usedTodaySeconds())
    }

    @Test fun `usage never goes below zero remaining`() {
        val u = LiveUsage(dir.resolve("u3.json")) { LocalDate.of(2026, 12, 15) }
        u.add(4_000); assertEquals(0, u.remainingSeconds(60))
    }
}
