package com.controlxia.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/** Lo que está haciendo el agente, para dibujar el orbe. */
enum class OrbMood { IDLE, LISTENING, THINKING, SPEAKING, ACTING, WAITING, ERROR }

/**
 * El orbe de estado: una esfera con brillo que respira con el volumen de la voz mientras escucha, gira un arco
 * mientras piensa o actúa y late con barritas mientras habla. Los cambios de color y de tamaño van con resortes.
 */
@Composable
fun VoiceOrb(mood: OrbMood, color: Color, level: Float = 0f, size: Dp = 26.dp, modifier: Modifier = Modifier) {
    val tint by animateColorAsState(color, Motion.settle())
    // El volumen llega a saltos (cada pocos cuadros): el resorte lo vuelve un movimiento continuo.
    val voice by animateFloatAsState((level * 5f).coerceIn(0f, 1f), Motion.lively())
    val clock = rememberInfiniteTransition()
    val breath by clock.animateFloat(0f, 1f, infiniteRepeatable(tween(2_400, easing = Motion.Ease), RepeatMode.Reverse))
    val spin by clock.animateFloat(0f, 360f, infiniteRepeatable(tween(1_100, easing = LinearEasing)))
    val wave by clock.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(900, easing = LinearEasing)))

    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2f
        val c = center
        val glow = when (mood) {
            OrbMood.LISTENING -> 0.55f + 0.45f * voice
            OrbMood.IDLE -> 0.25f + 0.1f * breath
            else -> 0.4f + 0.15f * breath
        }
        // Halo
        drawCircle(
            Brush.radialGradient(listOf(tint.copy(alpha = 0.45f * glow), Color.Transparent), c, r * (1.05f + 0.25f * glow)),
            radius = r * (1.05f + 0.25f * glow),
            center = c,
        )
        // Esfera con luz arriba a la izquierda
        val core = r * (0.52f + 0.12f * (if (mood == OrbMood.LISTENING) voice else breath * 0.4f))
        drawCircle(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = 0.95f), tint, tint.copy(alpha = 0.85f)),
                center = Offset(c.x - core * 0.35f, c.y - core * 0.4f),
                radius = core * 1.6f,
            ),
            radius = core,
            center = c,
        )
        when (mood) {
            OrbMood.THINKING, OrbMood.ACTING -> drawArc(
                tint,
                startAngle = spin,
                sweepAngle = if (mood == OrbMood.ACTING) 250f else 110f,
                useCenter = false,
                topLeft = Offset(c.x - r * 0.92f, c.y - r * 0.92f),
                size = Size(r * 1.84f, r * 1.84f),
                style = Stroke(width = r * 0.13f, cap = StrokeCap.Round),
            )
            OrbMood.SPEAKING -> {
                // Tres barritas dentro de la esfera, como un ecualizador chiquito.
                val w = core * 0.22f
                for (i in -1..1) {
                    val h = core * (0.45f + 0.35f * ((sin(wave + i * 1.3f) + 1f) / 2f))
                    val x = c.x + i * w * 1.7f
                    drawLine(Color.Black.copy(alpha = 0.55f), Offset(x, c.y - h / 2), Offset(x, c.y + h / 2), strokeWidth = w, cap = StrokeCap.Round)
                }
            }
            else -> Unit
        }
    }
}

/** Tres puntitos que suben y bajan en ola: "pensando…". */
@Composable
fun ThinkingDots(color: Color = Muted, modifier: Modifier = Modifier) {
    val clock = rememberInfiniteTransition()
    val t by clock.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1_000, easing = LinearEasing)))
    Canvas(modifier.size(width = 28.dp, height = 12.dp)) {
        val dot = size.height * 0.32f
        for (i in 0..2) {
            val phase = sin(t - i * 0.9f)
            val y = size.height / 2 - phase * size.height * 0.22f
            drawCircle(color.copy(alpha = 0.45f + 0.55f * ((phase + 1f) / 2f)), dot, Offset(dot + i * (size.width - 2 * dot) / 2, y))
        }
    }
}
