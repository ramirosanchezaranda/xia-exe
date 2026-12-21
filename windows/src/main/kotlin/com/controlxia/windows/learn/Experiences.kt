package com.controlxia.windows.learn

import com.controlxia.brain.agent.ActionStatus
import com.controlxia.brain.agent.ExecutedAction
import com.controlxia.brain.tools.normalizeText
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Cómo se resolvió una tarea: el pedido y los pasos (en pocas palabras), para la próxima vez (como Agent S). */
@Serializable
data class Experience(val goal: String, val steps: List<String>, val time: Long = 0)

/**
 * Las últimas [max] tareas que salieron bien, en un JSON. Al empezar una tarea parecida se le muestran al agente
 * («así lo hiciste antes») para que no tenga que volver a descubrir el camino. No guarda capturas ni resultados.
 */
class ExperienceStore(private val file: File, private val max: Int = 200, private val clock: () -> Long = System::currentTimeMillis) {

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Experience.serializer())

    @Synchronized
    fun all(): List<Experience> = runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    @Synchronized
    fun record(goal: String, steps: List<String>) {
        if (goal.isBlank() || steps.isEmpty()) return
        // La misma tarea dicha igual reemplaza a la anterior: queda el camino más nuevo.
        val key = keywords(goal)
        val kept = all().filterNot { keywords(it.goal) == key }
        val next = (kept + Experience(goal.trim().take(MAX_GOAL), steps.take(MAX_STEPS).map { it.take(MAX_STEP) }, clock())).takeLast(max)
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(serializer, next))
        }
    }

    /** Hasta [k] experiencias con pedidos parecidos a [goal], de la más parecida a la menos. */
    @Synchronized
    fun similar(goal: String, k: Int = 2): List<Experience> {
        val wanted = keywords(goal)
        if (wanted.isEmpty()) return emptyList()
        return all().map { it to jaccard(wanted, keywords(it.goal)) }
            .filter { it.second >= MIN_SIMILARITY }
            .sortedWith(compareByDescending<Pair<Experience, Double>> { it.second }.thenByDescending { it.first.time })
            .take(k).map { it.first }
    }

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }

    companion object {
        const val MIN_SIMILARITY = 0.34
        private const val MAX_GOAL = 200
        private const val MAX_STEPS = 15
        private const val MAX_STEP = 80
        private val STOPWORDS = setOf(
            "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "al", "a", "en", "y", "o", "que", "con",
            "por", "para", "mi", "mis", "me", "te", "se", "lo", "le", "les", "su", "sus", "este", "esta", "eso", "esto",
            "favor", "porfa", "che", "dale", "quiero", "necesito", "podes", "podrias", "hace", "haceme",
        )

        fun keywords(text: String): Set<String> =
            normalizeText(text).split(' ').filter { it.length > 1 && it !in STOPWORDS }.toSet()

        private fun jaccard(a: Set<String>, b: Set<String>): Double =
            if (a.isEmpty() || b.isEmpty()) 0.0 else a.intersect(b).size.toDouble() / a.union(b).size

        /** Herramientas que no son pasos de la tarea (mirar, cargar herramientas). */
        private val NOT_STEPS = setOf("load_tools", "screen_read", "app_notes_read", "list_windows")
        /** Herramientas que actúan en la pantalla: sin al menos [MIN_UI_ACTIONS] no vale la pena anotar. */
        private val UI_TOOLS = setOf("screen_tap", "screen_type", "computer", "do_steps", "app_command", "press_keys", "type_text", "window_action", "switch_to_window", "open_app")
        const val MIN_UI_ACTIONS = 2

        /**
         * Los pasos para anotar de un pedido, o null si no vale la pena: falló algo, el usuario dijo que no, o casi no
         * hubo acciones en pantalla. Cada paso es «herramienta detalle» (no el resultado: puede tener datos privados).
         */
        fun stepsWorthKeeping(actions: List<ExecutedAction>): List<String>? {
            if (actions.any { it.status != ActionStatus.DONE && it.tool != "load_tools" }) return null
            val useful = actions.filter { it.tool !in NOT_STEPS && !(it.tool == "computer" && it.arguments["action"].toString().trim('"') in setOf("screenshot", "zoom")) }
            if (useful.count { it.tool in UI_TOOLS } < MIN_UI_ACTIONS) return null
            return useful.map { a ->
                val detail = listOf("label", "app_name", "name", "keys", "action", "intent")
                    .firstNotNullOfOrNull { k -> a.arguments[k]?.toString()?.trim('"')?.ifBlank { null } }
                if (detail == null) a.tool else "${a.tool} $detail"
            }
        }

        /** El texto que se suma al objetivo de una tarea nueva. */
        fun hint(found: List<Experience>): String =
            if (found.isEmpty()) "" else "\n\nAsí lo hiciste antes en tareas parecidas (usalo de guía, la pantalla puede haber cambiado):\n" +
                found.joinToString("\n") { "- «${it.goal}»: ${it.steps.joinToString(" → ")}" }
    }
}
