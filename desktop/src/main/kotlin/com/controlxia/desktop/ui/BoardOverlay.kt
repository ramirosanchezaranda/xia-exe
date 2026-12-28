package com.controlxia.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.controlxia.windows.config.OverlayStyle
import com.controlxia.windows.overlay.BoardCard
import com.controlxia.windows.overlay.BoardCorner
import com.controlxia.windows.overlay.BoardMark
import com.controlxia.windows.overlay.BoardPointer
import com.controlxia.windows.overlay.BoardPulse
import com.controlxia.windows.overlay.BoardState
import com.controlxia.windows.overlay.MarkShape
import com.controlxia.windows.overlay.OverlayBoard
import com.controlxia.windows.overlay.argb
import java.awt.Rectangle

private val CARD_WIDTH = 340.dp
private val CARD_MARGIN = 24.dp
private val ARROW_LENGTH = 60.dp

/**
 * La pizarra del agente sobre la pantalla: tarjetas con viñetas, marcas, flechas y destellos.
 * Misma ventana que los números: transparente, siempre arriba, sin foco y que deja pasar los clics.
 */
@Composable
fun BoardOverlay(state: BoardState, style: OverlayStyle) {
    val (bounds, scale) = remember { screenUnion() }
    val windowState = rememberWindowState(
        position = WindowPosition(bounds.x.dp, bounds.y.dp),
        size = DpSize(bounds.width.dp, bounds.height.dp),
    )
    val (bg, fg, accent) = style.argb().let { (b, t, a) -> Triple(Color(b), Color(t), Color(a)) }
    val colors = BoardColors(bg.copy(alpha = style.opacity.coerceIn(0.3f, 1f)), fg, accent)
    Window(
        onCloseRequest = {},
        state = windowState,
        title = "Pizarra",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = false,
    ) {
        LaunchedEffect(Unit) { makeClickThrough(window) }
        XiaTheme(dark = true) {
            Box(Modifier.fillMaxSize()) {
                CardsLayer(state.items.filterIsInstance<BoardCard>(), colors)
                state.items.forEach { item ->
                    when (item) {
                        is BoardMark -> Mark(item, bounds, scale, colors)
                        is BoardPointer -> Pointer(item, bounds, scale, colors)
                        is BoardPulse -> Pulse(item, bounds, scale, colors)
                        is BoardCard -> Unit
                    }
                }
            }
        }
    }
}

private class BoardColors(val background: Color, val text: Color, val accent: Color)

@Composable
private fun CardsLayer(cards: List<BoardCard>, c: BoardColors) {
    Box(Modifier.fillMaxSize().padding(CARD_MARGIN)) {
        BoardCorner.entries.forEach { corner ->
            val here = cards.filter { it.corner == corner }
            if (here.isNotEmpty()) {
                Column(Modifier.align(corner.alignment()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    here.forEach { androidx.compose.runtime.key(it.id) { Card(it, c) } }
                }
            }
        }
    }
}

private fun BoardCorner.alignment() = when (this) {
    BoardCorner.TOP_LEFT -> Alignment.TopStart
    BoardCorner.TOP_RIGHT -> Alignment.TopEnd
    BoardCorner.BOTTOM_LEFT -> Alignment.BottomStart
    BoardCorner.BOTTOM_RIGHT -> Alignment.BottomEnd
    BoardCorner.CENTER -> Alignment.Center
}

@Composable
private fun Card(card: BoardCard, c: BoardColors) {
    Column(
        Modifier.width(CARD_WIDTH)
            .appear(distance = 18)
            .animateContentSize(Motion.settle())
            .background(c.background, RoundedCornerShape(20.dp))
            .border(1.dp, c.accent.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(card.title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (card.body.isNotBlank()) Text(card.body, color = c.text.copy(alpha = 0.85f), fontSize = 14.sp)
        card.bullets.forEachIndexed { i, bullet ->
            val done = (i + 1) in card.checked
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.appear(i + 1, distance = 8)) {
                val tick by androidx.compose.animation.core.animateFloatAsState(if (done) 1f else 0f, Motion.lively())
                Text(if (done) "☑" else "☐", color = c.accent, fontSize = 15.sp, modifier = Modifier.graphicsLayer { scaleX = 1f + 0.25f * tick * (1f - tick) * 4f; scaleY = scaleX })
                Text(
                    bullet,
                    color = if (done) c.text.copy(alpha = 0.55f) else c.text,
                    fontSize = 14.sp,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                )
            }
        }
    }
}

/** Píxeles físicos → dp de la ventana (que cubre la unión de pantallas). */
private fun logical(physical: Int, origin: Int, scale: Double): Dp = (physical / scale - origin).dp

@Composable
private fun Mark(m: BoardMark, bounds: Rectangle, scale: Double, c: BoardColors) {
    val shape: Shape = if (m.shape == MarkShape.CIRCLE) CircleShape else RoundedCornerShape(6.dp)
    val x = logical(m.x, bounds.x, scale)
    val y = logical(m.y, bounds.y, scale)
    Box(
        Modifier.offset(x, y)
            .size((m.width / scale).dp.coerceAtLeast(12.dp), (m.height / scale).dp.coerceAtLeast(12.dp))
            .border(3.dp, c.accent, shape),
    ) {
        m.step?.let { step ->
            Box(
                Modifier.align(Alignment.TopStart).offset((-10).dp, (-10).dp).size(24.dp).background(c.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text("$step", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        }
        if (m.label.isNotBlank()) {
            Text(
                m.label, color = c.text, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomStart).offset(0.dp, 28.dp)
                    .background(c.background, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** Una flecha de 60 dp que llega al punto, con la etiqueta en el otro extremo. */
@Composable
private fun Pointer(p: BoardPointer, bounds: Rectangle, scale: Double, c: BoardColors) {
    val tip = Offset(logical(p.x, bounds.x, scale).value, logical(p.y, bounds.y, scale).value)
    val tail = Offset(tip.x - ARROW_LENGTH.value * 0.7f, tip.y - ARROW_LENGTH.value * 0.7f)
    Canvas(Modifier.fillMaxSize()) {
        val a = Offset(tail.x.dp.toPx(), tail.y.dp.toPx())
        val b = Offset(tip.x.dp.toPx(), tip.y.dp.toPx())
        drawLine(c.accent, a, b, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
        val head = 12.dp.toPx()
        val dx = a.x - b.x; val dy = a.y - b.y
        val len = kotlin.math.hypot(dx, dy).coerceAtLeast(1f)
        val ux = dx / len; val uy = dy / len
        for (side in listOf(-1f, 1f)) {
            val rx = ux * 0.8f - side * uy * 0.6f; val ry = uy * 0.8f + side * ux * 0.6f
            drawLine(c.accent, b, Offset(b.x + rx * head, b.y + ry * head), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
        }
    }
    if (p.label.isNotBlank()) {
        Text(
            p.label, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.offset(tail.x.dp - 8.dp, tail.y.dp - 30.dp)
                .background(c.background, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** Un destello que crece de 12 a 48 dp y se desvanece en el tiempo que dura el ítem. */
@Composable
private fun Pulse(p: BoardPulse, bounds: Rectangle, scale: Double, c: BoardColors) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(OverlayBoard.PULSE_MS.toInt(), easing = LinearEasing)) }
    val size = (12 + 36 * progress.value).dp
    Box(
        Modifier.offset(logical(p.x, bounds.x, scale) - size / 2, logical(p.y, bounds.y, scale) - size / 2)
            .size(size).alpha(1f - progress.value).background(c.accent.copy(alpha = 0.55f), CircleShape)
            .border(2.dp, c.accent, CircleShape),
    )
}
