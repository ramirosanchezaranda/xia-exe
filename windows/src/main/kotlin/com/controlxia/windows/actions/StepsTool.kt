package com.controlxia.windows.actions

import com.controlxia.brain.agent.ToolGate
import com.controlxia.brain.llm.ToolCall
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.intOrNull
import com.controlxia.brain.tools.schema
import com.controlxia.brain.tools.str
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Varias acciones seguidas en una sola llamada del modelo (una ida y vuelta en
 * vez de una por acción). Cada paso pasa por la puerta de permisos; se corta
 * en el primero que falla y al final cuenta qué cambió en pantalla.
 */
class StepsTool(
    private val byName: (String) -> Tool?,
    private val gate: () -> ToolGate,
    private val snapshot: suspend () -> ScreenSnapshot?,
    /** La ventana en primer plano («proceso — título»); null si no se sabe. Sirve para validar cada paso. */
    private val foreground: suspend () -> String? = { null },
) : Tool {

    override val spec = ToolSpec(
        NAME,
        "Hace varias acciones seguidas en el mismo programa en una sola llamada (hasta $MAX_STEPS), sin mirar entre una y otra. " +
            "Cada paso lleva tool y los campos de esa herramienta; tool=wait espera ms milisegundos. Se corta si un paso falla. " +
            "Usala cuando ya sabés qué botones o teclas vienen; si necesitás ver el resultado de cada paso, llamá a las herramientas de a una.",
        schema {
            objectArray("steps", "Los pasos, en orden", required = true) {
                string("tool", "Herramienta del paso", required = true, enum = STEP_TOOLS.sorted() + WAIT)
                integer("number", "screen_tap/screen_type: número del elemento")
                string("label", "screen_tap/screen_type: nombre del elemento")
                string("text", "screen_type, type_text y computer: texto a escribir")
                boolean("submit", "screen_type: apretar Enter después")
                string("keys", "press_keys y computer(key): teclas, ej. ctrl+s")
                string("action", "app_command, window_action o la acción de computer (click, drag, scroll…)")
                string("name", "switch_to_window y window_action: programa o título")
                string("app_name", "open_app: programa")
                integer("ms", "wait: milisegundos (hasta $MAX_WAIT_MS)")
                integer("element", "computer: número de marca")
                integer("x", "computer: X"); integer("y", "computer: Y")
                integer("end_x", "computer: X final"); integer("end_y", "computer: Y final")
                string("path", "computer(drag): puntos 'x1,y1 x2,y2 …'")
                string("direction", "computer(scroll): up, down, left, right")
                integer("amount", "computer(scroll): pasos de la rueda")
                boolean("press_enter", "computer(type): Enter al final")
                number("seconds", "computer(wait): segundos")
            }
        },
    )
    override val category = ActionCategory.SCREEN_CONTROL
    override fun progressText(args: JsonObject) = "Haciendo varias acciones…"
    override fun confirmationQuestion(args: JsonObject) = "¿Hago esta serie de acciones en el programa?"

    override suspend fun run(args: JsonObject): ToolResult {
        val steps = (args["steps"] as? JsonArray)?.map { it as? JsonObject }
            ?: return error("Falta steps: una lista de pasos.")
        if (steps.isEmpty()) return error("steps está vacío.")
        if (steps.size > MAX_STEPS) return error("Son demasiados pasos (${steps.size}); el máximo es $MAX_STEPS. Dividilos en dos llamadas.")
        return runSteps(steps)
    }

    /**
     * Corre [steps] (cada uno con `tool` y sus campos) con las mismas reglas que una tanda. Las rutinas guardadas
     * lo usan con [pauseMs] entre pasos, porque al repetirse no hay modelo que espere a que el programa responda.
     */
    suspend fun runSteps(steps: List<JsonObject?>, pauseMs: Long = 0): ToolResult {
        // Se valida todo antes de tocar nada: una tanda a medias es peor que ninguna.
        for ((i, step) in steps.withIndex()) {
            val name = step?.str("tool").orEmpty()
            when {
                step == null -> return error("Paso ${i + 1}: tiene que ser un objeto con tool.")
                name == WAIT -> Unit
                name !in STEP_TOOLS -> return error("Paso ${i + 1}: «$name» no se puede usar dentro de do_steps. Usá: ${STEP_TOOLS.sorted().joinToString()}, wait.")
                name == "computer" && step.str("action") in LOOKING -> return error("Paso ${i + 1}: no tiene sentido mirar en el medio de una tanda; mirá después.")
            }
        }

        val before = runCatching { snapshot() }.getOrNull()
        val done = mutableListOf<String>()
        // La ventana con la que cuentan los números de elementos; la cambian a propósito los pasos que cambian de ventana.
        var expected = runCatching { foreground() }.getOrNull()
        for ((i, step) in steps.withIndex()) {
            step!!
            val name = step.str("tool")
            // Como la validación de UFO²: un número de elemento solo vale en la ventana donde se vio.
            if (expected != null && usesNumber(step)) {
                val now = runCatching { foreground() }.getOrNull()
                if (now != null && now != expected) {
                    val hecho = if (done.isEmpty()) "" else " Hice: ${done.joinToString("; ")}."
                    return error("La ventana cambió a «$now» antes del paso ${i + 1}, así que sus números ya no valen.$hecho " +
                        "No hice los pasos siguientes: mirá la pantalla y seguí.")
                }
            }
            if (name == WAIT) {
                delay((step.intOrNull("ms") ?: DEFAULT_WAIT_MS).coerceIn(0, MAX_WAIT_MS).toLong())
                done += "${i + 1}) esperé"
                continue
            }
            val outcome = gate().run(byName(name), ToolCall("step-${i + 1}", name, stepArguments(step)), countRepeats = false)
            if (outcome.result.isError) {
                val hecho = if (done.isEmpty()) "" else " Antes hice: ${done.joinToString("; ")}."
                return error("Paso ${i + 1} (${label(step)}) falló: ${outcome.result.text}.$hecho No hice los pasos siguientes.")
            }
            done += "${i + 1}) ${label(step)}"
            if (pauseMs > 0 && i < steps.lastIndex) delay(pauseMs)
            if (name in CHANGES_WINDOW) expected = runCatching { foreground() }.getOrNull()
        }
        val after = runCatching { snapshot() }.getOrNull()
        return ToolResult("Hecho: ${done.joinToString("; ")}. ${SceneDiff.between(before, after)}".trim())
    }

    private fun usesNumber(step: JsonObject): Boolean =
        (step.str("tool") in setOf("screen_tap", "screen_type") && step.intOrNull("number") != null && step.str("label").isBlank()) ||
            (step.str("tool") == "computer" && step.intOrNull("element") != null)

    /** Los campos presentes del paso, menos `tool`. */
    private fun stepArguments(step: JsonObject): JsonObject = buildJsonObject {
        for ((k, v) in step) if (k != "tool" && v !is JsonNull && !(v is JsonPrimitive && v.isString && v.content.isEmpty())) put(k, v)
    }

    private fun label(step: JsonObject): String {
        val name = step.str("tool")
        val detail = listOf("action", "keys", "label", "app_name", "name", "text").firstNotNullOfOrNull { step.str(it).ifBlank { null } }
            ?: step.intOrNull("number")?.toString() ?: step.intOrNull("element")?.toString()
        return if (detail == null) name else "$name ${detail.take(24)}"
    }

    private fun error(text: String) = ToolResult(text, isError = true)

    companion object {
        const val NAME = "do_steps"
        const val WAIT = "wait"
        const val MAX_STEPS = 12
        const val MAX_WAIT_MS = 3000
        private const val DEFAULT_WAIT_MS = 500
        private val LOOKING = setOf("screenshot", "zoom")
        private val CHANGES_WINDOW = setOf("open_app", "switch_to_window", "window_action")
        val STEP_TOOLS = setOf(
            "screen_tap", "screen_type", "app_command", "press_keys", "type_text", "computer",
            "switch_to_window", "open_app", "window_action",
        )
    }
}
