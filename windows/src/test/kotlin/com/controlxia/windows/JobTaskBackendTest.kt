package com.controlxia.windows

import com.controlxia.windows.live.JobTaskBackend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JobTaskBackendTest {

    @Test fun `runs one task at a time and reports the summary`() = runTest {
        val gate = CompletableDeferred<String>()
        val progress = mutableListOf<String>()
        val done = mutableListOf<String>()
        val backend = JobTaskBackend(backgroundScope, { goal, onProgress -> onProgress("Trabajando en $goal"); gate.await() }, { false })

        assertTrue(backend.start("reloj", { progress += it }, { done += it }))
        runCurrent()
        assertTrue(backend.running)
        assertFalse(backend.start("otra", {}, {}))        // ya hay una
        assertEquals(listOf("Trabajando en reloj"), progress)

        gate.complete("Listo, dibujé el reloj.")
        runCurrent()
        assertEquals(listOf("Listo, dibujé el reloj."), done)
        assertFalse(backend.running)
        assertTrue(backend.start("otra", {}, {}))         // y después se puede otra
    }

    @Test fun `stopping cancels without reporting`() = runTest {
        val done = mutableListOf<String>()
        val backend = JobTaskBackend(backgroundScope, { _, _ -> CompletableDeferred<String>().await() }, { false })
        backend.start("reloj", {}, { done += it }); runCurrent()
        assertTrue(backend.running)
        backend.stop(); runCurrent()
        assertFalse(backend.running)
        assertTrue(done.isEmpty())
    }

    @Test fun `a crash becomes a spoken summary`() = runTest {
        val done = mutableListOf<String>()
        val backend = JobTaskBackend(backgroundScope, { _, _ -> error("sin red") }, { false })
        backend.start("reloj", {}, { done += it }); runCurrent()
        assertEquals(listOf("No pude terminarla: sin red"), done)
    }

    @Test fun `steer only reaches a running task`() = runTest {
        val steers = mutableListOf<String>()
        val gate = CompletableDeferred<String>()
        val backend = JobTaskBackend(backgroundScope, { _, _ -> gate.await() }, { steers += it; true })
        assertFalse(backend.steer("hola"))
        backend.start("reloj", {}, {}); runCurrent()
        assertTrue(backend.steer("más rápido"))
        assertEquals(listOf("más rápido"), steers)
    }
}
