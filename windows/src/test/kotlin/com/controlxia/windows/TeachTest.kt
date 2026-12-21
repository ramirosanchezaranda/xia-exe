package com.controlxia.windows

import com.controlxia.windows.actions.ScreenElement
import com.controlxia.windows.actions.ScreenSnapshot
import com.controlxia.windows.input.UserActivity
import com.controlxia.windows.live.LivePrompt
import com.controlxia.windows.live.waitForUserTool
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TeachTest {
    @Test fun `returns what changed after the user acts`() = runTest {
        val activity = UserActivity({ testScheduler.currentTime })
        var snap = ScreenSnapshot("ps", "Foto", listOf(ScreenElement(1, "Capas", "botón", 0, 0, 1, 1)))
        val t = waitForUserTool(activity, { snap }, { testScheduler.currentTime })
        val r = async { t.run(buildJsonObject { put("what", "Elegí Selección rápida"); put("seconds", 30) }) }
        advanceTimeBy(1_000); activity.onUserInput()
        snap = snap.copy(elements = snap.elements + ScreenElement(2, "Selección rápida", "botón", 0, 0, 1, 1))
        advanceTimeBy(2_000)
        assertTrue(r.await().text.startsWith("El usuario terminó."))
        assertTrue(r.await().text.contains("Selección rápida"))
    }

    @Test fun `keeps waiting while the user is still moving`() = runTest {
        val activity = UserActivity({ testScheduler.currentTime })
        val t = waitForUserTool(activity, { null }, { testScheduler.currentTime })
        val r = async { t.run(buildJsonObject { put("what", "x"); put("seconds", 30) }) }
        advanceTimeBy(1_000)
        repeat(5) { activity.onUserInput(); advanceTimeBy(1_000) }     // sigue moviendo el mouse
        assertTrue(!r.isCompleted)
        advanceTimeBy(1_000)
        assertTrue(r.await().text.startsWith("El usuario terminó."))
    }

    @Test fun `times out when the user does nothing`() = runTest {
        val t = waitForUserTool(UserActivity({ testScheduler.currentTime }), { null }, { testScheduler.currentTime })
        assertEquals(
            "Pasaron 5 segundos sin que el usuario hiciera nada.",
            t.run(buildJsonObject { put("what", "x"); put("seconds", 5) }).text,
        )
    }

    @Test fun `learning rules are in the live prompt`() {
        val p = LivePrompt.build("Xia", "", sendScreen = true)
        assertTrue(p.contains("app_notes_read")); assertTrue(p.contains("app_notes_save")); assertTrue(p.contains("read_web_page"))
    }

    @Test fun `teach rules are in the live prompt`() {
        val p = LivePrompt.build("Xia", "", sendScreen = true)
        assertTrue(p.contains("wait_for_user")); assertTrue(p.contains("overlay_mark"))
    }
}
