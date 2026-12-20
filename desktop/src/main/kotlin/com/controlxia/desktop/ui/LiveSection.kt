package com.controlxia.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.controlxia.brain.live.LiveProvider
import com.controlxia.windows.actions.MouseSpeed
import com.controlxia.windows.config.OverlayStyle
import com.controlxia.windows.config.AgentMode
import com.controlxia.windows.config.SecretStore
import com.controlxia.windows.config.SttEngine
import com.controlxia.windows.overlay.parseHexColor

/** Configuración del modo en vivo (spec §6): servicio, voz, atajo, límites y colores de la pizarra. */
@Composable
fun LiveSection(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val live = s.live

    Hint(
        "Hablás de corrido con ${s.agentName} mientras mira tu pantalla y usa la PC. " +
            "Se prende con ${live.hotkey}, diciendo «modo en vivo» o desde el menú de la bandeja.",
    )

    SectionLabel("Servicio")
    Dropdown(
        label = "Proveedor",
        options = LiveProvider.values().toList(),
        selected = live.provider,
        display = { it.displayName },
        onSelect = { p ->
            // El modelo y la voz son de cada proveedor: se vuelve a los de por defecto.
            app.settings.update { it.copy(live = it.live.copy(provider = p, model = "", voice = "")) }
        },
    )
    if (live.provider == LiveProvider.CASCADE) {
        Hint(
            "Usa el cerebro de Configuración → Cerebro (Groq, Ollama, OpenRouter o el que elijas), entiende con el " +
                "Whisper de Configuración → Voz y contesta con la voz de Windows. Tarda un poco más que Gemini Live, " +
                "no tiene tope de minutos y ve la pantalla solo si el modelo acepta imágenes.",
        )
        val brain = s.llm.active
        val whisperReady = s.stt.engine != SttEngine.VOSK
        Text(
            "Cerebro: ${brain.displayName} · Transcripción: ${if (whisperReady) "Whisper" else "falta elegir Whisper"}",
            style = MaterialTheme.typography.bodyMedium,
            color = if (whisperReady) Green else Warn,
        )
    } else {
        VSpace()
        OutlinedTextField(
            value = live.model,
            onValueChange = { v -> app.settings.update { it.copy(live = it.live.copy(model = v.trim())) } },
            label = { Text("Modelo (vacío = ${live.provider.models.first()})") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Sugeridos:", style = MaterialTheme.typography.bodySmall, color = Muted)
            live.provider.models.forEach { model ->
                TextButton(onClick = { app.settings.update { it.copy(live = it.live.copy(model = model)) } }) { Text(model) }
            }
        }
        Dropdown(
            label = "Voz",
            options = live.provider.voices,
            selected = live.voiceOrDefault(),
            display = { it },
            onSelect = { v -> app.settings.update { it.copy(live = it.live.copy(voice = v)) } },
        )

        ApiKeyRow(app, live.provider)
    }

    SectionLabel("Atajo")
    OutlinedTextField(
        value = live.hotkey,
        onValueChange = { v -> app.settings.update { it.copy(live = it.live.copy(hotkey = v)) } },
        label = { Text("Combinación global, ej. Ctrl+Alt+Space") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Hint("Prende y apaga el modo en vivo. Esc dos veces seguidas también lo corta.")

    SectionLabel("Pantalla y mouse")
    SwitchRow(
        "Mandar la pantalla",
        "Sin esto el agente no ve lo que hacés ni puede manejar el mouse con precisión. El indicador avisa cuándo se comparte.",
        live.sendScreen,
    ) { v -> app.settings.update { it.copy(live = it.live.copy(sendScreen = v)) } }
    SwitchRow(
        "Clics solo cerca de botones",
        "En vivo, un clic por coordenadas tiene que caer cerca de un botón, campo o enlace. Evita que una coordenada mal leída toque cualquier cosa. En juegos y dibujos no aplica.",
        live.strictTargets,
    ) { v -> app.settings.update { it.copy(live = it.live.copy(strictTargets = v)) } }
    VSpace()
    Dropdown(
        label = "Cómo trabaja el agente",
        options = AgentMode.values().toList(),
        selected = s.agentMode,
        display = { it.displayName },
        onSelect = { v -> app.settings.update { it.copy(agentMode = v) } },
    )
    Hint("También por voz: «modo guía», «modo prueba» y «modo normal».")
    if (s.agentMode != AgentMode.ACT) {
        Hint("Ojo: en este modo el agente no hace las acciones (no abre ni toca nada). Para que actúe, elegí la primera opción o decí «modo normal».", Warn)
    }
    VSpace()
    Dropdown(
        label = "Velocidad del mouse",
        options = MouseSpeed.values().toList(),
        selected = s.mouseSpeed,
        display = { "${it.displayName} (${it.durationMs} ms)" },
        onSelect = { v -> app.settings.update { it.copy(mouseSpeed = v) } },
    )
    LabeledSlider(
        "Esperar después de que uso la PC",
        (live.resumeAfterMs / 100).toInt(), 5..50,
        valueLabel = { "%.1f s".format(it / 10.0) },
    ) { v -> app.settings.update { it.copy(live = it.live.copy(resumeAfterMs = v * 100L)) } }
    Hint("Si movés el mouse o tocás una tecla, el agente espera este tiempo antes de seguir.")

    SectionLabel("Uso y límites")
    LabeledSlider(
        "Límite diario",
        live.dailyMinutes / 5, 0..48,
        valueLabel = { if (it == 0) "Sin límite" else "${it * 5} min" },
    ) { v -> app.settings.update { it.copy(live = it.live.copy(dailyMinutes = v * 5)) } }
    val used = remember(live.dailyMinutes) { app.controller.liveUsage.usedTodaySeconds() / 60 }
    Hint(
        if (live.provider == LiveProvider.CASCADE) "Con «Groq o modelo local» no hay tope: no se cobra por minuto de audio."
        else "Hoy usaste $used min. El audio en vivo se cobra por minuto en el servicio que elijas.",
    )
    LabeledSlider(
        "Umbral para interrumpir con parlantes",
        live.bargeInLevel / 100, 5..60,
        valueLabel = { (it * 100).toString() },
    ) { v -> app.settings.update { it.copy(live = it.live.copy(bargeInLevel = v * 100)) } }
    Hint("Con parlantes, tenés que hablar más fuerte que este nivel para cortar al agente. Con auriculares se puede bajar.")

    SectionLabel("Colores de la pizarra")
    ColorField("Fondo", s.overlay.background) { v -> app.settings.update { it.copy(overlay = it.overlay.copy(background = v)) } }
    ColorField("Texto", s.overlay.text) { v -> app.settings.update { it.copy(overlay = it.overlay.copy(text = v)) } }
    ColorField("Acento", s.overlay.accent) { v -> app.settings.update { it.copy(overlay = it.overlay.copy(accent = v)) } }
    Hint("Formato #RRGGBB. Si un color no es válido se usa el de por defecto.")
    TextButton(onClick = { app.settings.update { it.copy(overlay = OverlayStyle()) } }) { Text("Volver a los colores de siempre") }

    SectionLabel("Instrucciones personalizadas")
    OutlinedTextField(
        value = s.customInstructions,
        onValueChange = { v -> app.settings.update { it.copy(customInstructions = v) } },
        label = { Text("Cómo querés que se comporte") },
        minLines = 3,
        maxLines = 8,
        modifier = Modifier.fillMaxWidth(),
    )
    Hint("Se suman al comportamiento del agente, también en el modo normal. Ej.: «Tratame de vos y hablá corto».")

    SectionLabel("Lo aprendido de los programas")
    Hint("Cuando el agente aprende dónde está algo o un atajo de un programa, lo anota para la próxima vez. Quedan en tu PC.")
    ForgetNotesButton(app)
}

/** Borrar todas las notas de los programas, con una confirmación. */
@Composable
private fun ForgetNotesButton(app: AppContext) {
    var confirming by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (confirming) {
            Text("¿Borrar todo lo aprendido?", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { app.controller.clearAppNotes(); confirming = false; done = true }) { Text("Sí, borrar") }
            TextButton(onClick = { confirming = false }) { Text(Texts.NO) }
        } else {
            OutlinedButton(onClick = { confirming = true; done = false }) { Text("Borrar lo aprendido (programas y tareas)") }
            if (done) Text("  Listo", style = MaterialTheme.typography.bodySmall, color = Green)
        }
    }
}

/** La clave se reutiliza de la del proveedor en Cerebro (LLM): acá solo se muestra y se puede cargar si falta. */
@Composable
private fun ApiKeyRow(app: AppContext, provider: LiveProvider) {
    val keyFrom = provider.keyFrom ?: return
    val keyName = SecretStore.llmKey(keyFrom)
    var version by remember(provider) { mutableStateOf(0) }
    val present = remember(provider, version) { app.secrets.get(keyName).isNotBlank() }
    SectionLabel("Clave")
    Text(
        if (present) "Se usa la clave de ${keyFrom.displayName} que ya cargaste." else "Falta la clave de ${keyFrom.displayName}.",
        style = MaterialTheme.typography.bodyMedium,
        color = if (present) Green else Warn,
    )
    if (!present) {
        SecretField("Clave de ${keyFrom.displayName}", "") { v ->
            app.secrets.set(keyName, v)
            version++
        }
        Hint("Se guarda en el Administrador de credenciales de Windows, igual que las demás.")
    }
}

@Composable
private fun ColorField(label: String, value: String, onChange: (String) -> Unit) {
    val parsed = parseHexColor(value)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { onChange(it.trim()) },
            label = { Text(label) },
            singleLine = true,
            isError = parsed == null,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier.size(36.dp)
                .background(parsed?.let { Color(it.toInt()) } ?: Color.Transparent, RoundedCornerShape(4.dp))
                .border(1.dp, Hairline, RoundedCornerShape(4.dp)),
        )
    }
}
