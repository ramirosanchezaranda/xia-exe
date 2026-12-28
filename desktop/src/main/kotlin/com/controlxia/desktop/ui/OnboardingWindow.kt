package com.controlxia.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.controlxia.brain.llm.LlmProviderType
import java.awt.Desktop
import java.net.URI

/**
 * Asistente de primera vez (RF-22): nombre, cerebro (clave y prueba),
 * reconocimiento de voz y micrófono, palabra de activación.
 */
@Composable
fun OnboardingWindow(app: AppContext, onDone: () -> Unit, onClose: () -> Unit) {
    val state = rememberWindowState(size = DpSize(720.dp, 680.dp), position = WindowPosition.Aligned(Alignment.Center))
    var step by remember { mutableStateOf(0) }
    val steps = listOf("Bienvenida", "Cerebro", "Micrófono y voz", "Activación")

    EterWindow(Texts.ONBOARDING_TITLE, state, onClose, minSize = DpSize(600.dp, 520.dp)) {
        run {
            Surface(Modifier.fillMaxSize(), color = Paper) {
                Column(Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, bottom = 32.dp, top = TitleBarHeight)) {
                    StepProgress(step, steps.size)
                    AnimatedContent(
                        targetState = step,
                        transitionSpec = { Motion.stepChange(forward = targetState > initialState) },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) { shown ->
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 12.dp)) {
                            Text(
                                "Paso ${shown + 1} de ${steps.size} · ${steps[shown]}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Muted,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                            when (shown) {
                                0 -> WelcomeStep(app)
                                1 -> BrainStep(app)
                                2 -> VoiceStep(app)
                                else -> WakeStep(app)
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (step > 0) OutlinedButton(onClick = { step-- }) { Text(Texts.BACK) }
                        Spacer(Modifier.weight(1f))
                        if (step < steps.lastIndex) {
                            Button(onClick = { step++ }) { Text(Texts.NEXT) }
                        } else {
                            Button(onClick = {
                                app.settings.update { it.copy(onboardingDone = true) }
                                onDone()
                            }) { Text(Texts.FINISH) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep(app: AppContext) {
    val s by app.settings.state.collectAsState()
    // La marca grande, fina y espaciada, como la pantalla de inicio de la referencia.
    Text(
        s.agentName.ifBlank { "Xia" }.toList().joinToString(" "),
        style = MaterialTheme.typography.displaySmall,
        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp).appear(distance = 24),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    Text("Hola. Vamos a dejar listo tu asistente.", style = MaterialTheme.typography.headlineMedium)
    VSpace(12)
    Text(
        "Vive en la bandeja del sistema, escucha una palabra de activación y hace cosas en la PC: " +
            "abrir programas, buscar en internet, manejar el volumen, poner temporizadores y, si lo " +
            "permitís, usar el mouse y el teclado. Las acciones riesgosas siempre piden confirmación.",
        style = MaterialTheme.typography.bodyLarge,
    )
    SectionLabel("¿Cómo se va a llamar?")
    OutlinedTextField(
        value = s.agentName,
        onValueChange = { name ->
            app.settings.update { it.copy(agentName = name, wake = it.wake.copy(voskPhrase = name.lowercase())) }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun BrainStep(app: AppContext) {
    val s by app.settings.state.collectAsState()
    Text("Elegí el cerebro", style = MaterialTheme.typography.headlineMedium)
    Hint("Es el modelo de lenguaje que entiende tus pedidos. Podés cambiarlo cuando quieras sin reiniciar.")
    VSpace()
    Dropdown(
        label = "Proveedor",
        options = LlmProviderType.values().toList(),
        selected = s.llm.active,
        display = { it.displayName },
        onSelect = { v -> app.settings.update { it.copy(llm = it.llm.copy(active = v)) } },
    )
    ProviderEditor(app, s.llm.active)
    Hint("¿Querés empezar gratis? Groq, OpenRouter y Gemini dan clave gratis. ¿Sin internet? Ollama corre el modelo en tu PC.")
}

@Composable
private fun VoiceStep(app: AppContext) {
    Text("Micrófono y reconocimiento de voz", style = MaterialTheme.typography.headlineMedium)
    Hint("Windows tiene que dejar que las apps de escritorio usen el micrófono.")
    OutlinedButton(
        onClick = { runCatching { Desktop.getDesktop().browse(URI("ms-settings:privacy-microphone")) } },
        modifier = Modifier.padding(top = 8.dp),
    ) { Text("Abrir permisos de micrófono de Windows") }
    VoskModelCard(app)
    SectionLabel("Voz del asistente")
    Hint("Podés elegir la voz, el tono y la velocidad después, en Configuración › Voz.")
}

@Composable
private fun WakeStep(app: AppContext) {
    val s by app.settings.state.collectAsState()
    Text("Cómo lo llamás", style = MaterialTheme.typography.headlineMedium)
    WakeWordEditor(app)
    SectionLabel("Atajo de teclado")
    Text("También podés abrirlo con ${s.hotkey} desde cualquier programa.", style = MaterialTheme.typography.bodyMedium)
}

/** Una rayita por paso; la del paso actual se estira y se ilumina (como los puntos de páginas de iOS). */
@Composable
private fun StepProgress(step: Int, count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 8.dp)) {
        repeat(count) { i ->
            val width by animateDpAsState(if (i == step) 28.dp else 8.dp, Motion.lively())
            val color by animateColorAsState(if (i <= step) Ink else Hairline, Motion.settle())
            Box(Modifier.width(width).height(4.dp).background(color, RoundedCornerShape(50)))
        }
    }
}
