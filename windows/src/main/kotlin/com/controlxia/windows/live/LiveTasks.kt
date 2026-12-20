package com.controlxia.windows.live

import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.schema
import com.controlxia.brain.tools.str
import com.controlxia.brain.tools.tool

/**
 * Quien hace las tareas largas del modo en vivo (muchos pasos mirando la pantalla) mientras el modelo de voz
 * sigue conversando. Solo hay una tarea a la vez.
 */
interface TaskBackend {
    val running: Boolean

    /** Arranca la tarea y vuelve enseguida. False si ya hay una en curso. */
    fun start(goal: String, onProgress: (String) -> Unit, onDone: (String) -> Unit): Boolean

    /** Le suma una corrección o un pedido a la tarea en curso. False si no hay ninguna. */
    fun steer(text: String): Boolean

    fun stop()
}

const val TASK_BUSY_MESSAGE = "Hay una tarea en curso; para cambiarla usá steer_task o stop_task."

/** `do_task`, `steer_task`, `stop_task` y `task_status`. Ninguna toca la pantalla por sí misma: son INFO. */
fun liveTaskTools(tasks: TaskBackend, onProgress: (String) -> Unit, onDone: (String) -> Unit): List<Tool> = listOf(
    tool(
        "do_task",
        "Hace en segundo plano un pedido de varios pasos que requiere mirar y manejar la pantalla (dibujar algo, completar un " +
            "formulario, armar un documento). Vuelve enseguida: seguí conversando con el usuario y contale qué va haciendo; " +
            "la aplicación te avisa cuando termina.",
        ActionCategory.INFO,
        schema { string("goal", "Qué hay que lograr, con todos los detalles que dijo el usuario", required = true) },
        progress = { "Empezando…" },
    ) { args ->
        val goal = args.str("goal").trim()
        when {
            goal.isEmpty() -> ToolResult("Indicá qué hay que hacer (goal).", isError = true)
            tasks.start(goal, onProgress, onDone) -> ToolResult(
                "La tarea EMPEZÓ y sigue en segundo plano; TODAVÍA NO terminó: $goal. Decile al usuario solo que " +
                    "empezaste y que le avisás. No digas que ya está hecha: cuando termine te llega un aviso con el resultado.",
            )
            else -> ToolResult("Ya hay una tarea en curso: usá steer_task o stop_task.", isError = true)
        }
    },
    tool(
        "steer_task",
        "Le pasa una corrección o algo para agregar a la tarea que está en curso (lo que el usuario dijo mientras tanto).",
        ActionCategory.INFO,
        schema { string("text", "Lo que dijo el usuario, tal cual", required = true) },
        progress = { "Pasándole el cambio…" },
    ) { args ->
        val text = args.str("text").trim()
        when {
            text.isEmpty() -> ToolResult("Indicá qué agregar (text).", isError = true)
            tasks.steer(text) -> ToolResult("Entendido: se lo pasé a la tarea.")
            else -> ToolResult("No hay una tarea en curso.", isError = true)
        }
    },
    tool(
        "stop_task",
        "Corta la tarea en curso. Usala cuando el usuario diga que pares, basta o cancelá.",
        ActionCategory.INFO,
        progress = { "Parando…" },
    ) {
        if (tasks.running) {
            tasks.stop()
            ToolResult("Listo, paré la tarea.")
        } else {
            ToolResult("No había una tarea en curso.")
        }
    },
    tool(
        "task_status",
        "Dice si hay una tarea en curso.",
        ActionCategory.INFO,
        progress = { "Mirando la tarea…" },
    ) {
        ToolResult(if (tasks.running) "Hay una tarea en curso." else "No hay ninguna tarea en curso.")
    },
)
