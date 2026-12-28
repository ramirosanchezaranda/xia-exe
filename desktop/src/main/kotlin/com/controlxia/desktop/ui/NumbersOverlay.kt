package com.controlxia.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.controlxia.windows.actions.ScreenElement
import java.awt.Rectangle

/**
 * Los números sobre los botones de la ventana activa ("mostrá los números",
 * como el Acceso por voz). Ventana transparente que deja pasar los clics.
 */
@Composable
fun NumbersOverlay(numbers: List<ScreenElement>) {
    val (bounds, scale) = remember { screenUnion() }
    val state = rememberWindowState(
        position = WindowPosition(bounds.x.dp, bounds.y.dp),
        size = DpSize(bounds.width.dp, bounds.height.dp),
    )
    Window(
        onCloseRequest = {},
        state = state,
        title = "Números",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = false,
    ) {
        LaunchedEffect(Unit) { makeClickThrough(window) }
        XiaTheme(dark = true) {
            Box(Modifier.fillMaxSize()) {
                numbers.forEach { e -> Badge(e, bounds, scale) }
            }
        }
    }
}

@Composable
private fun Badge(e: ScreenElement, bounds: Rectangle, scale: Double) {
    val x = (e.x / scale - bounds.x).coerceAtLeast(0.0)
    val y = (e.y / scale - bounds.y).coerceAtLeast(0.0)
    Box(
        Modifier
            .offset(x.dp, y.dp)
            .background(Accent, RoundedCornerShape(3.dp))
            .border(1.dp, Color.White, RoundedCornerShape(3.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text("${e.number}", color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}
