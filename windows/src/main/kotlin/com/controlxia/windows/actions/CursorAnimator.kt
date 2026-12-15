package com.controlxia.windows.actions

import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import java.awt.Point
import kotlin.math.max
import kotlin.math.roundToInt

/** Qué tan rápido se mueve el mouse cuando el agente lo usa. */
@Serializable
enum class MouseSpeed(val displayName: String, val durationMs: Int) {
    INSTANT("Instantáneo", 0),
    FAST("Rápido", 120),
    NATURAL("Natural", 350),
}

/** Puntos intermedios de un movimiento suave (ease-in-out). */
object CursorPath {
    fun points(from: Point, to: Point, durationMs: Int, stepMs: Int = 8): List<Point> {
        val size = max(1, durationMs / stepMs)
        return (1..size).map { i ->
            val t = i.toDouble() / size
            val e = t * t * (3 - 2 * t)
            Point(
                (from.x + (to.x - from.x) * e).roundToInt(),
                (from.y + (to.y - from.y) * e).roundToInt(),
            )
        }.also { check(it.last() == to) }
    }
}

/**
 * Mueve el mouse de forma visible hasta un punto, para que el usuario vea
 * qué va a tocar el agente. Con [MouseSpeed.INSTANT] salta directo.
 */
class CursorAnimator(
    private val move: (Point) -> Unit,
    private val position: () -> Point,
    private val speed: () -> MouseSpeed,
    private val stepMs: Int = 8,
) {
    suspend fun moveTo(target: Point) {
        val path = CursorPath.points(position(), target, speed().durationMs, stepMs)
        path.forEachIndexed { i, p ->
            move(p)
            if (i < path.lastIndex) delay(stepMs.toLong())
        }
    }
}
