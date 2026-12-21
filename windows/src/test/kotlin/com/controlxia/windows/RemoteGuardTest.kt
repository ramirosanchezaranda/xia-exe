package com.controlxia.windows

import com.controlxia.brain.tools.ActionCategory
import com.controlxia.windows.assistant.remoteRefusal
import com.controlxia.windows.input.UI_CATEGORIES
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteGuardTest {
    @Test fun `the phone cannot look at the screen or drive the mouse`() {
        assertNotNull(remoteRefusal(ActionCategory.SCREEN_READ))
        assertNotNull(remoteRefusal(ActionCategory.INPUT_CONTROL))
        assertNull(remoteRefusal(ActionCategory.TIMERS))
        assertNull(remoteRefusal(ActionCategory.INFO))
    }

    @Test fun `sensitive taps also wait for the user`() {
        assertTrue(ActionCategory.SENSITIVE in UI_CATEGORIES)
    }
}
