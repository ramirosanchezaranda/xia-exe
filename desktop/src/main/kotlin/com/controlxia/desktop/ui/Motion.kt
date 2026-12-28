package com.controlxia.desktop.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.compose.material3.Button as M3Button
import androidx.compose.material3.OutlinedButton as M3OutlinedButton
import androidx.compose.material3.TextButton as M3TextButton

/**
 * El movimiento de la app, con el carácter de iOS: resortes sin rebote exagerado, curvas que arrancan rápido y
 * frenan suave, y nada que se mueva sin motivo. Todo lo animado de la interfaz sale de acá.
 */
object Motion {
    /** La curva de iOS para entradas: rápido al principio, frenada larga. */
    val Ease = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EaseOut = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** Para tocar y soltar: firme y con un rebote apenas visible. */
    fun <T> press(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.55f, stiffness = 900f)

    /** Para cambios de tamaño, posición y color: se acomoda sin rebotar. */
    fun <T> settle(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)

    /** Un poco de vida: para el orbe y las cosas que "respiran". */
    fun <T> lively(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow)

    fun <T> enter(ms: Int = 420): FiniteAnimationSpec<T> = tween(ms, easing = Ease)
    fun <T> exit(ms: Int = 180): FiniteAnimationSpec<T> = tween(ms, easing = EaseOut)

    /** Cambio de página: la nueva sube un poco mientras aparece, la vieja se desvanece. */
    fun <S> pageChange(): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
        (fadeIn(enter(380)) + slideInVertically(enter(420)) { it / 24 }) togetherWith fadeOut(exit(140))
    }

    /** Pasos hacia adelante y atrás (el asistente de primera vez). */
    fun stepChange(forward: Boolean): ContentTransform =
        (slideInHorizontally(enter<IntOffset>(460)) { if (forward) it / 6 else -it / 6 } + fadeIn(enter(360))) togetherWith
            (slideOutHorizontally(exit<IntOffset>(200)) { if (forward) -it / 10 else it / 10 } + fadeOut(exit(160)))

    /** Textos que cambian (un estado, una etiqueta): el nuevo sube desde abajo. */
    fun <S> textChange(): AnimatedContentTransitionScope<S>.() -> ContentTransform = {
        (fadeIn(enter(260)) + slideInVertically(enter(320)) { it / 2 }) togetherWith
            (fadeOut(exit(120)) + slideOutVertically(exit(160)) { -it / 3 })
    }

    /** Ventanas flotantes que aparecen: crecen apenas desde el 94 %. */
    val popIn = fadeIn(enter(300)) + scaleIn(spring(dampingRatio = 0.75f, stiffness = 420f), initialScale = 0.94f)
}

/** Se hunde al apretar y crece un pelo con el mouse encima. Sin onda de Material: el toque es el movimiento. */
fun Modifier.pressScale(interaction: MutableInteractionSource, pressed: Float = 0.96f): Modifier = composed {
    val down by interaction.collectIsPressedAsState()
    val hover by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        when {
            down -> pressed
            hover -> 1.015f
            else -> 1f
        },
        Motion.press(),
    )
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** `clickable` con el hundido de [pressScale] y sin onda. */
fun Modifier.tappable(enabled: Boolean = true, pressed: Float = 0.96f, onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    pressScale(interaction, pressed).clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
}

/**
 * Aparece al entrar en pantalla: se desvanece hacia adentro subiendo unos píxeles. [order] escalona varios
 * elementos seguidos (35 ms cada uno) para que la página se arme de arriba hacia abajo.
 */
fun Modifier.appear(order: Int = 0, distance: Int = 14): Modifier = composed {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay((order.coerceIn(0, 12) * 35).toLong())
        progress.animateTo(1f, Motion.enter(460))
    }
    graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * distance.dp.toPx()
    }
}

// Los botones de toda la app: los de Material, con el hundido de iOS. Mismo nombre para no tocar cada pantalla.

@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    M3Button(onClick, modifier.pressScale(interaction), enabled = enabled, interactionSource = interaction, content = content)
}

@Composable
fun OutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    M3OutlinedButton(onClick, modifier.pressScale(interaction), enabled = enabled, interactionSource = interaction, content = content)
}

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    M3TextButton(onClick, modifier.pressScale(interaction, pressed = 0.94f), enabled = enabled, interactionSource = interaction, content = content)
}
