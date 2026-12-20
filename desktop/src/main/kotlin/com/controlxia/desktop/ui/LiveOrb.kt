package com.controlxia.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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

private val OrbBackground = Color(0xFF000000)
private val OrbText = Color(0xFFFFFFFF)
private val OrbMuted = Color(0xFF8E8E93)

private val StateGreen = Color(0xFFD9F84A)
private val StateViolet = Color(0xFFB79CFF)
private val StateBlue = Color(0xFF7FD4FF)
private val StateOrange = Color(0xFFFFB86B)
private val StateGrey = Color(0xFF9E9E9E)
private val StateYellow = Color(0xFFFFD54F)
private val StateRed = Color(0xFFFF6B60)

private val ORB_WIDTH = 400.dp
private val ORB_HEIGHT = 60.dp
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
    LiveState.LISTENING -> ui.status.ifBlank { ui.userText.ifBlank { "Te escucho" } }
    LiveState.THINKING -> ui.status.ifBlank { ui.userText.ifBlank { "Pensando…" } }
    LiveState.SPEAKING -> ui.modelText.ifBlank { "Hablando…" }
    LiveState.ACTING -> ui.status.ifBlank { "Haciéndolo…" }
    LiveState.USER_HAS_CONTROL -> "Tu turno: estás usando la PC"
    LiveState.CONFIRMING -> "Esperando tu respuesta"
    LiveState.ERROR -> ui.status.ifBlank { "Algo falló" }
    LiveState.OFF -> ""
}

internal fun orbMood(state: LiveState): OrbMood = when (state) {
    LiveState.LISTENING -> OrbMood.LISTENING
    LiveState.THINKING, LiveState.CONNECTING -> OrbMood.THINKING
    LiveState.SPEAKING -> OrbMood.SPEAKING
    LiveState.ACTING -> OrbMood.ACTING
    LiveState.USER_HAS_CONTROL, LiveState.CONFIRMING -> OrbMood.WAITING
    LiveState.ERROR -> OrbMood.ERROR
    LiveState.OFF -> OrbMood.IDLE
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
        onCloseRequest = { controller.stopLive() },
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
            Box(Modifier.fillMaxSize().padding(top = ORB_MARGIN_TOP), contentAlignment = Alignment.TopCenter) {
                // Entra como la isla de iOS: crece desde un poco más chica, con un resorte suave.
                val shown = remember { MutableTransitionState(false) }.apply { targetState = true }
                AnimatedVisibility(visibleState = shown, enter = Motion.popIn) {
                    val radius by animateDpAsState(if (panel > 0.dp) 24.dp else 30.dp, Motion.settle())
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(OrbBackground.copy(alpha = 0.97f), RoundedCornerShape(radius))
                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(radius))
                            .animateContentSize(Motion.settle()),
                    ) {
                        OrbRow(
                            ui,
                            typing = typing,
                            onTyping = { typing = !typing },
                            onMute = { controller.live.setMuted(!ui.muted) },
                            onStop = { typing = false; controller.stopLive() },
                        )
                        AnimatedVisibility(
                            confirming,
                            enter = expandVertically(Motion.settle()) + fadeIn(Motion.enter()),
                            exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
                        ) {
                            ConfirmPanel(ui.confirmQuestion.orEmpty(), controller)
                        }
                        AnimatedVisibility(
                            typing && !confirming,
                            enter = expandVertically(Motion.settle()) + fadeIn(Motion.enter()),
                            exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
                        ) {
                            OrbTypeBox(onSubmit = { text -> typing = false; controller.live.sendText(text) }, onCancel = { typing = false })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrbRow(ui: LiveUi, typing: Boolean, onTyping: () -> Unit, onMute: () -> Unit, onStop: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(ORB_HEIGHT).padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VoiceOrb(orbMood(ui.state), stateColor(ui.state), level = if (ui.muted) 0f else ui.level, size = 34.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            // El texto cambia con cada palabra: solo se anima cuando cambia el estado.
            AnimatedContent(targetState = ui.state, transitionSpec = Motion.textChange(), contentAlignment = Alignment.CenterStart) { st ->
                Text(
                    orbLabel(ui.copy(state = st)),
                    color = OrbText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ui.sharingScreen) {
                    RecDot()
                    Spacer(Modifier.width(8.dp))
                }
                val meta = listOfNotNull(clock(ui.elapsedSeconds), remainingLabel(ui.remainingSeconds)).joinToString(" · ")
                Text(meta, color = OrbMuted, fontSize = 10.sp, maxLines = 1)
                AnimatedContent(
                    targetState = ui.lastAction to ui.lastActionOk,
                    transitionSpec = Motion.textChange(),
                    modifier = Modifier.weight(1f),
                ) { (action, ok) ->
                    if (action.isNotBlank()) {
                        Text(
                            "  ${if (ok) "✓" else "✕"} $action",
                            color = if (ok) StateGreen else StateRed,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        OrbButton("✎", active = typing, onClick = onTyping)
        OrbButton(if (ui.muted) "Mudo" else "Mic", active = ui.muted, onClick = onMute, danger = ui.muted)
        OrbButton("■", active = false, onClick = onStop, danger = true)
    }
}

/** "Pantalla" con un punto rojo que late, como el indicador de grabación de iOS. */
@Composable
private fun RecDot() {
    val pulse = rememberInfiniteTransition()
    val alpha by pulse.animateFloat(1f, 0.35f, infiniteRepeatable(tween(900, easing = Motion.Ease), RepeatMode.Reverse))
    Box(Modifier.size(6.dp).alpha(alpha).background(StateRed, CircleShape))
    Spacer(Modifier.width(4.dp))
    Text("Pantalla", color = StateRed, fontSize = 10.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun OrbButton(text: String, active: Boolean, onClick: () -> Unit, danger: Boolean = false) {
    val color = when {
        danger -> StateRed
        active -> StateGreen
        else -> OrbText
    }
    val fill by animateColorAsState(if (active) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f), Motion.settle())
    val ink by animateColorAsState(color, Motion.settle())
    Box(
        Modifier.height(34.dp).padding(horizontal = 2.dp)
            .tappable(pressed = 0.88f, onClick = onClick)
            .background(fill, RoundedCornerShape(17.dp))
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ConfirmPanel(question: String, controller: AssistantController) {
    Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 10.dp)) {
        Text(question, color = OrbText, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.height(32.dp).tappable(pressed = 0.92f) { controller.answerLiveConfirmation(true) }
                    .background(Color(0xFFF5F4EF), RoundedCornerShape(16.dp)).padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) { Text("Sí", color = Color(0xFF0B0B0C), fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            Box(
                Modifier.height(32.dp).tappable(pressed = 0.92f) { controller.answerLiveConfirmation(false) }
                    .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp)).padding(horizontal = 20.dp),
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
