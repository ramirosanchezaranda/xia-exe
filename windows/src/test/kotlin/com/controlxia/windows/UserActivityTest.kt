package com.controlxia.windows

import com.controlxia.windows.input.DoubleEscDetector
import com.controlxia.windows.input.FreshPress
import com.controlxia.windows.input.UserActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserActivityTest {
    @Test fun `active right after input and idle after resume delay`() {
        var now = 1_000L
        val a = UserActivity({ now }, resumeAfterMs = 2_000)
        assertFalse(a.isActive()); a.onUserInput(); assertTrue(a.isActive())
        now += 2_001; assertFalse(a.isActive())
    }
    @Test fun `awaitIdle waits until the user stops`() = runTest {
        val a = UserActivity({ testScheduler.currentTime }, resumeAfterMs = 2_000)
        a.onUserInput()   // en el instante 0 del reloj virtual
        assertTrue(a.awaitIdle()); assertTrue(testScheduler.currentTime >= 2_000)
    }
    @Test fun `awaitIdle gives up after maxWait`() = runTest {
        val a = UserActivity({ testScheduler.currentTime }, resumeAfterMs = 2_000)
        val keepBusy = launch { while (true) { a.onUserInput(); delay(500) } }
        runCurrent()   // `launch` no arranca hasta que suspende la principal
        assertFalse(a.awaitIdle(maxWaitMs = 5_000)); keepBusy.cancel()
    }
    @Test fun `reset forgets earlier input and the counter keeps counting`() {
        val a = UserActivity({ 10L })
        a.onUserInput(); a.onUserInput(); assertEquals(2, a.inputCount)
        a.reset(); assertFalse(a.isActive()); assertEquals(0L, a.lastInputAt)
    }
    @Test fun `double esc within one second`() {
        var now = 0L
        val d = DoubleEscDetector({ now })
        assertFalse(d.onEsc()); now = 900; assertTrue(d.onEsc())
        now = 1_000; assertFalse(d.onEsc()); now = 2_500; assertFalse(d.onEsc())
    }

    @Test fun `a held key counts once until it is released`() {
        val key = FreshPress()
        assertTrue(key.down()); assertFalse(key.down()); assertFalse(key.down())
        key.up()
        assertTrue(key.down())
    }
}
