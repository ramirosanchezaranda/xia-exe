package com.controlxia.windows.learn

import com.controlxia.brain.agent.ActionStatus
import com.controlxia.brain.agent.ExecutedAction
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.normalizeText
import com.controlxia.brain.tools.schema
import com.controlxia.brain.tools.str
import com.controlxia.windows.actions.StepsTool
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.io.File

/** Una serie de pasos guardada con nombre, que se repite sin llamar al modelo (como los programas de OpenAdapt). */
@Serializable
data class Routine(val name: String, val steps: List<JsonObject>, val created: Long = 0)

/** Los pasos que se pueden repetir y cuántas acciones en pantalla quedaron afuera. */
data class Replay(val steps: List<JsonObject>, val skipped: Int)

object Routines {

    const val MAX_STEPS = 40
    /** Pausa entre pasos al repetir: sin modelo que mire, el programa necesita un momento para responder. */
    const val PAUSE_MS = 400L

    private val PLAIN = setOf("open_app", "switch_to_window", "window_action", "app_command", "press_keys", "type_text")
    private val BY_LABEL = setOf("screen_tap", "screen_type")
    private val COMPUTER_KEEP = setOf("key", "type", "scroll", "wait")
    /** Herramientas que actúan en pantalla: si una no se puede repetir, se avisa. */
    private val ACTING = BY_LABEL + setOf("computer", StepsTool.NAME)
    private val LABEL = Regex("«(.+?)»")

    /**
     * Las acciones hechas que se pueden repetir en otra ocasión, en el formato de los pasos de `do_steps`.
     * Lo que depende de números o coordenadas de una pantalla vieja se descarta; un toque por número se guarda
     * por el nombre del botón si el resultado lo dijo («Toqué «Guardar»»).
     */
    fun replayable(actions: List<ExecutedAction>): Replay {
        val steps = mutableListOf<JsonObject>()
        var skipped = 0
        for (a in actions) {
            if (a.status != ActionStatus.DONE) continue
            if (a.tool == StepsTool.NAME) {
                for (inner in (a.arguments["steps"] as? JsonArray).orEmpty()) {
                    val step = inner as? JsonObject ?: continue
                    val kept = step(step.str("tool"), step - "tool", result = "")
                    if (kept != null) steps += kept else skipped++
                }
                continue
            }
            val kept = step(a.tool, a.arguments, a.result)
            if (kept != null) steps += kept else if (a.tool in ACTING) skipped++
        }
        return Replay(steps.take(MAX_STEPS), skipped + (steps.size - MAX_STEPS).coerceAtLeast(0))
    }

    /** El paso para repetir [tool] con [args], o null si no se puede repetir. */
    private fun step(tool: String, args: JsonObject, result: String): JsonObject? = when (tool) {
        StepsTool.WAIT -> withTool(tool, args)
        in PLAIN -> withTool(tool, args)
        in BY_LABEL -> {
            val label = args.str("label").ifBlank { LABEL.find(result.lineSequence().firstOrNull().orEmpty())?.groupValues?.get(1).orEmpty() }
            if (label.isBlank()) null else withTool(tool, args - "number" + ("label" to JsonPrimitive(label)))
        }
        "computer" -> if (args.str("action") in COMPUTER_KEEP) withTool(tool, args - setOf("element", "x", "y", "end_x", "end_y", "path")) else null
        else -> null
    }

    private fun withTool(tool: String, args: JsonObject) = buildJsonObject {
        put("tool", JsonPrimitive(tool))
        for ((k, v) in args) if (k != "tool") put(k, v)
    }

    private operator fun JsonObject.minus(key: String) = JsonObject(filterKeys { it != key })
    private operator fun JsonObject.minus(keys: Set<String>) = JsonObject(filterKeys { it !in keys })
    private operator fun JsonObject.plus(pair: Pair<String, JsonPrimitive>) = JsonObject(toMap() + pair)

    /** Una línea por paso, para contarle al usuario qué se guardó. */
    fun describe(step: JsonObject): String {
        val detail = listOf("label", "app_name", "name", "keys", "action", "text").firstNotNullOfOrNull { step.str(it).ifBlank { null } }
        return if (detail == null) step.str("tool") else "${step.str("tool")} ${detail.take(30)}"
    }
}

/** Una rutina por archivo JSON en [dir]; los nombres se comparan sin tildes ni mayúsculas. */
class RoutineStore(private val dir: File, private val clock: () -> Long = System::currentTimeMillis) {

    private val json = Json { ignoreUnknownKeys = true }

    /** El nombre del archivo: solo letras, números y guiones, así nunca sale de [dir]. */
    internal fun fileFor(name: String): File {
        val safe = normalizeText(name).replace(Regex("[^a-z0-9ñ]+"), "-").trim('-').take(60).ifEmpty { "rutina" }
        return File(dir, "$safe.json")
    }

    @Synchronized
    fun save(name: String, steps: List<JsonObject>): Routine {
        val routine = Routine(name.trim(), steps, clock())
        dir.mkdirs()
        fileFor(name).writeText(json.encodeToString(Routine.serializer(), routine))
        return routine
    }

    @Synchronized
    fun find(name: String): Routine? {
        fileFor(name).takeIf { it.isFile }?.let { f -> read(f)?.let { return it } }
        // Por si lo dijo con otras palabras: «la del informe» → «informe semanal».
        val wanted = ExperienceStore.keywords(name)
        if (wanted.isEmpty()) return null
        return list().firstOrNull { r -> ExperienceStore.keywords(r.name).let { it.isNotEmpty() && (it.containsAll(wanted) || wanted.containsAll(it)) } }
    }

    @Synchronized
    fun list(): List<Routine> =
        dir.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty().mapNotNull(::read).sortedBy { normalizeText(it.name) }

    @Synchronized
    fun delete(name: String): Boolean {
        val routine = find(name) ?: return false
        return fileFor(routine.name).delete()
    }

    private fun read(f: File): Routine? = runCatching { json.decodeFromString(Routine.serializer(), f.readText()) }.getOrNull()
}

/**
 * `save_routine`, `run_routine`, `list_routines` y `delete_routine`. [lastActions] son las acciones del pedido
 * anterior (lo que el usuario quiere guardar); [run] repite los pasos por la puerta de permisos.
 */
fun routineTools(
    store: RoutineStore,
    lastActions: () -> List<ExecutedAction>,
    run: suspend (Routine) -> ToolResult,
): List<Tool> = listOf(
    com.controlxia.brain.tools.tool(
        "save_routine",
        "Guarda como rutina con nombre lo que hiciste en el pedido anterior, para repetirlo después sin pensar (\"guardá esto como rutina X\").",
        ActionCategory.INFO,
        schema { string("name", "Nombre de la rutina", required = true) },
        progress = { "Guardando la rutina…" },
    ) { args ->
        val name = args.str("name").trim()
        if (name.isEmpty()) return@tool ToolResult("Indicá el nombre de la rutina (name).", isError = true)
        val replay = Routines.replayable(lastActions())
        if (replay.steps.isEmpty()) {
            return@tool ToolResult("No hay pasos para guardar: el pedido anterior no hizo acciones que se puedan repetir.", isError = true)
        }
        store.save(name, replay.steps)
        val warning = if (replay.skipped > 0) " Dejé afuera ${replay.skipped} paso(s) que dependían de una posición en pantalla; " +
            "si hacen falta, conviene hacer la tarea con botones por nombre y volver a guardarla." else ""
        ToolResult("Guardé la rutina «$name» con ${replay.steps.size} paso(s): ${replay.steps.joinToString("; ") { Routines.describe(it) }}.$warning")
    },
    com.controlxia.brain.tools.tool(
        "run_routine",
        "Repite una rutina guardada, paso por paso.",
        ActionCategory.SCREEN_CONTROL,
        schema { string("name", "Nombre de la rutina", required = true) },
        confirm = { "¿Hago la rutina «${it.str("name")}»?" },
        progress = { "Haciendo la rutina…" },
    ) { args ->
        val routine = store.find(args.str("name"))
            ?: return@tool ToolResult("No tengo ninguna rutina «${args.str("name")}». ${listing(store)}", isError = true)
        run(routine)
    },
    com.controlxia.brain.tools.tool(
        "list_routines",
        "Dice qué rutinas hay guardadas.",
        ActionCategory.INFO,
        progress = { "Mirando las rutinas…" },
    ) { ToolResult(listing(store)) },
    com.controlxia.brain.tools.tool(
        "delete_routine",
        "Borra una rutina guardada.",
        ActionCategory.INFO,
        schema { string("name", "Nombre de la rutina", required = true) },
        progress = { "Borrando la rutina…" },
    ) { args ->
        if (store.delete(args.str("name"))) ToolResult("Borré la rutina «${args.str("name")}».")
        else ToolResult("No tengo ninguna rutina «${args.str("name")}».", isError = true)
    },
)

fun listing(store: RoutineStore): String {
    val all = store.list()
    return if (all.isEmpty()) "No hay rutinas guardadas." else "Rutinas: ${all.joinToString(", ") { "«${it.name}» (${it.steps.size} pasos)" }}."
}
