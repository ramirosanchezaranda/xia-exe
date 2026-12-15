package com.controlxia.desktop.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.controlxia.windows.assistant.AssistantController
import com.controlxia.windows.live.LiveState
import com.controlxia.windows.live.LiveUi

private val OrbBackground = Color(0xFF1E1E2E)
private val OrbText = Color(0xFFFFFFFF)
private val OrbMuted = Color(0xFFB4B4C4)

private val StateGreen = Color(0xFF3DDC84)
private val StateViolet = Color(0xFF7C5CFF)
private val StateBlue = Color(0xFF4FC3F7)
private val StateOrange = Color(0xFFFFA726)
private val StateGrey = Color(0xFF9E9E9E)
private val StateYellow = Color(0xFFFFD54F)
private val StateRed = Color(0xFFEF5350)

private val ORB_WIDTH = 380.dp
private val ORB_HEIGHT = 56.dp
private val ORB_MARGIN_TOP = 12.dp
private val PANEL_TYPE = 52.dp
private val PANEL_CONFIRM = 88.dp

/** Color del punto de estado (spec §3.2). */
internal fun stateColor(state: LiveState): Color = when (state) {
    LiveState.LISTENING -> StateGreen
    LiveState.THINKING -> StateViolet
    LiveState.SPEAKING -> StateBlue
    LiveState.ACTING -> StateOrange
    LiveState.USER_HAS_CONTROL -> StateGrey
    LiveState.CONFIRMING -> StateYellow
    LiveState.ERROR -> StateRed
    LiveState.CONNECTING, LiveState.OFF -> StateGrey
}

/** Lo que dice el indicador: lo que hace el agente, o el estado si no hay más detalle. */
internal fun orbLabel(ui: LiveUi): String = when (ui.state) {
    LiveState.CONNECTING -> "Conectando…"
    LiveState.LISTENING -> ui.userText.ifBlank { "Te escucho" }
    LiveState.THINKING -> ui.userText.ifBlank { "Pensando…" }
    LiveState.SPEAKING -> ui.modelText.ifBlank { "Hablando…" }
    LiveState.ACTING -> ui.status.ifBlank { "Haciéndolo…" }
    LiveState.USER_HAS_CONTROL -> "Tu turno: estás usando la PC"
    LiveState.CONFIRMING -> "Esperando tu respuesta"
    LiveState.ERROR -> ui.status.ifBlank { "Algo falló" }
    LiveState.OFF -> ""
}

internal fun clock(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)

/** "quedan 12 min" (redondeado hacia arriba); null si no hay límite. */
internal fun remainingLabel(seconds: Long?): String? =
    seconds?.takeIf { it < Long.MAX_VALUE / 2 }?.let { "quedan ${(it + 59) / 60} min" }

/**
 * El indicador del modo en vivo: una píldora arriba al centro, siempre visible. No toma el foco
 * (para no sacarle el teclado al programa donde trabaja el agente) salvo mientras se escribe.
 */
@Composable
fun LiveOrb(ui: LiveUi, controller: AssistantController) {
    var typing by remember { mutableStateOf(false) }
    val confirming = ui.confirmQuestion != null
    val panel = when {
        confirming -> PANEL_CONFIRM
        typing -> PANEL_TYPE
        else -> 0.dp
    }
    val state = rememberWindowState(
        position = WindowPosition.Aligned(Alignment.TopCenter),
        size = DpSize(ORB_WIDTH, ORB_MARGIN_TOP + ORB_HEIGHT + panel),
    )
    LaunchedEffect(panel) { state.size = DpSize(ORB_WIDTH, ORB_MARGIN_TOP + ORB_HEIGHT + panel) }
    Window(
        onCloseRequest = { controller.toggleLive() },
        state = state,
        title = Texts.TRAY_LIVE,
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = typing && !confirming,
    ) {
        // Al cerrar la cajita, la ventana suelta el foco enseguida para no tapar el teclado del agente.
        LaunchedEffect(typing) {
            if (!typing) {
                window.focusableWindowState = false
                if (window.isFocused) {
                    window.isVisible = false
                    window.isVisible = true
                }
            }
        }
        XiaTheme {
            Box(Modifier.fillMaxSize().padding(top = ORB_MARGIN_TOP)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(OrbBackground.copy(alpha = 0.95f), RoundedCornerShape(if (panel > 0.dp) 20.dp else 28.dp)),
                ) {
                    OrbRow(
                        ui,
                        typing = typing,
                        onTyping = { typing = !typing },
                        onMute = { controller.live.setMuted(!ui.muted) },
                        onStop = { typing = false; controller.toggleLive() },
                    )
                    when {
                        confirming -> ConfirmPanel(ui.confirmQuestion.orEmpty(), controller)
                        typing -> OrbTypeBox(onSubmit = { text -> typing = false; controller.live.sendText(text) }, onCancel = { typing = false })
                    }
                }
            }
        }
    }
}

@Composable
private fun OrbRow(ui: LiveUi, typing: Boolean, onTyping: () -> Unit, onMute: () -> Unit, onStop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(ORB_HEIGHT).padding(start = 18.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StateDot(ui.state)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            Text(
                orbLabel(ui),
                color = OrbText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ui.sharingScreen) {
                    Box(Modifier.size(6.dp).background(StateRed, CircleShape))
                    Spacer(Modifier.width(4.dp))
                    Text("Pantalla", color = StateRed, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(8.dp))
                }
                val meta = listOfNotNull(clock(ui.elapsedSeconds), remainingLabel(ui.remainingSeconds)).joinToString(" · ")
                Text(meta, color = OrbMuted, fontSize = 10.sp, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                LevelMeter(if (ui.muted) 0f else ui.level, Modifier.weight(1f))
            }
        }
        OrbButton("✎", active = typing, onClick = onTyping)
        OrbButton(if (ui.muted) "Mudo" else "Mic", active = ui.muted, onClick = onMute, danger = ui.muted)
        OrbButton("■", active = false, onClick = onStop, danger = true)
    }
}

/** Punto de estado; late suave mientras escucha o piensa. */
@Composable
private fun StateDot(state: LiveState) {
    val pulse = rememberInfiniteTransition()
    val alpha by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (state == LiveState.LISTENING || state == LiveState.THINKING || state == LiveState.CONNECTING) 0.35f else 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
    )
    Box(Modifier.size(14.dp).alpha(alpha).background(stateColor(state), CircleShape))
}

/** Barrita con el volumen del micrófono (0 a 1). */
@Composable
private fun LevelMeter(level: Float, modifier: Modifier) {
    // El volumen de la voz normal ronda 0,05–0,3: se amplifica para que se vea.
    val shown = (level * 4f).coerceIn(0f, 1f)
    Box(modifier.height(4.dp).background(Color.White.copy(alpha = 0.12f), CircleShape)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(shown).background(StateGreen, CircleShape))
    }
}

@Composable
private fun OrbButton(text: String, active: Boolean, onClick: () -> Unit, danger: Boolean = false) {
    val color = when {
        danger -> StateRed
        active -> StateGreen
        else -> OrbText
    }
    Box(
        Modifier.height(32.dp).padding(horizontal = 2.dp)
            .background(if (active) Color.White.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ConfirmPanel(question: String, controller: AssistantController) {
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 10.dp)) {
        Text(question, color = OrbText, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.height(30.dp).background(StateGreen, RoundedCornerShape(15.dp))
                    .clickable { controller.answerLiveConfirmation(true) }.padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text("Sí", color = Color(0xFF0B0B0C), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            Box(
                Modifier.height(30.dp).background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(15.dp))
                    .clickable { controller.answerLiveConfirmation(false) }.padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text("No", color = OrbText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            Text("o decí «sí» / «no»", color = OrbMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun OrbTypeBox(onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf("") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("Escribile algo y apretá Enter", fontSize = 12.sp) },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = OrbText),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = StateViolet,
            unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
            focusedPlaceholderColor = OrbMuted,
            unfocusedPlaceholderColor = OrbMuted,
            cursorColor = OrbText,
        ),
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 8.dp).onKeyEvent { event ->
            when {
                event.type == KeyEventType.KeyUp && event.key == Key.Enter && text.isNotBlank() -> {
                    onSubmit(text.trim())
                    text = ""
                    true
                }
                event.type == KeyEventType.KeyUp && event.key == Key.Escape -> {
                    onCancel()
                    true
                }
                else -> false
            }
        },
    )
}
