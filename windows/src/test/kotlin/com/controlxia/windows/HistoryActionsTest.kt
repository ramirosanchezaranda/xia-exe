package com.controlxia.windows

import com.controlxia.brain.agent.ActionStatus
import com.controlxia.brain.agent.ExecutedAction
import com.controlxia.windows.config.forHistory
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryActionsTest {
    @Test fun `history keeps only the first line of a long result`() {
        val long = "Hecho: clic en (3,4).\n" + "1 botón «Pagar»\n".repeat(500)
        val line = ExecutedAction("computer", JsonObject(emptyMap()), long, ActionStatus.DONE).forHistory()
        assertEquals("computer: Hecho: clic en (3,4). (DONE)", line)
        val huge = ExecutedAction("read_web_page", JsonObject(emptyMap()), "x".repeat(6_000), ActionStatus.DONE).forHistory()
        assertTrue(huge.length < 220)
    }
}
