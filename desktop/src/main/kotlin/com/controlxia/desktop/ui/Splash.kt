package com.controlxia.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val WORD = "eterControl"

/**
 * La presentación al abrir la app: el orbe aparece con un resorte, un anillo de luz se abre desde él, las letras del
 * nombre entran una por una y todo se desvanece hacia la app. Dura unos dos segundos y medio; un clic la saltea.
 */
@Composable
fun SplashWindow(agentName: String, onDone: () -> Unit) {
    val state = rememberWindowState(position = WindowPosition(Alignment.Center), size = DpSize(460.dp, 320.dp))
    Window(
        onCloseRequest = onDone,
        state = state,
        title = "eterControl",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = false,
    ) {
        XiaTheme(dark = true) { SplashContent(agentName, onDone) }
    }
}

/** El contenido animado, separado de la ventana para poder verlo en una captura. */
@Composable
fun SplashContent(agentName: String, onDone: () -> Unit, autoPlay: Boolean = true) {
    val orb = remember { Animatable(if (autoPlay) 0f else 1f) }
    val ring = remember { Animatable(if (autoPlay) 0f else 0.55f) }
    val letters = remember { List(WORD.length) { Animatable(if (autoPlay) 0f else 1f) } }
    val tagline = remember { Animatable(if (autoPlay) 0f else 1f) }
    val voice = remember { Animatable(0f) }
    val whole = remember { Animatable(if (autoPlay) 0f else 1f) }
    val scope = rememberCoroutineScope()
    val finish: () -> Unit = {
        scope.launch {
            whole.animateTo(0f, tween(320, easing = Motion.EaseOut))
            onDone()
        }
    }

    if (autoPlay) {
        LaunchedEffect(Unit) {
            launch { whole.animateTo(1f, tween(260, easing = Motion.Ease)) }
            launch { orb.animateTo(1f, Motion.lively()) }
            launch {
                delay(120)
                ring.animateTo(1f, tween(1_100, easing = Motion.Ease))
            }
            // El orbe "dice hola": dos pulsos de voz.
            launch {
                delay(260)
                repeat(2) {
                    voice.animateTo(0.18f, tween(160, easing = Motion.Ease))
                    voice.animateTo(0.02f, tween(260, easing = Motion.Ease))
                }
            }
            letters.forEachIndexed { i, a ->
                launch {
                    delay(380L + i * 45L)
                    a.animateTo(1f, Motion.settle())
                }
            }
            launch {
                delay(380L + WORD.length * 45L + 120)
                tagline.animateTo(1f, tween(420, easing = Motion.Ease))
            }
            delay(2_350)
            finish()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .alpha(whole.value)
            .graphicsLayer { val s = 0.96f + 0.04f * whole.value; scaleX = s; scaleY = s }
            .background(Paper, RoundedCornerShape(28.dp))
            .border(1.dp, Hairline, RoundedCornerShape(28.dp))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { finish() },
        contentAlignment = Alignment.Center,
    ) {
        // Brillo de fondo y anillo que se abre desde el orbe.
        val glow = Accent
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2, size.height * 0.40f)
            // El resplandor «Eclipse» de eterDesk: un aro encendido con halo azul alrededor del orbe.
            val e = orb.value
            val eclipse = size.minDimension * (0.30f + 0.04f * e)
            drawCircle(
                Brush.radialGradient(
                    0.0f to Color.Transparent,
                    0.70f to Color.Transparent,
                    0.80f to Color(0xFF5278F2).copy(alpha = 0.35f * e),
                    0.88f to Color(0xFFF77340).copy(alpha = 0.85f * e),
                    0.91f to Color(0xFFFFD1AD).copy(alpha = 0.9f * e),
                    0.95f to Color(0xFF5278F2).copy(alpha = 0.25f * e),
                    1.0f to Color.Transparent,
                    center = center, radius = eclipse,
                ),
                eclipse, center,
            )
            drawCircle(
                Brush.radialGradient(listOf(glow.copy(alpha = 0.16f * orb.value), glow.copy(alpha = 0f)), center, size.minDimension * 0.55f),
                size.minDimension * 0.55f, center,
            )
            val r = ring.value
            if (r > 0f && r < 1f) {
                drawCircle(
                    glow.copy(alpha = (1f - r) * 0.55f),
                    radius = 30.dp.toPx() + r * size.minDimension * 0.42f,
                    center = center,
                    style = Stroke(width = (2.5f * (1f - r) + 0.5f).dp.toPx()),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(84.dp).scale(0.4f + 0.6f * orb.value).alpha(orb.value.coerceIn(0f, 1f)), contentAlignment = Alignment.Center) {
                VoiceOrb(OrbMood.LISTENING, Accent, level = voice.value, size = 64.dp)
            }
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.Center) {
                WORD.forEachIndexed { i, c ->
                    val a = letters[i].value
                    Text(
                        c.toString(),
                        color = if (i >= 7) Accent else Ink,
                        fontSize = 34.sp,
                        fontWeight = if (i >= 7) FontWeight.SemiBold else FontWeight.Light,
                        letterSpacing = 1.5.sp,
                        modifier = Modifier.graphicsLayer {
                            alpha = a.coerceIn(0f, 1f)
                            translationY = (1f - a) * 14.dp.toPx()
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Hola, soy $agentName",
                color = Muted,
                fontSize = 14.sp,
                letterSpacing = 0.6.sp,
                modifier = Modifier.graphicsLayer {
                    alpha = tagline.value
                    translationY = (1f - tagline.value) * 8.dp.toPx()
                },
            )
        }
    }
}
