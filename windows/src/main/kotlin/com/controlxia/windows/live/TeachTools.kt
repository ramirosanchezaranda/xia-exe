package com.controlxia.windows.live

import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.int
import com.controlxia.brain.tools.schema
import com.controlxia.brain.tools.str
import com.controlxia.brain.tools.tool
import com.controlxia.windows.actions.SceneDiff
import com.controlxia.windows.actions.ScreenSnapshot
import com.controlxia.windows.input.UserActivity
import kotlinx.coroutines.delay

private const val POLL_MS = 100L
private const val QUIET_MS = 1_500L
private const val DEFAULT_SECONDS = 60
private const val MIN_SECONDS = 5
private const val MAX_SECONDS = 120

/**
 * Modo enseñar: el agente marca el control y espera a que el usuario lo haga él. Vuelve cuando el usuario tocó
 * algo después de la llamada y se quedó quieto [QUIET_MS], contando qué cambió en pantalla; o al vencer el tiempo.
 * Necesita los hooks de mouse y teclado activos (lo están durante un pedido y en el modo en vivo).
 */
fun waitForUserTool(
    activity: UserActivity,
    snapshot: suspend () -> ScreenSnapshot?,
    clock: () -> Long,
): Tool = tool(
    "wait_for_user",
    "Espera a que el usuario haga él una acción (al enseñarle: marcá el control con overlay_mark, explicalo en una frase y llamá " +
        "esta herramienta). Vuelve cuando el usuario actuó y se quedó quieto, contando qué cambió en la pantalla, o al vencer el tiempo.",
    ActionCategory.INFO,
    schema {
        string("what", "Qué tiene que hacer el usuario", required = true)
        integer("seconds", "Cuánto esperar, de $MIN_SECONDS a $MAX_SECONDS segundos (por defecto $DEFAULT_SECONDS)")
    },
    progress = { args -> "Esperando: ${args.str("what").ifBlank { "que lo hagas" }}" },
) { args ->
    val seconds = args.int("seconds", DEFAULT_SECONDS).coerceIn(MIN_SECONDS, MAX_SECONDS)
    val before = snapshot()
    val inputsAtStart = activity.inputCount
    val startedAt = clock()
    while (clock() - startedAt < seconds * 1_000L) {
        if (activity.inputCount > inputsAtStart && clock() - activity.lastInputAt >= QUIET_MS) {
            return@tool ToolResult("El usuario terminó. " + SceneDiff.between(before, snapshot()).trim())
        }
        delay(POLL_MS)
    }
    ToolResult("Pasaron $seconds segundos sin que el usuario hiciera nada.")
}
