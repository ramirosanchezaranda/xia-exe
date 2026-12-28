package com.controlxia.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.controlxia.brain.llm.LlmDiagnostics
import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.brain.llm.ModelCapabilities
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.windows.config.AppPaths
import com.controlxia.windows.config.groupConversations
import com.controlxia.windows.config.SecretStore
import com.controlxia.windows.config.SttEngine
import com.controlxia.windows.config.WakeEngineType
import com.controlxia.windows.voice.WhisperModel
import com.controlxia.windows.voice.WhisperModels
import com.controlxia.windows.voice.PorcupineWakeWord
import com.controlxia.windows.voice.VoiceInfo
import com.controlxia.windows.voice.VoskModels
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import java.awt.Desktop
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// ------------------------------------------------------------------ Asistente

@Composable
fun AssistantSection(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val ui by app.controller.ui.collectAsState()

    SectionLabel("Nombre")
    OutlinedTextField(
        value = s.agentName,
        onValueChange = { name ->
            app.settings.update {
                // Si la frase de Vosk era el nombre, la acompaña.
                val phrase = if (it.wake.voskPhrase.equals(it.agentName, ignoreCase = true)) name.lowercase() else it.wake.voskPhrase
                it.copy(agentName = name, wake = it.wake.copy(voskPhrase = phrase))
            }
        },
        label = { Text("Cómo se llama el asistente") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    WakeWordEditor(app)

    SectionLabel("Apariencia")
    Row(horizontalArrangement = RowSpacing) {
        listOf("system" to "Como Windows", "light" to "Claro", "dark" to "Oscuro").forEach { (id, label) ->
            Chip(label, selected = s.appearance == id) { app.settings.update { it.copy(appearance = id) } }
        }
    }
    Hint("El notch, el orbe y la pizarra quedan siempre oscuros para leerse sobre cualquier ventana.")

    SectionLabel("Estado")
    Text(ui.wakeStatus.ifBlank { "—" }, style = MaterialTheme.typography.bodyMedium)

    SectionLabel("Atajo de teclado")
    OutlinedTextField(
        value = s.hotkey,
        onValueChange = { v -> app.settings.update { it.copy(hotkey = v) } },
        label = { Text("Combinación global, ej. Ctrl+Alt+X") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Hint("Abre el asistente desde cualquier programa (RF-04).")

    SectionLabel("Conversación")
    SwitchRow(
        "Modo conversación",
        "Después de responder sigue escuchando, sin repetir la palabra de activación. Decí «listo» o «gracias» para terminar.",
        s.conversationMode,
    ) { v -> app.settings.update { it.copy(conversationMode = v) } }
    if (s.conversationMode) {
        LabeledSlider("Silencio que cierra la conversación", s.followUpSeconds, 4..15, valueLabel = { "$it s" }) { v ->
            app.settings.update { it.copy(followUpSeconds = v) }
        }
    }

    Hairline()
    SwitchRow("Pausar la escucha", "Con la escucha pausada no se procesa audio del micrófono.", s.listeningPaused) {
        app.controller.setPaused(it)
    }
    SwitchRow("Arrancar con Windows", "Queda en la bandeja del sistema al iniciar sesión.", s.autostart) { v ->
        app.settings.update { it.copy(autostart = v) }
    }
}

/** Motor de palabra de activación y modelo de voz. Se reusa en el asistente de primera vez. */
@Composable
fun WakeWordEditor(app: AppContext) {
    val s by app.settings.state.collectAsState()

    SectionLabel("Palabra de activación")
    WakeEngineType.values().forEach { type ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = s.wake.engine == type, onClick = {
                app.settings.update { it.copy(wake = it.wake.copy(engine = type)) }
            })
            Text(type.displayName, style = MaterialTheme.typography.bodyMedium)
        }
    }

    when (s.wake.engine) {
        WakeEngineType.VOSK -> {
            OutlinedTextField(
                value = s.wake.voskPhrase,
                onValueChange = { v -> app.settings.update { it.copy(wake = it.wake.copy(voskPhrase = v)) } },
                label = { Text("Frase que activa (ej. xia)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Hint("Vosk escucha solo esa frase, sin internet. Funciona con cualquier nombre.")
        }
        WakeEngineType.PORCUPINE -> {
            VSpace()
            SecretField("AccessKey de Picovoice", app.secrets.get(SecretStore.PORCUPINE_ACCESS_KEY)) {
                app.secrets.set(SecretStore.PORCUPINE_ACCESS_KEY, it)
                app.controller.reloadVoice()
            }
            Hint("Gratis en console.picovoice.ai. Es el mismo que usa la app de Android.")
            VSpace()
            Dropdown(
                label = "Palabra de fábrica (en inglés)",
                options = PorcupineWakeWord.builtInKeywords,
                selected = s.wake.porcupineKeyword,
                display = { it.lowercase().replace('_', ' ') },
                onSelect = { v -> app.settings.update { it.copy(wake = it.wake.copy(porcupineKeyword = v)) } },
            )
            VSpace()
            FileField("Modelo propio .ppn para Windows (opcional)", s.wake.customKeywordPath, listOf(".ppn")) { v ->
                app.settings.update { it.copy(wake = it.wake.copy(customKeywordPath = v)) }
            }
            FileField("Modelo de idioma .pv (para un .ppn en español)", s.wake.porcupineModelPath, listOf(".pv")) { v ->
                app.settings.update { it.copy(wake = it.wake.copy(porcupineModelPath = v)) }
            }
            Hint("Los .ppn son por plataforma: el de Android no sirve, hay que descargar el de Windows. Ver docs/PALABRA_PROPIA.md.")
            LabeledSlider(
                label = "Sensibilidad",
                value = (s.wake.sensitivity * 10).toInt(),
                range = 0..10,
                valueLabel = { "${it * 10} %" },
            ) { v -> app.settings.update { it.copy(wake = it.wake.copy(sensitivity = v / 10f)) } }
            Hint("Más alta detecta mejor pero se activa sola con más facilidad (música, videollamadas).")
        }
        WakeEngineType.NONE -> Hint("Se activa solo con el atajo de teclado.")
    }

    VoskModelCard(app)
}

@Composable
fun VoskModelCard(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var installedTick by remember { mutableStateOf(0) }
    val dir = VoskModels.resolveDir(s.voskModelPath)
    val installed = remember(dir, installedTick) { VoskModels.isInstalled(dir) }

    SectionLabel("Reconocimiento de voz (Vosk, sin internet)")
    if (installed) {
        Text("Modelo instalado en ${dir.absolutePath}", style = MaterialTheme.typography.bodySmall)
    } else {
        Text("Falta el modelo en español (~40 MB, se descarga una sola vez).", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = RowSpacing, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Button(enabled = progress == null, onClick = {
                error = null
                progress = 0f
                scope.launch {
                    runCatching { VoskModels.download { p -> progress = p } }
                        .onSuccess {
                            installedTick++
                            app.controller.reloadVoice()
                        }
                        .onFailure { error = "No se pudo descargar: ${it.message}" }
                    progress = null
                }
            }) { Text("Descargar modelo") }
            TextButton(onClick = {
                pickFile("Carpeta del modelo (elegí cualquier archivo adentro)", emptyList())?.let { path ->
                    val folder = java.io.File(path).parentFile
                    val root = if (VoskModels.isInstalled(folder)) folder else folder.parentFile
                    app.settings.update { it.copy(voskModelPath = root.absolutePath) }
                }
            }) { Text("Usar otro modelo…") }
        }
        progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
        error?.let { Hint(it, Warn) }
    }
}

// ------------------------------------------------------------------- Cerebro

@Composable
fun LlmSection(app: AppContext) {
    val s by app.settings.state.collectAsState()

    SectionLabel("Proveedor principal")
    Dropdown(
        label = "Se usa para entender los pedidos",
        options = LlmProviderType.values().toList(),
        selected = s.llm.active,
        display = { it.displayName },
        onSelect = { v -> app.settings.update { it.copy(llm = it.llm.copy(active = v)) } },
    )
    ProviderEditor(app, s.llm.active)

    Hairline()
    SectionLabel("Respaldo")
    val fallbackOptions = listOf<LlmProviderType?>(null) + LlmProviderType.values().filter { it != s.llm.active }
    Dropdown(
        label = "Si el principal falla, se usa este",
        options = fallbackOptions,
        selected = s.llm.fallback,
        display = { it?.displayName ?: "Sin respaldo" },
        onSelect = { v -> app.settings.update { it.copy(llm = it.llm.copy(fallback = v)) } },
    )
    s.llm.fallback?.let { ProviderEditor(app, it) }

    Hairline()
    SectionLabel("Modelo para controlar la pantalla (opcional)")
    Dropdown(
        label = "Para dibujar, arrastrar y jugar conviene uno con visión y computer use",
        options = listOf<LlmProviderType?>(null) + LlmProviderType.values().toList(),
        selected = s.llm.screenProvider,
        display = { it?.displayName ?: "El mismo de siempre" },
        onSelect = { v -> app.settings.update { it.copy(llm = it.llm.copy(screenProvider = v)) } },
    )
    s.llm.screenProvider?.let { type ->
        OutlinedTextField(
            value = s.llm.screenModel,
            onValueChange = { v -> app.settings.update { it.copy(llm = it.llm.copy(screenModel = v.trim())) } },
            label = { Text("Modelo") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            type.suggestedModels.take(4).forEach { m ->
                TextButton(onClick = { app.settings.update { it.copy(llm = it.llm.copy(screenModel = m)) } }) {
                    Text(m, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        Hint(
            if (app.secrets.get(SecretStore.llmKey(type)).isBlank() && type.needsApiKey)
                "Falta la API key de ${type.displayName}: cargala arriba, en el proveedor principal o el respaldo."
            else "Usa la clave que ya cargaste para ${type.displayName}.",
        )
    }
}

/** Modelo, clave, URL y prueba de conexión de un proveedor (RF-21). */
@Composable
fun ProviderEditor(app: AppContext, type: LlmProviderType) {
    val s by app.settings.state.collectAsState()
    val p = s.llm.forType(type)
    val scope = rememberCoroutineScope()
    var testResult by remember(type) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember(type) { mutableStateOf(false) }
    var available by remember(type) { mutableStateOf<List<String>?>(null) }
    var loadingModels by remember(type) { mutableStateOf(false) }
    var filter by remember(type) { mutableStateOf("") }
    var onlyFree by remember(type) { mutableStateOf(type == LlmProviderType.OPENROUTER) }

    fun updateProvider(transform: (com.controlxia.windows.config.ProviderSettings) -> com.controlxia.windows.config.ProviderSettings) =
        app.settings.update { it.copy(llm = it.llm.copy(providers = it.llm.providers + (type to transform(it.llm.forType(type))))) }

    fun loadModels() {
        loadingModels = true
        scope.launch {
            runCatching {
                LlmDiagnostics.listModels(type, app.secrets.get(SecretStore.llmKey(type)), p.baseUrl.ifBlank { type.defaultBaseUrl.orEmpty() })
            }.onSuccess {
                available = it
                testResult = if (it.isEmpty()) false to "El proveedor no devolvió modelos." else null
            }.onFailure {
                testResult = false to (if (type == LlmProviderType.OLLAMA) "¿Está corriendo Ollama? " else "No pude traer la lista: ") + (it.message ?: it.toString())
            }
            loadingModels = false
        }
    }

    Card {
        Text(type.displayName.uppercase(), style = MaterialTheme.typography.labelSmall, color = Accent)
        type.freeNote?.let { Hint(it, Green) }
        type.keyUrl?.let { url ->
            TextButton(onClick = { runCatching { Desktop.getDesktop().browse(URI(url)) } }) { Text("Sacar la clave →") }
        }
        if (type.needsApiKey || type == LlmProviderType.OPENAI_COMPATIBLE) {
            SecretField(
                if (type.needsApiKey) "API key" else "API key (si el servicio la pide)",
                app.secrets.get(SecretStore.llmKey(type)),
            ) { app.secrets.set(SecretStore.llmKey(type), it); available = null }
            Hint("Se guarda en el Administrador de credenciales de Windows, no en un archivo.")
        }
        if (type.needsBaseUrl) {
            OutlinedTextField(
                value = p.baseUrl.ifBlank { type.defaultBaseUrl.orEmpty() },
                onValueChange = { v -> updateProvider { it.copy(baseUrl = v.trim()) } },
                label = { Text(if (type == LlmProviderType.OLLAMA) "URL de Ollama" else "URL base (compatible OpenAI)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
        }
        OutlinedTextField(
            value = p.model,
            onValueChange = { v -> updateProvider { it.copy(model = v.trim()) } },
            label = { Text("Modelo") },
            placeholder = { Text("Escribilo o elegilo de la lista") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        if (p.model.isNotBlank()) {
            Hint(
                if (ModelCapabilities.supportsVision(type, p.model)) "Este modelo ve imágenes: puede manejar la pantalla con capturas."
                else "Este modelo no ve imágenes: maneja programas por nombre de botón (screen_read).",
            )
        }
        Row(horizontalArrangement = RowSpacing, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Button(enabled = !loadingModels, onClick = ::loadModels) {
                Text(if (loadingModels) "Buscando…" else "Ver modelos disponibles")
            }
            OutlinedButton(enabled = !testing, onClick = {
                val config = app.controller.llm.resolve(type)
                if (config == null) {
                    testResult = false to (app.controller.llm.missing(type) ?: "Faltan datos")
                    return@OutlinedButton
                }
                testing = true
                scope.launch {
                    testResult = LlmDiagnostics.testConnection(config).fold(
                        onSuccess = { true to it },
                        onFailure = { false to (it.message ?: it.toString()) },
                    )
                    testing = false
                }
            }) { Text(if (testing) Texts.TESTING else Texts.TEST_CONNECTION) }
        }
        val list = available
        if (list == null && type.suggestedModels.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                type.suggestedModels.take(4).forEach { m -> Chip(m, selected = m == p.model) { updateProvider { it.copy(model = m) } } }
            }
        }
        if (list != null && list.isNotEmpty()) {
            val free = list.filter { it.endsWith(":free") }
            if (free.isNotEmpty()) {
                SwitchRow("Solo los gratis", "${free.size} de ${list.size} modelos son gratis.", onlyFree) { onlyFree = it }
            }
            if (list.size > 8) {
                OutlinedTextField(
                    value = filter, onValueChange = { filter = it },
                    label = { Text("Buscar modelo") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
            }
            val shown = list.filter { (!onlyFree || free.isEmpty() || it.endsWith(":free")) && it.contains(filter.trim(), ignoreCase = true) }
            ModelList(shown, p.model, vision = { ModelCapabilities.supportsVision(type, it) }) { m ->
                updateProvider { it.copy(model = m) }
                testResult = null
            }
        }
        if (p.model.isBlank() && list == null) Hint("Cargá la clave y tocá «Ver modelos disponibles» para elegir uno.", Amber)
        testResult?.let { (ok, msg) -> Hint(msg, if (ok) Green else Warn) }
    }
}

// ----------------------------------------------------------------------- Voz

@Composable
fun VoiceSection(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    var voices by remember { mutableStateOf<List<VoiceInfo>?>(null) }
    LaunchedEffect(Unit) { voices = app.controller.voices() }

    fun updateVoice(transform: (com.controlxia.windows.config.VoicePreferences) -> com.controlxia.windows.config.VoicePreferences) =
        app.settings.update { it.copy(voice = transform(it.voice)) }

    MicrophoneEditor(app)

    TranscriberEditor(app)

    SectionLabel("Voz de Windows")
    val list = voices
    if (list == null) {
        Text("Cargando voces…", style = MaterialTheme.typography.bodySmall)
    } else {
        val options = listOf<VoiceInfo?>(null) + list
        Dropdown(
            label = "Voz",
            options = options,
            selected = list.firstOrNull { it.name == s.voice.voiceName },
            display = { it?.let { v -> "${v.name} · ${v.gender} · ${v.language}" } ?: "Predeterminada del sistema" },
            onSelect = { v -> updateVoice { it.copy(voiceName = v?.name.orEmpty()) } },
        )
        if (list.none { it.language.contains("spa", true) || it.language.contains("españ", true) }) {
            Hint("No hay voces en español instaladas. Agregalas en Configuración de Windows › Hora e idioma › Voz.", Warn)
        }
    }

    SectionLabel("Cómo suena")
    LabeledSlider("Velocidad", s.voice.rate, -10..10) { v -> updateVoice { it.copy(rate = v) } }
    LabeledSlider("Tono", s.voice.pitch, -10..10) { v -> updateVoice { it.copy(pitch = v) } }
    LabeledSlider("Volumen", s.voice.volume, 0..100, valueLabel = { "$it %" }) { v -> updateVoice { it.copy(volume = v) } }
    Button(onClick = { scope.launch { app.controller.testVoice() } }, modifier = Modifier.padding(top = 8.dp)) {
        Text("Probar voz")
    }
}

/** Qué micrófono se usa, cuánto se amplifica y un medidor para ver que llega la voz. */
@Composable
fun MicrophoneEditor(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<String>>(emptyList()) }
    var level by remember { mutableStateOf<Float?>(null) }
    var calibrating by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { devices = withContext(Dispatchers.IO) { app.controller.micDevices() } }
    LaunchedEffect(Unit) {
        while (true) {
            level = app.controller.micLevel()
            delay(70)
        }
    }

    SectionLabel("Micrófono")
    Hint("Hablá y fijate que la barra se mueva bien. Si casi no se mueve, probá otro micrófono o subí la ganancia.")
    VSpace()
    Dropdown(
        label = "Micrófono",
        options = listOf("") + devices,
        selected = s.stt.micDevice.takeIf { it in devices }.orEmpty(),
        display = { it.ifBlank { "Predeterminado de Windows" } },
        onSelect = { app.controller.setMicDevice(it) },
    )
    MicMeter(level)
    LabeledSlider("Ganancia", s.stt.micGain.toInt().coerceIn(1, 30), 1..30, valueLabel = { "×$it" }) { v ->
        app.settings.update { it.copy(stt = it.stt.copy(micGain = v.toFloat())) }
    }
    OutlinedButton(enabled = !calibrating && level != null, onClick = {
        calibrating = true
        result = "Hablá normal durante 3 segundos…"
        scope.launch {
            result = app.controller.calibrateMic()
            calibrating = false
        }
    }) { Text(if (calibrating) "Escuchando…" else "Ajustar automáticamente") }
    result?.let { Hint(it, if (it.startsWith("Listo")) Green else Warn) }
}

/** La barra de volumen: verde cuando llega voz, gris cuando es solo ruido de fondo. */
@Composable
private fun MicMeter(level: Float?) {
    // El volumen de la voz queda muy abajo del máximo: se muestra en escala que se lea.
    val shown by androidx.compose.animation.core.animateFloatAsState(((level ?: 0f) * 8f).coerceIn(0f, 1f), Motion.lively())
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Box(Modifier.fillMaxWidth().height(8.dp).background(Raised2, RoundedCornerShape(4.dp))) {
            Box(
                Modifier.fillMaxWidth(shown).height(8.dp)
                    .background(if (shown > 0.12f) Green else Muted, RoundedCornerShape(4.dp)),
            )
        }
        Hint(if (level == null) "El micrófono está cerrado (¿la escucha está pausada?)." else if (shown > 0.12f) "Te escucho bien." else "Silencio o muy bajo.")
    }
}

/** Quién transcribe lo que decís (Whisper en la nube, local o Vosk). */
@Composable
fun TranscriberEditor(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val ui by app.controller.ui.collectAsState()
    val scope = rememberCoroutineScope()
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var installedTick by remember { mutableStateOf(0) }

    fun updateStt(transform: (com.controlxia.windows.config.SttPreferences) -> com.controlxia.windows.config.SttPreferences) =
        app.settings.update { it.copy(stt = transform(it.stt)) }

    SectionLabel("Reconocimiento de voz")
    Hint("Vosk detecta la palabra de activación y cuándo terminaste de hablar; Whisper transcribe la frase con mucha más precisión.")
    VSpace()
    Dropdown(
        label = "Transcripción final",
        options = SttEngine.values().toList(),
        selected = s.stt.engine,
        display = { it.displayName },
        onSelect = { v -> updateStt { it.copy(engine = v) } },
    )
    when (s.stt.engine) {
        SttEngine.WHISPER_CLOUD -> {
            OutlinedTextField(
                value = s.stt.cloudBaseUrl,
                onValueChange = { v -> updateStt { it.copy(cloudBaseUrl = v.trim()) } },
                label = { Text("URL (Groq u OpenAI)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            OutlinedTextField(
                value = s.stt.cloudModel,
                onValueChange = { v -> updateStt { it.copy(cloudModel = v.trim()) } },
                label = { Text("Modelo") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    "Groq" to ("https://api.groq.com/openai/v1" to "whisper-large-v3-turbo"),
                    "OpenAI" to ("https://api.openai.com/v1" to "gpt-4o-mini-transcribe"),
                ).forEach { (name, preset) ->
                    TextButton(onClick = { updateStt { it.copy(cloudBaseUrl = preset.first, cloudModel = preset.second) } }) {
                        Text(name, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            SecretField("API key (opcional)", app.secrets.get(SecretStore.STT_CLOUD_KEY)) {
                app.secrets.set(SecretStore.STT_CLOUD_KEY, it)
                app.controller.reloadTranscriber()
            }
            Hint("Si la dejás vacía se usa la key del cerebro que apunte al mismo servicio (por ejemplo, tu key de Groq). Solo se envía el audio de cada frase.")
        }
        SttEngine.WHISPER_LOCAL -> {
            VSpace()
            Dropdown(
                label = "Modelo",
                options = WhisperModel.values().toList(),
                selected = s.stt.localModel,
                display = { "${it.displayName} (${it.approxMb} MB)" },
                onSelect = { v -> updateStt { it.copy(localModel = v) } },
            )
            val installed = remember(s.stt.localModel, installedTick) { WhisperModels.isInstalled(s.stt.localModel) }
            if (installed) {
                Hint("Modelo instalado: ${WhisperModels.file(s.stt.localModel).absolutePath}")
            } else {
                Button(enabled = progress == null, modifier = Modifier.padding(top = 8.dp), onClick = {
                    error = null
                    progress = 0f
                    scope.launch {
                        runCatching { WhisperModels.download(s.stt.localModel) { p -> progress = p } }
                            .onSuccess { installedTick++; app.controller.reloadTranscriber() }
                            .onFailure { error = "No se pudo descargar: ${it.message}" }
                        progress = null
                    }
                }) { Text("Descargar modelo (${s.stt.localModel.approxMb} MB)") }
                progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
                error?.let { Hint(it, Warn) }
            }
            Hint("Con procesador solo, Small tarda 2–4 s por frase; Base es más rápido pero entiende menos.")
        }
        SttEngine.VOSK -> Hint("Solo Vosk: es instantáneo pero se equivoca bastante con frases largas.")
    }
    Hint("En uso: ${ui.transcriberStatus.ifBlank { "—" }}")
    OutlinedButton(enabled = !testing, modifier = Modifier.padding(top = 8.dp), onClick = {
        testing = true
        testResult = "Hablá ahora…"
        scope.launch {
            testResult = app.controller.testTranscription()
            testing = false
        }
    }) { Text(if (testing) "Escuchando…" else "Probar reconocimiento") }
    testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
}

// ------------------------------------------------------------------ Permisos

@Composable
fun PermissionsSection(app: AppContext) {
    val s by app.settings.state.collectAsState()
    Hint("Elegí qué puede hacer el asistente sin preguntar (RF-18). Las acciones bloqueadas ni siquiera se le ofrecen al LLM.")
    ActionCategory.values().forEach { category ->
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(category.displayName, style = MaterialTheme.typography.titleSmall)
                Hint(category.description)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PermissionPolicy.values().forEach { policy ->
                    val selected = s.policy(category) == policy
                    val onClick = { app.settings.update { it.copy(permissions = it.permissions + (category to policy)) } }
                    if (selected) Button(onClick = onClick) { Text(policy.displayName, style = MaterialTheme.typography.labelSmall) }
                    else OutlinedButton(onClick = onClick) { Text(policy.displayName, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

// ----------------------------------------------------------------- Historial

@Composable
fun HistorySection(app: AppContext) {
    val s by app.settings.state.collectAsState()
    val entries by app.history.entries.collectAsState()
    val format = remember { DateTimeFormatter.ofPattern("dd/MM HH:mm") }

    SwitchRow("Guardar historial", "Se guarda solo en esta PC.", s.historyEnabled) { v ->
        app.settings.update { it.copy(historyEnabled = v) }
    }
    Row(horizontalArrangement = RowSpacing) {
        OutlinedButton(onClick = { app.history.clear() }, enabled = entries.isNotEmpty()) { Text("Borrar historial") }
    }
    if (entries.isEmpty()) {
        Hint("Todavía no hay pedidos.")
    }
    entries.groupConversations().asReversed().take(100).forEach { group ->
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            val first = Instant.ofEpochMilli(group.first().timestamp).atZone(ZoneId.systemDefault())
            Text(
                first.format(format) + if (group.size > 1) " · conversación de ${group.size} pedidos" else "",
                style = MaterialTheme.typography.labelSmall,
                color = Muted,
            )
            group.forEach { e ->
                Text("Vos: ${e.command}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                Text("${s.agentName}: ${e.response}", style = MaterialTheme.typography.bodyMedium)
                e.actions.forEach { Text("→ $it", style = MaterialTheme.typography.labelSmall, color = Accent) }
            }
        }
        Hairline()
    }
}

// ---------------------------------------------------------------- Privacidad

@Composable
fun PrivacySection(app: AppContext) {
    SectionLabel("Qué sale de la PC")
    Text(
        "La palabra de activación y la transcripción corren en tu computadora. El audio no se guarda " +
            "ni se envía a ningún lado. Solo el texto de tu pedido viaja al proveedor de LLM que elegiste " +
            "(o a ningún lado si usás Ollama local). Si permitís «Ver la pantalla», las capturas también " +
            "se envían al LLM.",
        style = MaterialTheme.typography.bodyMedium,
    )
    SectionLabel("Dónde se guarda todo")
    Text(
        "Configuración e historial: ${AppPaths.dataDir.absolutePath}\n" +
            "Claves: Administrador de credenciales de Windows (eterControl/…).",
        style = MaterialTheme.typography.bodySmall,
    )
    Row(horizontalArrangement = RowSpacing, modifier = Modifier.padding(top = 12.dp)) {
        OutlinedButton(onClick = { runCatching { Desktop.getDesktop().open(AppPaths.dataDir) } }) { Text("Abrir carpeta") }
        OutlinedButton(onClick = { app.controller.forgetConversation() }) { Text(Texts.TRAY_FORGET) }
        OutlinedButton(onClick = {
            runCatching { Desktop.getDesktop().browse(URI("ms-settings:privacy-microphone")) }
        }) { Text("Permisos de micrófono") }
    }
}
