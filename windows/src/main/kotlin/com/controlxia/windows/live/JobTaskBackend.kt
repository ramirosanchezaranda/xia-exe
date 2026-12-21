package com.controlxia.windows.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Una [TaskBackend] que corre [run] (normalmente el agente de pantalla del modo normal) en su propio job, de a
 * una tarea por vez. Si la cortan no avisa nada: ya lo sabe quien la cortó.
 */
class JobTaskBackend(
    private val scope: CoroutineScope,
    /** Hace la tarea y devuelve lo que hay que contarle al usuario. */
    private val run: suspend (goal: String, onProgress: (String) -> Unit) -> String,
    private val steerRunning: (String) -> Boolean,
    /** Después de cortar una tarea (ej. para soltar el mouse o una tecla que haya dejado apretada). */
    private val onStopped: () -> Unit = {},
) : TaskBackend {

    private var job: Job? = null

    override val running: Boolean get() = synchronized(this) { job?.isActive == true }

    override fun start(goal: String, onProgress: (String) -> Unit, onDone: (String) -> Unit): Boolean = synchronized(this) {
        if (job?.isActive == true) return false
        lateinit var mine: Job
        mine = scope.launch(start = CoroutineStart.LAZY) {
            val summary = try {
                run(goal, onProgress).ifBlank { "Listo." }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "No pude terminarla: ${e.message}"
            }
            // Ya no está en marcha para quien pregunte desde el aviso (el modelo puede pedir otra enseguida).
            synchronized(this@JobTaskBackend) { if (job === mine) job = null }
            onDone(summary)
        }
        job = mine
        mine.start()
        true
    }

    override fun steer(text: String): Boolean = running && steerRunning(text)

    override fun stop() {
        val current = synchronized(this) { job.also { job = null } }
        current?.cancel()
        if (current != null) runCatching(onStopped)
    }
}
