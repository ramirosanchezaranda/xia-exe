package com.controlxia.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.Canvas
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import com.controlxia.windows.platform.WindowChrome
import java.awt.Dimension
import java.awt.MouseInfo
import java.awt.Rectangle

/** Alto de la franja de arriba con la que se mueve la ventana. */
val TitleBarHeight = 40.dp

/**
 * Ventana sin el marco de Windows, como las de eterDesk: se mueve desde la
 * franja de arriba (doble clic agranda) y lleva arriba a la derecha los
 * botones redondos de minimizar, agrandar y cerrar. Los bordes para cambiar el
 * tamaño los pone Compose en toda ventana sin marco que se pueda agrandar.
 * El contenido tiene que dejar libre la franja de arriba ([TitleBarHeight]).
 */
@Composable
fun EterWindow(
    title: String,
    state: WindowState,
    onCloseRequest: () -> Unit,
    minSize: DpSize = DpSize(640.dp, 480.dp),
    content: @Composable FrameWindowScope.() -> Unit,
) {
    Window(onCloseRequest = onCloseRequest, state = state, title = title, undecorated = true, resizable = true) {
        LaunchedEffect(window) {
            window.minimumSize = Dimension(minSize.width.value.toInt(), minSize.height.value.toInt())
            WindowChrome.roundCorners(window)
        }
        val frame = remember(window) { FrameControl(window) }
        XiaTheme {
            Box(Modifier.fillMaxSize().background(Paper).then(if (frame.maximized) Modifier else Modifier.border(1.dp, Hairline))) {
                content()
                // La franja para mover va encima del contenido: ahí solo hay textos.
                Box(Modifier.fillMaxWidth().height(TitleBarHeight).padding(end = 96.dp).moveWindow(frame))
                WindowControls(
                    maximized = frame.maximized,
                    onMinimize = { state.isMinimized = true },
                    onToggleMaximize = frame::toggleMaximized,
                    onClose = onCloseRequest,
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 14.dp),
                )
            }
        }
    }
}

/**
 * Agrandar y restaurar a mano: sin marco, el "maximizar" de Windows tapa la
 * barra de tareas y en otros sistemas depende del administrador de ventanas.
 */
internal class FrameControl(val window: java.awt.Window) {
    var maximized by mutableStateOf(false)
        private set
    private var restore: Rectangle? = null

    fun toggleMaximized() {
        if (maximized) {
            restore?.let { window.bounds = it }
            maximized = false
        } else {
            restore = window.bounds
            window.bounds = usableArea(window)
            maximized = true
        }
    }

    /** Arrastrar una ventana agrandada la restaura, como en Windows. */
    fun beginMove(mouse: java.awt.Point) {
        if (!maximized) return
        val r = restore ?: return
        maximized = false
        window.bounds = Rectangle(mouse.x - r.width / 2, mouse.y - 16, r.width, r.height)
    }
}

/** El área libre (sin la barra de tareas) de la pantalla donde está la ventana. */
private fun usableArea(window: java.awt.Window): Rectangle {
    val gc = window.graphicsConfiguration
    val b = gc.bounds
    val i = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
    return Rectangle(b.x + i.left, b.y + i.top, b.width - i.left - i.right, b.height - i.top - i.bottom)
}

/** Mover la ventana arrastrando; doble clic agranda o restaura. */
private fun Modifier.moveWindow(frame: FrameControl): Modifier = pointerInput(frame) {
    var lastClick = 0L
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val now = System.currentTimeMillis()
        if (now - lastClick < 400) {
            lastClick = 0L
            frame.toggleMaximized()
            return@awaitEachGesture
        }
        lastClick = now
        var started = false
        var grab = screenPoint(currentEvent)
        var origin = frame.window.location
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            val p = screenPoint(event)
            if (!started && p.distance(grab) > viewConfiguration.touchSlop) {
                if (frame.maximized) {
                    frame.beginMove(p)
                    grab = p
                    origin = frame.window.location
                }
                started = true
            }
            if (started) {
                lastClick = 0L
                change.consume()
                frame.window.setLocation(origin.x + p.x - grab.x, origin.y + p.y - grab.y)
            }
        }
    }
}

/** Amarillo minimiza, verde agranda, rojo cierra; al pasar el mouse muestran su signo. */
@Composable
internal fun WindowControls(
    maximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hover = remember { MutableInteractionSource() }
    val over by hover.collectIsHoveredAsState()
    Row(modifier.hoverable(hover), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TrafficLight("Minimizar", Amber, over, Glyph.MINUS, onMinimize)
        TrafficLight(if (maximized) "Restaurar" else "Agrandar", Green, over, Glyph.EXPAND, onToggleMaximize)
        TrafficLight("Cerrar", Warn, over, Glyph.CLOSE, onClose)
    }
}

private enum class Glyph { MINUS, EXPAND, CLOSE }

@Composable
private fun TrafficLight(name: String, color: Color, showGlyph: Boolean, glyph: Glyph, onClick: () -> Unit) {
    Box(
        Modifier.size(14.dp)
            .semantics { contentDescription = name; role = Role.Button }
            .tappable(pressed = 0.85f, onClick = onClick)
            .background(color, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (showGlyph) Canvas(Modifier.size(8.dp)) {
            val ink = Color.Black.copy(alpha = 0.6f)
            val w = 1.3.dp.toPx()
            when (glyph) {
                Glyph.MINUS -> drawLine(ink, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), w, StrokeCap.Round)
                Glyph.EXPAND -> {
                    drawLine(ink, Offset(0f, size.height), Offset(size.width, 0f), w, StrokeCap.Round)
                    drawLine(ink, Offset(size.width * 0.45f, 0f), Offset(size.width, 0f), w, StrokeCap.Round)
                    drawLine(ink, Offset(size.width, 0f), Offset(size.width, size.height * 0.55f), w, StrokeCap.Round)
                }
                Glyph.CLOSE -> {
                    drawLine(ink, Offset(0f, 0f), Offset(size.width, size.height), w, StrokeCap.Round)
                    drawLine(ink, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
                }
            }
        }
    }
}

/** Dónde estaba el mouse en la pantalla cuando ocurrió el evento (no ahora: los eventos pueden llegar atrasados). */
private fun screenPoint(event: PointerEvent): java.awt.Point =
    event.awtEventOrNull?.locationOnScreen ?: MouseInfo.getPointerInfo().location
