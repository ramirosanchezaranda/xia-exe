package com.controlxia.windows.overlay

import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.bool
import com.controlxia.brain.tools.int
import com.controlxia.brain.tools.intOrNull
import com.controlxia.brain.tools.schema
import com.controlxia.brain.tools.str
import com.controlxia.brain.tools.strList
import com.controlxia.brain.tools.tool
import com.controlxia.windows.actions.ScreenElement
import kotlinx.serialization.json.JsonObject
import java.awt.Point
import java.util.concurrent.atomic.AtomicInteger

private const val DEFAULT_CARD = "card"
private const val DEFAULT_MARK_SIZE = 56
private const val DEFAULT_SECONDS = 20
private const val MAX_SECONDS = 120

/**
 * Las herramientas para mostrar cosas sobre la pantalla: tarjetas con viñetas
 * (ideas, pasos), marcas, flechas. Sirven para explicar o enseñar sin tocar nada.
 *
 * [element] busca un elemento por su número (marca de la captura o de screen_read) y
 * [toPhysical] pasa un punto de la última captura a píxeles físicos.
 */
fun boardTools(
    board: OverlayBoard,
    element: suspend (Int) -> ScreenElement?,
    toPhysical: (Int, Int) -> Point?,
): List<Tool> {
    val marks = AtomicInteger()
    val noCoordinates = ToolResult("Indicá element (número) o x e y de la última captura; si no hay captura, sacala primero.", isError = true)

    suspend fun target(args: JsonObject): ScreenElement? = args.intOrNull("element")?.let { element(it) }

    return listOf(
        tool(
            "overlay_card",
            "Muestra una tarjeta sobre la pantalla con un título, un texto y hasta ${OverlayBoard.MAX_BULLETS} viñetas (ideas, pasos). " +
                "Con el mismo id la reemplaza. Tildá las viñetas con overlay_check a medida que las hacés.",
            ActionCategory.INFO,
            schema {
                string("id", "Identificador de la tarjeta (por defecto «$DEFAULT_CARD»)")
                string("title", "Título", required = true)
                string("text", "Texto corto debajo del título")
                stringArray("bullets", "Viñetas, en orden")
                string("corner", "Dónde ponerla", enum = listOf("top_left", "top_right", "bottom_left", "bottom_right", "center"))
            },
            progress = { "Mostrando «${it.str("title")}»…" },
        ) { args ->
            val corner = BoardCorner.entries.firstOrNull { it.name.equals(args.str("corner"), ignoreCase = true) } ?: BoardCorner.TOP_RIGHT
            board.card(args.str("id").ifBlank { DEFAULT_CARD }, args.str("title"), args.str("text"), args.strList("bullets"), corner)
            ToolResult("Tarjeta «${args.str("title")}» en pantalla.")
        },
        tool(
            "overlay_check",
            "Tilda (o destilda con done=false) una viñeta de una tarjeta; item cuenta desde 1.",
            ActionCategory.INFO,
            schema {
                string("card_id", "Id de la tarjeta (por defecto «$DEFAULT_CARD»)")
                integer("item", "Número de la viñeta, desde 1", required = true)
                boolean("done", "true para tildar (por defecto), false para destildar")
            },
            progress = { "Tildando…" },
        ) { args ->
            val id = args.str("card_id").ifBlank { DEFAULT_CARD }
            if (board.check(id, args.int("item"), args.bool("done", true))) ToolResult("Tildé la viñeta ${args.int("item")}.")
            else ToolResult("No hay una tarjeta «$id» con una viñeta ${args.int("item")}.", isError = true)
        },
        tool(
            "overlay_mark",
            "Marca algo sobre la pantalla con un recuadro o círculo (y un número de paso si es una secuencia). " +
                "Pasá element (número de marca) o x,y de la última captura; width y height agrandan el recuadro.",
            ActionCategory.INFO,
            schema {
                integer("element", "Número del elemento a marcar")
                integer("x", "X en la última captura (esquina de arriba a la izquierda si pasás width y height, si no el centro)")
                integer("y", "Y en la última captura")
                integer("width", "Ancho en la captura")
                integer("height", "Alto en la captura")
                string("shape", "Forma", enum = listOf("box", "circle"))
                string("label", "Texto corto junto a la marca")
                integer("step", "Número de paso para mostrar en la insignia")
                integer("seconds", "Cuánto tiempo queda (por defecto $DEFAULT_SECONDS)")
            },
            progress = { "Marcando…" },
        ) { args ->
            val shape = if (args.str("shape").equals("circle", ignoreCase = true)) MarkShape.CIRCLE else MarkShape.BOX
            val seconds = args.int("seconds", DEFAULT_SECONDS).coerceIn(1, MAX_SECONDS)
            val el = target(args)
            val (x, y, w, h) = when {
                el != null -> listOf(el.x, el.y, el.width, el.height)
                args.intOrNull("x") != null && args.intOrNull("y") != null -> {
                    val x0 = args.int("x"); val y0 = args.int("y")
                    val p = toPhysical(x0, y0) ?: return@tool noCoordinates
                    val width = args.int("width"); val height = args.int("height")
                    if (width > 0 && height > 0) {
                        val q = toPhysical(x0 + width, y0 + height) ?: return@tool noCoordinates
                        listOf(p.x, p.y, q.x - p.x, q.y - p.y)
                    } else {
                        listOf(p.x - DEFAULT_MARK_SIZE / 2, p.y - DEFAULT_MARK_SIZE / 2, DEFAULT_MARK_SIZE, DEFAULT_MARK_SIZE)
                    }
                }
                else -> return@tool if (args.intOrNull("element") != null) {
                    ToolResult("No encontré el elemento ${args.int("element")}.", isError = true)
                } else noCoordinates
            }
            val label = args.str("label").ifBlank { el?.name.orEmpty() }
            board.mark("mark-${marks.incrementAndGet()}", x, y, w, h, shape, label, args.intOrNull("step"), seconds)
            ToolResult(if (label.isBlank()) "Marqué ese lugar." else "Marqué «$label».")
        },
        tool(
            "overlay_point",
            "Señala algo sobre la pantalla con una flecha y una etiqueta. Pasá element o x,y de la última captura.",
            ActionCategory.INFO,
            schema {
                integer("element", "Número del elemento a señalar")
                integer("x", "X en la última captura")
                integer("y", "Y en la última captura")
                string("label", "Qué es, en pocas palabras", required = true)
                integer("seconds", "Cuánto tiempo queda (por defecto $DEFAULT_SECONDS)")
            },
            progress = { "Señalando…" },
        ) { args ->
            val el = target(args)
            val p = when {
                el != null -> Point(el.x + el.width / 2, el.y + el.height / 2)
                args.intOrNull("x") != null && args.intOrNull("y") != null -> toPhysical(args.int("x"), args.int("y")) ?: return@tool noCoordinates
                else -> return@tool if (args.intOrNull("element") != null) {
                    ToolResult("No encontré el elemento ${args.int("element")}.", isError = true)
                } else noCoordinates
            }
            board.point("point-${marks.incrementAndGet()}", p.x, p.y, args.str("label"), args.int("seconds", DEFAULT_SECONDS).coerceIn(1, MAX_SECONDS))
            ToolResult("Señalé «${args.str("label")}».")
        },
        tool(
            "overlay_clear",
            "Saca de la pantalla una tarjeta o marca por su id, o todo si no pasás id.",
            ActionCategory.INFO,
            schema { string("id", "Id de la tarjeta; vacío = todo") },
            progress = { "Limpiando la pantalla…" },
        ) { args ->
            val id = args.str("id")
            if (id.isBlank()) board.clear() else board.remove(id)
            ToolResult(if (id.isBlank()) "Saqué todo de la pantalla." else "Saqué «$id».")
        },
    )
}
