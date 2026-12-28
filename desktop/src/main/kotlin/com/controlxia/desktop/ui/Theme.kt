package com.controlxia.desktop.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * El diseño de eterDesk: fondos cálidos casi blancos (o casi negros), un
 * panel lateral apenas más oscuro, tarjetas sin borde, Inter Tight, radios
 * chicos, un azul secundario para lo elegido y el verde lima de acento.
 * Sigue el modo claro u oscuro de Windows, salvo que se elija uno.
 */
@Immutable
data class Palette(
    /** Fondo de la ventana. */
    val bg: Color,
    /** Panel lateral. */
    val side: Color,
    /** Tarjetas. */
    val card: Color,
    /** Menús, chips sin elegir y elementos sobre una tarjeta. */
    val raised: Color,
    val text: Color,
    val dim: Color,
    val line: Color,
    /** Lo elegido, los enlaces y el foco. */
    val accent: Color,
    /** Fondo de la sección o fila elegida. */
    val selection: Color,
    /** Botón principal. */
    val primary: Color,
    val onPrimary: Color,
    val dark: Boolean,
)

/** Verde lima de eterDesk: el acento de la marca. */
val Lime = Color(0xFFD9F05C)
/** Azul secundario de eterDesk. */
val Steel = Color(0xFF6AA6DA)

val DarkPalette = Palette(
    bg = Color(0xFF181717), side = Color(0xFF212020), card = Color(0xFF262525), raised = Color(0xFF302F2F),
    text = Color(0xFFEEEEF0), dim = Color(0xFF9E9EA5), line = Color(0xFF383736),
    accent = Lime, selection = Color(0xFF364A5D), primary = Lime, onPrimary = Color(0xFF181717), dark = true,
)

val LightPalette = Palette(
    bg = Color(0xFFFBFBF8), side = Color(0xFFEFF0E9), card = Color(0xFFF3F3ED), raised = Color(0xFFE8E9E1),
    text = Color(0xFF1D1D1F), dim = Color(0xFF696970), line = Color(0xFFDDDED5),
    accent = Color(0xFF456C8E), selection = Color(0xFFCADEEE), primary = Color(0xFF456C8E), onPrimary = Color.White, dark = false,
)

/** Claro u oscuro de las ventanas comunes (las capas sobre el escritorio van siempre oscuras). */
object Appearance {
    /** "system", "light" o "dark". */
    var mode by mutableStateOf("system")
    /** Lo que dice Windows; se relee al abrir cada ventana. */
    var systemDark by mutableStateOf(true)
    val dark: Boolean get() = when (mode) { "light" -> false; "dark" -> true; else -> systemDark }
}

val LocalPalette = staticCompositionLocalOf { DarkPalette }

val Ink: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.text
val Paper: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.bg
val SidePanel: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.side
val Raised: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.card
val Raised2: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.raised
val Accent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accent
val Selection: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.selection
val Muted: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.dim
val Hairline: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.line

// Los mismos de los botones de ventana de eterDesk.
val Warn = Color(0xFFF05A52)
val Amber = Color(0xFFF3B731)
val Green = Color(0xFF30B45F)

val Mono = FontFamily.Monospace

private fun scheme(p: Palette): ColorScheme {
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = p.primary,
        onPrimary = p.onPrimary,
        primaryContainer = p.raised,
        onPrimaryContainer = p.text,
        secondary = p.accent,
        onSecondary = p.onPrimary,
        tertiary = p.accent,
        onTertiary = p.onPrimary,
        background = p.bg,
        onBackground = p.text,
        surface = p.bg,
        onSurface = p.text,
        surfaceVariant = p.card,
        onSurfaceVariant = p.dim,
        surfaceContainerLowest = p.bg,
        surfaceContainerLow = p.card,
        surfaceContainer = p.raised,
        surfaceContainerHigh = p.raised,
        surfaceContainerHighest = p.raised,
        inverseSurface = p.text,
        inverseOnSurface = p.bg,
        outline = p.dim.copy(alpha = 0.6f),
        outlineVariant = p.line,
        error = Warn,
        onError = Color.White,
    )
}

/** Inter Tight, la letra de eterDesk (licencia OFL, en resources/fonts). */
val Inter: FontFamily = runCatching {
    FontFamily(
        Font("fonts/InterTight-Light.ttf", FontWeight.Light),
        Font("fonts/InterTight-Regular.ttf", FontWeight.Normal),
        Font("fonts/InterTight-Medium.ttf", FontWeight.Medium),
        Font("fonts/InterTight-SemiBold.ttf", FontWeight.SemiBold),
    )
}.getOrDefault(FontFamily.SansSerif)

private val typography = Typography(
    displaySmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Light, fontSize = 40.sp, lineHeight = 46.sp),
    // Título de página, como «Temas» en Ajustes.
    headlineMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp),
    titleSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 13.5.sp, lineHeight = 19.sp),
    bodyLarge = TextStyle(fontFamily = Inter, fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = Inter, fontSize = 13.5.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = Inter, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 13.5.sp),
    labelMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 11.sp),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(7.dp),
    small = RoundedCornerShape(9.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

/** Radio de las tarjetas y burbujas. */
val CardShape = RoundedCornerShape(14.dp)

/**
 * @param dark null = la apariencia elegida (o la de Windows); las capas
 * sobre el escritorio (notch, orbe, pizarra) pasan true.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun XiaTheme(dark: Boolean? = null, content: @Composable () -> Unit) {
    val palette = if (dark ?: Appearance.dark) DarkPalette else LightPalette
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme(palette), typography = typography, shapes = shapes) {
            // Sin la onda de Material: el toque se siente con el hundido de los botones (Motion.kt).
            CompositionLocalProvider(
                LocalContentColor provides palette.text,
                androidx.compose.material3.LocalRippleConfiguration provides null,
                content = content,
            )
        }
    }
}
