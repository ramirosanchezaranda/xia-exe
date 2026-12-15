package com.controlxia.windows.input

import com.controlxia.brain.tools.ActionCategory
import kotlinx.coroutines.delay

/** Las acciones que tocan la interfaz: esperan si el usuario está usando la PC. */
val UI_CATEGORIES = setOf(ActionCategory.SCREEN_CONTROL, ActionCategory.INPUT_CONTROL, ActionCategory.SENSITIVE)

/**
 * Prioridad del usuario: registra cuándo fue la última vez que movió el mouse
 * o tocó una tecla (los eventos que inyecta el propio agente no cuentan) para
 * que el agente no le pelee el mouse.
 */
class UserActivity(
    private val clock: () -> Long,
    /** Cuánto tiene que estar quieto el usuario para que el agente siga. */
    @Volatile var resumeAfterMs: Long = 2_000,
) {
    @Volatile private var seen = false

    /** Hora (según [clock]) de la última actividad; 0 si nunca hubo. */
    @Volatile var lastInputAt: Long = 0
        private set

    /** Cuántas veces hubo actividad; sirve para saber si pasó algo desde un momento dado. */
    @Volatile var inputCount: Long = 0
        private set

    fun onUserInput() {
        lastInputAt = clock()
        seen = true
        inputCount++
    }

    /** Olvida la actividad anterior (ej. el usuario acaba de contestar una confirmación). */
    fun reset() {
        seen = false
        lastInputAt = 0
    }

    fun isActive(): Boolean = seen && clock() - lastInputAt < resumeAfterMs

    /** Espera a que el usuario se quede quieto. `false` si sigue usando la PC después de [maxWaitMs]. */
    suspend fun awaitIdle(maxWaitMs: Long = 60_000): Boolean {
        val start = clock()
        while (isActive()) {
            if (clock() - start >= maxWaitMs) return false
            delay(POLL_MS)
        }
        return true
    }

    private companion object {
        const val POLL_MS = 100L
    }
}

/** Detecta Esc dos veces seguidas en menos de [windowMs]. */
class DoubleEscDetector(private val clock: () -> Long, private val windowMs: Long = 1_000) {
    private var last = -1L

    /** `true` en el segundo Esc dentro de la ventana; después se reinicia. */
    @Synchronized
    fun onEsc(): Boolean {
        val now = clock()
        if (last >= 0 && now - last < windowMs) {
            last = -1
            return true
        }
        last = now
        return false
    }
}

/**
 * Deja pasar solo el primer «apretar» de una tecla que se mantiene: Windows manda un evento por cada
 * repetición automática, y un Esc mantenido apretado no tiene que contar como Esc Esc.
 */
class FreshPress {
    private var held = false

    @Synchronized
    fun down(): Boolean {
        if (held) return false
        held = true
        return true
    }

    @Synchronized
    fun up() { held = false }
}
