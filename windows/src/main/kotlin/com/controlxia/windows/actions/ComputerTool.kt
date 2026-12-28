package com.controlxia.windows.actions

import com.controlxia.brain.llm.ImageData
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.DynamicCategory
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.bool
import com.controlxia.brain.tools.intOrNull
import com.controlxia.brain.tools.schema
import com.controlxia.brain.tools.str
import com.controlxia.brain.tools.strOrNull
import com.controlxia.windows.screen.CoordinateMode
import com.controlxia.windows.screen.ScreenShooter
import com.controlxia.windows.screen.Shot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.awt.Point
import java.awt.event.KeyEvent
import java.util.Base64

/**
 * Las "manos" del agente, como el computer use de Gemini y Anthropic: mirar
 * la pantalla y usar mouse y teclado como una persona (clics de todo tipo,
 * arrastrar y dibujar, rueda, teclas, escribir).
 *
 * Las coordenadas son las de la última imagen que vio el modelo ([mode]):
 * 0–999 con Gemini o píxeles de la captura con el resto. Fuera del modo en
 * vivo, cada acción devuelve una captura nueva con las marcas numeradas.
 */
class ComputerTool(
    private val shooter: ScreenShooter,
    private val input: InputDriver,
    private val animator: CursorAnimator,
    private val mode: () -> CoordinateMode,
    private val live: Boolean = false,
    private val withMarks: () -> Boolean = { true },
    /** Punto físico donde está por tocar (para el "pulso" de la pizarra). */
    private val onAct: (physX: Int, physY: Int) -> Unit = { _, _ -> },
    private val settleMs: Long = 400,
    /**
     * Solo en vivo: un clic por coordenadas tiene que caer cerca de un botón o campo conocido (como freefall). Evita
     * que una coordenada mal leída del video toque cualquier cosa. Donde no hay elementos (juegos, lienzos) no aplica.
     */
    private val strictTargets: () -> Boolean = { false },
) : Tool, DynamicCategory {

    private val actions = if (live) ALL_ACTIONS - setOf("screenshot", "zoom") else ALL_ACTIONS

    override val spec: ToolSpec
        get() = ToolSpec(NAME, description(), parameters)

    override val category = ActionCategory.INPUT_CONTROL

    private val parameters = schema {
        string("action", "Qué hacer", required = true, enum = actions)
        integer("x", "Coordenada X (en la última imagen)")
        integer("y", "Coordenada Y (en la última imagen)")
        integer("element", "Número de una marca de la captura; reemplaza a x,y")
        integer("end_x", "X final para drag o zoom")
        integer("end_y", "Y final para drag o zoom")
        string("path", "Para dibujar con drag: puntos 'x1,y1 x2,y2 x3,y3' (hasta $MAX_PATH_POINTS)")
        string("text", "Texto a escribir (type)")
        boolean("press_enter", "Apretar Enter después de escribir")
        string("keys", "Tecla o combinación para key, ej. ctrl+s, enter, up; para key_down/key_up, una sola tecla")
        string("direction", "Dirección del scroll", enum = listOf("up", "down", "left", "right"))
        integer("amount", "Pasos de la rueda, 1 a 30 (por defecto 5)")
        number("seconds", "Segundos de espera para wait, 0.1 a 5 (por defecto 1)")
        string("intent", "En pocas palabras, para qué es esta acción (se le muestra al usuario)")
    }

    private fun description(): String {
        val coords = when (mode()) {
            CoordinateMode.NORMALIZED_1000 -> "x e y van de 0 a 999 sobre la última captura (0,0 arriba a la izquierda)"
            CoordinateMode.PIXELS -> "x e y son píxeles de la última captura (0,0 arriba a la izquierda)"
        }
        val after = if (live) {
            "Ya ves la pantalla en el video: las coordenadas son las de la última imagen."
        } else {
            "Después de cada acción recibís una captura nueva para comprobar el resultado."
        }
        return "Usá la computadora como una persona: clics (también doble, triple, derecho y del medio), arrastrar " +
            "y dibujar con drag y path, scroll, escribir y teclas (atajos, flechas para juegos). $coords. " +
            "Si la captura tiene marcas numeradas, usá element en vez de coordenadas. $after"
    }

    override fun categoryFor(args: JsonObject): ActionCategory = when (args.str("action")) {
        "screenshot", "zoom" -> ActionCategory.SCREEN_READ
        "wait" -> ActionCategory.INFO
        "key" -> if (Shortcuts.isClosing(args.str("keys"))) ActionCategory.CLOSE_APPS else category
        else -> if (targetMark(args)?.let { ScreenControl.isSensitiveLabel(it.name) } == true) ActionCategory.SENSITIVE else category
    }

    override fun confirmationQuestion(args: JsonObject): String = question(categoryFor(args), targetMark(args), args.str("keys"))

    /**
     * Lo mismo que [categoryFor], pero mirando UI Automation en este momento: en el modo en
     * vivo la captura no trae marcas, así que sin esto un clic en «Pagar» no se detectaría.
     */
    override suspend fun categoryNow(args: JsonObject): ActionCategory {
        val sync = categoryFor(args)
        if (sync != category) return sync
        return if (freshTarget(args)?.let { ScreenControl.isSensitiveLabel(it.name) } == true) ActionCategory.SENSITIVE else sync
    }

    override suspend fun confirmationQuestionNow(args: JsonObject): String {
        val cat = categoryNow(args)
        return question(cat, if (cat == ActionCategory.SENSITIVE) targetMark(args) ?: freshTarget(args) else null, args.str("keys"))
    }

    private fun question(cat: ActionCategory, mark: ScreenElement?, keys: String): String = when (cat) {
        ActionCategory.SENSITIVE -> "¿Toco «${mark?.name.orEmpty()}»?"
        ActionCategory.SCREEN_READ -> "¿Miro la pantalla? La captura se envía al LLM."
        ActionCategory.CLOSE_APPS -> "¿Aprieto $keys? Cierra la ventana o la pestaña."
        else -> "¿Te dejo que maneje el mouse y el teclado para esto?"
    }

    /** Lo que hay ahora bajo el punto donde va a apretar el mouse (clics, mouse_down y el inicio de un drag). */
    private suspend fun freshTarget(args: JsonObject): ScreenElement? {
        if (args.str("action") !in PRESSING_ACTIONS) return null
        val pair = args.strOrNull("path")?.trim()?.split(Regex("[\\s;]+"))?.firstOrNull()?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
        val x = pair?.first ?: args.intOrNull("x") ?: return null
        val y = pair?.second ?: args.intOrNull("y") ?: return null
        return shooter.elementAt(x, y)
    }

    /** Scroll, teclas y esperas se repiten a propósito (una lista larga, las flechas de un juego). */
    override fun countsAsRepeat(args: JsonObject): Boolean = args.str("action") !in REPEATABLE_ACTIONS

    override fun progressText(args: JsonObject): String = args.strOrNull("intent")?.let { "$it…" } ?: when (args.str("action")) {
        "screenshot" -> "Mirando la pantalla…"
        "zoom" -> "Mirando de cerca…"
        "drag" -> "Arrastrando…"
        "scroll" -> "Desplazando…"
        "type" -> "Escribiendo…"
        "key", "key_down", "key_up" -> "Apretando teclas…"
        "wait" -> "Esperando…"
        "move" -> "Moviendo el mouse…"
        else -> "Haciendo clic…"
    }

    override suspend fun run(args: JsonObject): ToolResult {
        val action = args.str("action")
        if (action !in actions) {
            return error("No conozco la acción «$action». Usá una de: ${actions.joinToString(", ")}.")
        }
        if (action == "screenshot") return withShot("Captura nueva.")
        if (action == "zoom") return zoom(args)
        if (action == "wait") {
            val seconds = ((args["seconds"] as? JsonPrimitive)?.doubleOrNull ?: 1.0).coerceIn(0.1, 5.0)
            delay((seconds * 1000).toLong())
            return done("esperé ${"%.1f".format(seconds)} s", args)
        }
        if (shooter.last == null) shooter.shoot(mode(), withMarks())

        val summary = when (action) {
            "click", "double_click", "triple_click", "right_click", "middle_click" -> {
                val p = target(args) ?: return missingTarget()
                if (p is Target.Missing) return error(p.message)
                val point = (p as Target.At).point
                farFromEverything(args)?.let { return error(it) }
                animator.moveTo(point)
                act(point)
                val (button, count) = CLICKS.getValue(action)
                io { input.click(button, count) }
                "${CLICK_NAMES.getValue(action)}${p.label}"
            }
            "move" -> {
                val p = target(args) ?: return missingTarget()
                if (p is Target.Missing) return error(p.message)
                animator.moveTo((p as Target.At).point)
                "moví el mouse${p.label}"
            }
            "mouse_down", "mouse_up" -> {
                val p = target(args)
                if (p is Target.Missing) return error(p.message)
                if (p is Target.At) {
                    animator.moveTo(p.point)
                    if (action == "mouse_down") act(p.point)
                }
                io { if (action == "mouse_down") input.press(MouseButton.LEFT) else input.release(MouseButton.LEFT) }
                if (action == "mouse_down") "apreté el botón del mouse" else "solté el botón del mouse"
            }
            "drag" -> drag(args) ?: return error(
                "Para drag pasá path con al menos 2 puntos ('x1,y1 x2,y2'), o x,y (o element) y end_x,end_y.",
            )
            "scroll" -> {
                val p = target(args)
                if (p is Target.Missing) return error(p.message)
                if (p is Target.At) animator.moveTo(p.point)
                val direction = args.strOrNull("direction") ?: "down"
                if (direction !in listOf("up", "down", "left", "right")) return error("direction tiene que ser up, down, left o right.")
                val amount = (args.intOrNull("amount") ?: 5).coerceIn(1, 30)
                val notches = if (direction == "up" || direction == "left") -amount else amount
                io { input.wheel(notches, horizontal = direction == "left" || direction == "right") }
                "scroll $direction $amount"
            }
            "type" -> {
                val full = args.str("text")
                if (full.isEmpty()) return error("Falta text para escribir.")
                val text = full.take(MAX_TYPE_CHARS)
                // De a pedazos: entre uno y otro se puede cortar (Esc Esc, detener la tarea) sin esperar a que termine todo.
                for (piece in text.chunked(TYPE_CHUNK)) io { input.type(piece) }
                if (args.bool("press_enter")) io { input.keys(listOf(KeyEvent.VK_ENTER)) }
                "escribí ${text.length} caracteres" + (if (text.length < full.length) " (el resto era demasiado largo)" else "") +
                    if (args.bool("press_enter")) " y apreté Enter" else ""
            }
            "key" -> {
                val codes = parseKeys(args.str("keys")) ?: return error("No reconozco la combinación «${args.str("keys")}».")
                io { input.keys(codes) }
                "apreté ${args.str("keys")}"
            }
            "key_down", "key_up" -> {
                val codes = parseKeys(args.str("keys"))
                if (codes == null || codes.size != 1) return error("Para $action pasá una sola tecla en keys, ej. shift o up.")
                io { if (action == "key_down") input.keyDown(codes[0]) else input.keyUp(codes[0]) }
                if (action == "key_down") "dejé apretada ${args.str("keys")}" else "solté ${args.str("keys")}"
            }
            else -> return error("No conozco la acción «$action».")
        }
        return done(summary, args)
    }

    /** El motivo para no hacer un clic por coordenadas lejos de todo elemento conocido, o null si se puede. */
    private suspend fun farFromEverything(args: JsonObject): String? {
        if (!live || !strictTargets() || args.intOrNull("element") != null) return null
        val x = args.intOrNull("x") ?: return null
        val y = args.intOrNull("y") ?: return null
        if (shooter.nearElement(x, y, NEAR_PX) != false) return null
        return "No hay ningún botón, campo ni enlace cerca de ($x,$y), así que no hice clic: puede ser una coordenada mal leída. " +
            "Mirá de nuevo dónde está, usá screen_read y screen_tap por nombre, o decile al usuario qué ves."
    }

    private suspend fun drag(args: JsonObject): String? {
        val m = shooter.last?.mapping ?: return null
        val points: List<Point> = args.strOrNull("path")?.let { path ->
            val parsed = path.trim().split(Regex("[\\s;]+")).map { pair ->
                val xy = pair.split(',').map { it.trim().toIntOrNull() }
                if (xy.size != 2 || xy.any { it == null }) return null
                m.toScreen(xy[0]!!, xy[1]!!)
            }
            parsed.take(MAX_PATH_POINTS)
        } ?: run {
            val start = target(args) as? Target.At ?: return null
            val ex = args.intOrNull("end_x") ?: return null
            val ey = args.intOrNull("end_y") ?: return null
            listOf(start.point, m.toScreen(ex, ey))
        }
        if (points.size < 2) return null
        animator.moveTo(points.first())
        act(points.first())
        io { input.press(MouseButton.LEFT) }
        var released = false
        try {
            for (p in points.drop(1)) animator.moveTo(p)
            io { input.release(MouseButton.LEFT) }
            released = true
        } finally {
            // Si cancelan a mitad de un arrastre, no dejar el botón apretado.
            if (!released) runCatching { input.release(MouseButton.LEFT) }
        }
        return "arrastré por ${points.size} puntos"
    }

    private suspend fun zoom(args: JsonObject): ToolResult {
        val x = args.intOrNull("x"); val y = args.intOrNull("y")
        val ex = args.intOrNull("end_x"); val ey = args.intOrNull("end_y")
        if (x == null || y == null || ex == null || ey == null) return error("Para zoom pasá x, y, end_x y end_y.")
        if (shooter.last == null) shooter.shoot(mode(), withMarks())
        val bytes = withContext(Dispatchers.IO) { shooter.zoom(x, y, ex, ey) }
        return ToolResult(
            "Zoom de ($x,$y) a ($ex,$ey). Las coordenadas siguen siendo las de la captura completa.",
            image = ImageData(Base64.getEncoder().encodeToString(bytes), "image/jpeg"),
        )
    }

    private sealed interface Target {
        class At(val point: Point, val label: String) : Target
        class Missing(val message: String) : Target
    }

    /** Destino de la acción: la marca [element] o x,y; null si no se dio ninguno. */
    private fun target(args: JsonObject): Target? {
        args.intOrNull("element")?.let { n ->
            val mark = shooter.last?.marks?.firstOrNull { it.number == n }
                ?: return Target.Missing("No hay ninguna marca $n en la última captura. Mirá la captura nueva y elegí otra.")
            return Target.At(shooter.elementCenter(mark), " en «${mark.name.ifBlank { mark.type }}»")
        }
        val x = args.intOrNull("x") ?: return null
        val y = args.intOrNull("y") ?: return null
        return Target.At(shooter.toScreen(x, y), " en ($x,$y)")
    }

    private fun targetMark(args: JsonObject): com.controlxia.windows.actions.ScreenElement? {
        args.intOrNull("element")?.let { n -> return shooter.last?.marks?.firstOrNull { it.number == n } }
        val x = args.intOrNull("x") ?: return null
        val y = args.intOrNull("y") ?: return null
        return shooter.markAt(x, y)
    }

    private fun act(p: Point) {
        val phys = shooter.physicalOf(p)
        runCatching { onAct(phys.x, phys.y) }
    }

    private suspend fun io(block: () -> Unit) = withContext(Dispatchers.IO) { block() }

    private suspend fun done(summary: String, args: JsonObject): ToolResult {
        val text = "Hecho: $summary." + (args.strOrNull("intent")?.let { " ($it)" } ?: "")
        if (live) return ToolResult(text)
        delay(settleMs)
        return withShot(text)
    }

    private suspend fun withShot(text: String): ToolResult {
        val shot = shooter.shoot(mode(), withMarks())
        return ToolResult(
            text + "\n" + describe(shot),
            image = ImageData(Base64.getEncoder().encodeToString(shot.jpeg), "image/jpeg"),
        )
    }

    private fun describe(shot: Shot): String {
        val coords = when (shot.mapping.mode) {
            CoordinateMode.NORMALIZED_1000 -> "Coordenadas de 0 a 999."
            CoordinateMode.PIXELS -> "Captura de ${shot.mapping.width}x${shot.mapping.height} píxeles."
        }
        if (shot.marks.isEmpty()) return coords
        return coords + " Marcas:\n" + shot.marks.joinToString("\n") { "${it.number} ${it.type} «${it.name}»" }
    }

    private fun missingTarget() = error("Falta dónde: pasá x,y o element.")

    private fun error(text: String) = ToolResult(text, isError = true)

    companion object {
        const val NAME = "computer"
        const val MAX_PATH_POINTS = 200
        const val MAX_TYPE_CHARS = 4_000
        private const val TYPE_CHUNK = 40
        /** Margen alrededor de cada elemento para aceptar un clic por coordenadas en vivo (píxeles físicos). */
        const val NEAR_PX = 24
        private val REPEATABLE_ACTIONS = setOf("scroll", "key", "key_down", "key_up", "wait", "move")
        private val PRESSING_ACTIONS = setOf(
            "click", "double_click", "triple_click", "right_click", "middle_click", "mouse_down", "drag",
        )
        val ALL_ACTIONS = listOf(
            "screenshot", "zoom", "click", "double_click", "triple_click", "right_click", "middle_click",
            "mouse_down", "mouse_up", "move", "drag", "scroll", "type", "key", "key_down", "key_up", "wait",
        )
        private val CLICKS = mapOf(
            "click" to (MouseButton.LEFT to 1), "double_click" to (MouseButton.LEFT to 2),
            "triple_click" to (MouseButton.LEFT to 3), "right_click" to (MouseButton.RIGHT to 1),
            "middle_click" to (MouseButton.MIDDLE to 1),
        )
        private val CLICK_NAMES = mapOf(
            "click" to "clic", "double_click" to "doble clic", "triple_click" to "triple clic",
            "right_click" to "clic derecho", "middle_click" to "clic del medio",
        )
    }
}
