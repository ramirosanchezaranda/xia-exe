package com.controlxia.desktop.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Estilo oscuro tipo iOS: fondo negro, texto blanco hueso, botones en píldora, tarjetas redondeadas con un borde
 * finito y un solo acento verde lima (el brillo de la app de meditación que tomamos de referencia).
 * [Ink] es el color del texto y [Paper] el del fondo, así el resto de la interfaz no cambia de nombres.
 */
val Ink = Color(0xFFF5F4EF)
val Paper = Color(0xFF000000)
/** Tarjetas y burbujas. */
val Raised = Color(0xFF121214)
/** Menús, chips sin elegir y elementos elevados. */
val Raised2 = Color(0xFF1C1C1E)
val Accent = Color(0xFFD9F84A)
val Muted = Color(0xFF8E8E93)
val Hairline = Color(0xFF2C2C2E)
val Warn = Color(0xFFFF6B60)
val Amber = Color(0xFFFFC857)
val Green = Color(0xFF7BE495)

val Mono = FontFamily.Monospace

private val colors = darkColorScheme(
    // Botón principal: píldora blanca con texto negro, como «Start free trial».
    primary = Ink,
    onPrimary = Paper,
    primaryContainer = Raised2,
    onPrimaryContainer = Ink,
    secondary = Accent,
    onSecondary = Paper,
    tertiary = Accent,
    onTertiary = Paper,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = Raised,
    onSurfaceVariant = Muted,
    surfaceContainerLowest = Paper,
    surfaceContainerLow = Raised,
    surfaceContainer = Raised2,
    surfaceContainerHigh = Raised2,
    surfaceContainerHighest = Color(0xFF26262A),
    inverseSurface = Ink,
    inverseOnSurface = Paper,
    outline = Color(0xFF48484A),
    outlineVariant = Hairline,
    error = Warn,
    onError = Paper,
)

private val sans = FontFamily.SansSerif

private val typography = Typography(
    // Títulos finos y espaciados, como la marca «Op e n».
    displaySmall = TextStyle(fontFamily = sans, fontWeight = FontWeight.Light, fontSize = 40.sp, lineHeight = 48.sp, letterSpacing = 8.sp),
    headlineMedium = TextStyle(fontFamily = sans, fontWeight = FontWeight.Light, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = 0.5.sp),
    titleLarge = TextStyle(fontFamily = sans, fontWeight = FontWeight.Medium, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = sans, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 22.sp),
    titleSmall = TextStyle(fontFamily = sans, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = sans, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = sans, fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontFamily = sans, fontSize = 12.sp, lineHeight = 18.sp),
    // Etiquetas chicas en mayúsculas con aire, como «FEATURED IN» o «SELECT UP TO 3».
    labelLarge = TextStyle(fontFamily = sans, fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.2.sp),
    labelMedium = TextStyle(fontFamily = sans, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 1.4.sp),
    labelSmall = TextStyle(fontFamily = sans, fontWeight = FontWeight.Medium, fontSize = 10.sp, letterSpacing = 1.4.sp),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Radio de las tarjetas y burbujas. */
val CardShape = RoundedCornerShape(18.dp)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun XiaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes) {
        // Fuera de un Surface (la burbuja del asistente, la pizarra) el texto también tiene que salir claro.
        // Sin la onda de Material: el toque se siente con el hundido de los botones (Motion.kt), como en iOS.
        CompositionLocalProvider(
            LocalContentColor provides Ink,
            androidx.compose.material3.LocalRippleConfiguration provides null,
            content = content,
        )
    }
}
