package com.controlxia.windows.overlay

import com.controlxia.windows.actions.ScreenElement
import com.controlxia.windows.config.OverlayStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class BoardCorner { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT, CENTER }

enum class MarkShape { BOX, CIRCLE }

/** Algo que el agente muestra sobre la pantalla. Las coordenadas son píxeles físicos, como [ScreenElement]. */
sealed interface BoardItem {
    val id: String
    /** Hora (ms) en que desaparece solo; null = queda hasta que se saque. */
    val expiresAt: Long?
}

data class BoardCard(
    override val id: String,
    val title: String,
    val body: String,
    val bullets: List<String>,
    /** Viñetas tildadas, contando desde 1. */
    val checked: Set<Int> = emptySet(),
    val corner: BoardCorner = BoardCorner.TOP_RIGHT,
    override val expiresAt: Long? = null,
) : BoardItem

data class BoardMark(
    override val id: String,
    val x: Int, val y: Int, val width: Int, val height: Int,
    val shape: MarkShape,
    val label: String,
    val step: Int?,
    override val expiresAt: Long?,
) : BoardItem

data class BoardPointer(
    override val id: String,
    val x: Int, val y: Int,
    val label: String,
    override val expiresAt: Long?,
) : BoardItem

/** Un destello donde el agente está por tocar algo. */
data class BoardPulse(
    override val id: String,
    val x: Int, val y: Int,
    override val expiresAt: Long?,
) : BoardItem

data class BoardState(val items: List<BoardItem> = emptyList())

/**
 * La pizarra del agente: tarjetas con viñetas, marcas, flechas y destellos
 * dibujados encima de la pantalla. Solo guarda el estado; la ventana que lo
 * dibuja está en `desktop`.
 */
class OverlayBoard(private val clock: () -> Long = System::currentTimeMillis) {
    private val _state = MutableStateFlow(BoardState())
    val state: StateFlow<BoardState> = _state.asStateFlow()
    private var pulses = 0

    /** Muestra una tarjeta; con el mismo [id] reemplaza a la anterior y conserva las viñetas ya tildadas. */
    fun card(id: String, title: String, body: String, bullets: List<String>, corner: BoardCorner = BoardCorner.TOP_RIGHT) {
        val kept = bullets.take(MAX_BULLETS)
        put(id) { old ->
            val checked = (old as? BoardCard)?.checked.orEmpty().filter { it <= kept.size }.toSet()
            BoardCard(id, title, body, kept, checked, corner)
        }
    }

    /** Tilda (o destilda) la viñeta [index] (desde 1). False si no existe la tarjeta o la viñeta. */
    fun check(id: String, index: Int, done: Boolean = true): Boolean {
        var ok = false
        _state.update { s ->
            val card = s.items.firstOrNull { it.id == id } as? BoardCard
            if (card == null || index !in 1..card.bullets.size) return@update s
            ok = true
            val checked = if (done) card.checked + index else card.checked - index
            BoardState(s.items.map { if (it.id == id) card.copy(checked = checked) else it })
        }
        return ok
    }

    fun mark(id: String, x: Int, y: Int, width: Int, height: Int, shape: MarkShape, label: String, step: Int?, seconds: Int = 20) =
        put(id) { BoardMark(id, x, y, width, height, shape, label, step, expiry(seconds * 1000L)) }

    fun point(id: String, x: Int, y: Int, label: String, seconds: Int = 20) =
        put(id) { BoardPointer(id, x, y, label, expiry(seconds * 1000L)) }

    fun pulse(x: Int, y: Int) {
        val id = "pulse-${pulses++}"
        put(id) { BoardPulse(id, x, y, expiry(PULSE_MS)) }
    }

    fun remove(id: String) = _state.update { s -> BoardState(s.items.filterNot { it.id == id }) }

    fun clear() = _state.update { BoardState() }

    /** Saca lo que ya venció. */
    fun prune() {
        val now = clock()
        _state.update { s ->
            val keep = s.items.filter { (it.expiresAt ?: Long.MAX_VALUE) > now }
            if (keep.size == s.items.size) s else BoardState(keep)
        }
    }

    private fun expiry(ms: Long) = clock() + ms

    /** Agrega o reemplaza en el lugar; si hay demasiados ítems, descarta los menos valiosos (las tarjetas se quedan). */
    private fun put(id: String, build: (BoardItem?) -> BoardItem) {
        _state.update { s ->
            val item = build(s.items.firstOrNull { it.id == id })
            val items = if (s.items.any { it.id == id }) s.items.map { if (it.id == id) item else it } else s.items + item
            BoardState(trim(items))
        }
    }

    private fun trim(items: List<BoardItem>): List<BoardItem> {
        val list = items.toMutableList()
        while (list.size > MAX_ITEMS) {
            val drop = list.firstOrNull { it is BoardPulse } ?: list.firstOrNull { it !is BoardCard } ?: list.first()
            list.remove(drop)
        }
        return list
    }

    companion object {
        const val MAX_ITEMS = 12
        const val MAX_BULLETS = 8
        const val PULSE_MS = 700L
    }
}

/** `"#RRGGBB"` o `"RRGGBB"` → `0xFFRRGGBB`; null si no es un color. */
fun parseHexColor(hex: String): Long? {
    val digits = hex.trim().removePrefix("#")
    if (digits.length != 6) return null
    return digits.toLongOrNull(16)?.let { 0xFF000000L or it }
}

/** Fondo, texto y acento como ARGB; cada color inválido vuelve a su valor por defecto. */
fun OverlayStyle.argb(): Triple<Long, Long, Long> {
    val d = OverlayStyle()
    return Triple(
        parseHexColor(background) ?: parseHexColor(d.background)!!,
        parseHexColor(text) ?: parseHexColor(d.text)!!,
        parseHexColor(accent) ?: parseHexColor(d.accent)!!,
    )
}
