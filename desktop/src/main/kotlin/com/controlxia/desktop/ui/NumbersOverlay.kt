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
import com.controlxia.windows.config.AppPaths
import com.sun.jna.Native
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import java.awt.GraphicsEnvironment
import java.awt.Rectangle

/**
 * Los números sobre los botones de la ventana activa ("mostrá los números",
 * como el Acceso por voz). Ventana transparente que deja pasar los clics.
 */
@Composable
fun NumbersOverlay(numbers: List<ScreenElement>) {
    // Las coordenadas de UI Automation son píxeles reales; las ventanas de Java usan píxeles escalados.
    val (bounds, scale) = remember {
        val env = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val union = env.screenDevices.map { it.defaultConfiguration.bounds }.reduce { a, b -> a.union(b) }
        union to env.defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX
    }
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
        XiaTheme {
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

/** Que los clics atraviesen la ventana y lleguen al programa de abajo. */
private fun makeClickThrough(window: java.awt.Window) {
    if (!AppPaths.isWindows) return
    runCatching {
        val hwnd = WinDef.HWND(Native.getWindowPointer(window))
        val style = User32.INSTANCE.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
        User32.INSTANCE.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, style or WS_EX_LAYERED or WS_EX_TRANSPARENT or WS_EX_TOOLWINDOW or WS_EX_NOACTIVATE)
    }
}

private const val WS_EX_LAYERED = 0x00080000
private const val WS_EX_TRANSPARENT = 0x00000020
private const val WS_EX_TOOLWINDOW = 0x00000080
private const val WS_EX_NOACTIVATE = 0x08000000
