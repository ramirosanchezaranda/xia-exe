package com.controlxia.windows.assistant

import com.controlxia.brain.agent.Assistant
import com.controlxia.brain.live.CascadeLiveSession
import com.controlxia.brain.live.GeminiLiveSession
import com.controlxia.brain.live.LiveProvider
import com.controlxia.brain.live.OpenAiRealtimeSession
import com.controlxia.brain.llm.HttpJson
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.llm.LlmProviderType
import com.controlxia.brain.tools.Confirmer
import com.controlxia.windows.actions.ComputerTool
import com.controlxia.windows.actions.ScheduledAlert
import com.controlxia.windows.actions.WebPageReader
import com.controlxia.windows.actions.WindowManager
import com.controlxia.windows.actions.TimerService
import com.controlxia.windows.actions.WindowsToolset
import com.controlxia.windows.audio.AudioSink
import com.controlxia.windows.audio.Chime
import com.controlxia.windows.audio.Microphone
import com.controlxia.windows.config.AppPaths
import com.controlxia.windows.config.AgentMode
import com.controlxia.windows.learn.ExperienceStore
import com.controlxia.windows.learn.RoutineStore
import com.controlxia.windows.learn.Routines
import com.controlxia.windows.learn.routineTools
import com.controlxia.windows.overlay.MarkShape
import com.controlxia.brain.agent.ExecutedAction
import com.controlxia.brain.agent.ToolGate
import com.controlxia.brain.llm.ToolCall
import com.controlxia.windows.config.AppSettings
import com.controlxia.windows.config.HistoryEntry
import com.controlxia.windows.config.forHistory
import com.controlxia.windows.config.HistoryStore
import com.controlxia.windows.config.LlmConfigResolver
import com.controlxia.windows.config.SecretStore
import com.controlxia.windows.config.SettingsRepository
import com.controlxia.windows.config.WakeEngineType
import com.controlxia.windows.platform.Autostart
import com.controlxia.windows.platform.GlobalHotkey
import com.controlxia.windows.platform.PowerShellHost
import com.controlxia.windows.voice.PorcupineWakeWord
import com.controlxia.windows.voice.SapiTextToSpeech
import com.controlxia.windows.voice.SpeechToText
import com.controlxia.windows.voice.TextToSpeech
import com.controlxia.windows.voice.VoiceInfo
import com.controlxia.windows.voice.VoskModels
import com.controlxia.windows.voice.VoskSpeechToText
import com.controlxia.windows.voice.VoskWakeWord
import com.controlxia.windows.voice.WakeWordEngine
import com.controlxia.brain.llm.ModelCapabilities
import com.controlxia.brain.tools.ToolGroup
import com.controlxia.brain.tools.ToolRouter
import com.controlxia.windows.actions.ScreenElement
import com.controlxia.windows.actions.ScreenSnapshot
import com.controlxia.windows.actions.StepsTool
import com.controlxia.windows.overlay.OverlayBoard
import com.controlxia.windows.overlay.boardTools
import com.controlxia.windows.mcp.McpManager
import com.controlxia.windows.phone.PhoneAnswer
import com.controlxia.windows.phone.PhoneLink
import com.controlxia.windows.phone.PhoneProtocol
import com.controlxia.windows.platform.Win32
import com.controlxia.windows.config.SttEngine
import com.controlxia.windows.input.DoubleEscDetector
import com.controlxia.windows.input.InputHooks
import com.controlxia.windows.input.UI_CATEGORIES
import com.controlxia.windows.input.UserActivity
import com.controlxia.windows.live.AppNotesStore
import com.controlxia.windows.live.AudioPlayer
import com.controlxia.windows.live.FrameSource
import com.controlxia.windows.live.JobTaskBackend
import com.controlxia.windows.live.LiveConfig
import com.controlxia.windows.live.LiveConfirmer
import com.controlxia.windows.live.LiveController
import com.controlxia.windows.live.LiveState
import com.controlxia.windows.live.LiveUi
import com.controlxia.windows.live.LiveUsage
import com.controlxia.windows.live.ScreenFeed
import com.controlxia.windows.live.WindowsLiveAudio
import com.controlxia.windows.live.appNotesTools
import com.controlxia.windows.live.waitForUserTool
import com.controlxia.windows.screen.CoordinateMode
import com.controlxia.windows.voice.CloudWhisper
import com.controlxia.windows.voice.LocalWhisper
import com.controlxia.windows.voice.Transcriber
import com.controlxia.windows.voice.WhisperModels
import com.controlxia.windows.voice.isClosingPhrase
import com.controlxia.windows.voice.isStopPhrase
import com.controlxia.windows.voice.isWhisperHallucination
import com.controlxia.windows.voice.parseYesNo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Fase de la interacción, para el ícono de la bandeja y el indicador flotante (RF-06). */
enum class Phase { STARTING, IDLE, PAUSED, LISTENING, THINKING, SPEAKING, CONFIRMING }

enum class Speaker { USER, ASSISTANT }

/** Un mensaje de la conversación en curso, para mostrarla como chat. */
data class ChatLine(
    val speaker: Speaker,
    val text: String,
    /** Acciones ejecutadas en ese turno, ej. "Abriendo documentos". */
    val actions: List<String> = emptyList(),
)

data class AssistantUi(
    val phase: Phase = Phase.STARTING,
    val agentName: String = "Xia",
    /** La conversación en curso, de más vieja a más nueva. */
    val conversation: List<ChatLine> = emptyList(),
    /** Lo que se va entendiendo del pedido actual (todavía no es un mensaje). */
    val transcript: String = "",
    val response: String = "",
    val status: String = "",
    val confirmQuestion: String? = null,
    /** Estado de la palabra de activación: "Decí «Xia»" o el error. */
    val wakeStatus: String = "",
    val voiceInputReady: Boolean = false,
    /** Quién transcribe: "Whisper en la nube (…)", "Vosk", o el problema. */
    val transcriberStatus: String = "",
    /** Elementos numerados que se muestran sobre la ventana activa ("mostrá los números"). */
    val numbers: List<ScreenElement> = emptyList(),
    val overlayVisible: Boolean = false,
    /** Hay un pedido en marcha: lo que se diga o escriba se le suma o lo frena. */
    val taskRunning: Boolean = false,
)

/** Avisos para mostrar como notificación de Windows. */
data class Notice(val title: String, val message: String)

/**
 * Orquestador de la app: conecta micrófono → palabra de activación →
 * transcripción → cerebro → acción → voz, y publica el estado para la UI.
 * No depende de Compose, así se puede probar y reusar.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
class AssistantController(
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
    private val history: HistoryStore,
) {
    val llm = LlmConfigResolver(settings, secrets)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val shell = PowerShellHost()
    private val sapi = SapiTextToSpeech(shell)
    private val tts: TextToSpeech = sapi
    private val ttsMutex = Mutex()
    private val mic = Microphone(device = { settings.current.stt.micDevice }, gain = { settings.current.stt.micGain })
    private val hotkey = GlobalHotkey { activate() }
    val timers = TimerService(scope)
    /** Lo que el agente dibuja sobre la pantalla: tarjetas, marcas, flechas y destellos. */
    val board = OverlayBoard()
    private val toolset = WindowsToolset(
        shell, scope, timers,
        mouseSpeed = { settings.current.mouseSpeed },
        coordinateMode = { screenCoordinateMode() },
        onAct = { x, y ->
            board.pulse(x, y)
            onAgentActs()
        },
    )
    /** Lo que el agente aprendió de cada programa; se puede borrar desde la configuración. */
    private val appNotes = AppNotesStore(java.io.File(AppPaths.dataDir, "apps"))
    private val notesTools: List<Tool> by lazy { appNotesTools(appNotes) { foregroundProcess() } }
    private val readWebPage: Tool by lazy { WebPageReader(HttpJson.client).tool() }

    private fun foregroundProcess(): String? = WindowManager.active()?.process

    /** «proceso — título» de la ventana activa (para validar las tandas de do_steps). */
    private fun foregroundWindow(): String? = runCatching { WindowManager.active() }.getOrNull()?.let { "${it.process} — ${it.title}" }

    /** Olvida todo lo que el agente anotó de los programas y cómo resolvió tareas anteriores. */
    fun clearAppNotes() {
        appNotes.clearAll()
        experiences.clear()
    }

    /** Cómo se resolvieron tareas parecidas (para no redescubrir el camino). */
    private val experiences = ExperienceStore(java.io.File(AppPaths.dataDir, "experiences.json"))
    /** Rutinas guardadas por el usuario; se repiten sin el modelo. */
    private val routines = RoutineStore(java.io.File(AppPaths.dataDir, "routines"))
    /** Las acciones repetibles del último pedido que hizo algo (lo que «guardá esto como rutina» guarda). */
    @Volatile private var lastActions: List<ExecutedAction> = emptyList()
    /** El último comando directo, para «otra vez» y «un poco más». */
    @Volatile private var lastDirect: DirectCommands.Command? = null

    private fun rememberActions(actions: List<ExecutedAction>) {
        if (Routines.replayable(actions).steps.isNotEmpty()) lastActions = actions
    }

    /** Las herramientas de rutinas; repiten los pasos con [runner] (la tanda del agente que las llama). */
    private fun routineGroup(runner: StepsTool) = ToolGroup(
        "rutinas", "guardar lo que se hizo como rutina con nombre, repetirla, listarlas o borrarlas",
        listOf("rutina", "rutinas"),
        routineTools(routines, { lastActions }) { r -> runner.runSteps(r.steps, Routines.PAUSE_MS) },
    )

    /**
     * Antes de cada acción ya autorizada: el modo guía no la hace y el modo prueba muestra dónde iría.
     * Devuelve el motivo para no hacerla, o null.
     */
    private suspend fun modeCheck(tool: Tool, call: ToolCall): String? {
        val mode = settings.current.agentMode
        val refusal = modeRefusal(mode, call.name, tool.categoryFor(call.arguments), tool.progressText(call.arguments).trimEnd('…'))
            ?: return null
        if (mode == AgentMode.DRY_RUN) runCatching { previewTarget(call) }
        return refusal
    }

    /** En modo prueba: marca en pantalla dónde habría actuado. */
    private suspend fun previewTarget(call: ToolCall) {
        val a = call.arguments
        val number = a["number"]?.toString()?.toIntOrNull()
        val label = a["label"]?.toString()?.trim('"').orEmpty()
        val element = when (call.name) {
            "screen_tap", "screen_type" -> number?.let { toolset.control.elementByNumber(it) }
                ?: label.takeIf { it.isNotBlank() }?.let { toolset.control.find(it) }
            ComputerTool.NAME -> a["element"]?.toString()?.toIntOrNull()?.let { n -> toolset.shooter.last?.marks?.firstOrNull { it.number == n } }
            else -> null
        }
        if (element != null) {
            board.mark("prueba-${element.number}", element.x, element.y, element.width, element.height, MarkShape.BOX, "Acá tocaría", null, seconds = 8)
            return
        }
        val x = a["x"]?.toString()?.toIntOrNull() ?: return
        val y = a["y"]?.toString()?.toIntOrNull() ?: return
        toolset.shooter.toPhysical(x, y)?.let { board.point("prueba-punto", it.x, it.y, "Acá tocaría", seconds = 8) }
    }

    /** Las rutinas pedidas por voz sin el modelo: su propia puerta, con los mismos permisos y preguntas. */
    private val routineGate: ToolGate by lazy {
        ToolGate({ settings.current.policy(it) }, confirmer, beforeRun = { tool, call ->
            val category = tool.categoryFor(call.arguments)
            val fromPhone = kotlin.coroutines.coroutineContext[RemoteRequest.Key] != null
            (if (fromPhone) remoteRefusal(category) else null)
                ?: modeCheck(tool, call)
                ?: if (category in UI_CATEGORIES) waitForUserToStop() else null
        })
    }
    private val routineSteps: StepsTool by lazy {
        StepsTool(byName = ::stepByName, gate = { routineGate }, snapshot = { runCatching { toolset.control.read() }.getOrNull() }, foreground = ::foregroundWindow)
    }

    /** «Hacé la rutina X»: la repite paso por paso, sin el modelo. */
    private suspend fun runRoutineDirect(name: String): String {
        val routine = routines.find(name) ?: return "No tengo ninguna rutina «$name». ${com.controlxia.windows.learn.listing(routines)}"
        routineGate.reset()
        hooks.start()
        val result = try {
            routineSteps.runSteps(routine.steps, Routines.PAUSE_MS)
        } finally {
            hooks.stop()
        }
        return if (result.isError) "La rutina «${routine.name}» se cortó. ${result.text}" else "Listo, hice la rutina «${routine.name}»."
    }

    /** Enseñar: el agente espera a que el usuario haga él la acción y cuenta qué cambió. */
    private val waitForUser: Tool by lazy {
        waitForUserTool(activity, { runCatching { toolset.control.read() }.getOrNull() }, System::currentTimeMillis)
    }
    private val boardTools by lazy {
        boardTools(
            board,
            { n -> toolset.shooter.last?.marks?.firstOrNull { it.number == n } ?: toolset.control.elementByNumber(n) },
            toolset.shooter::toPhysical,
        )
    }
    val mcp = McpManager(settings, secrets, scope) { toolset.apps.apps().map { it.name } }
    private var numbersJob: Job? = null
    private val direct = DirectRunner(
        toolset = toolset,
        policy = { settings.current.policy(it) },
        confirm = { askConfirmation(it) },
        showNumbers = { snapshot -> showNumbers(snapshot) },
    )
    val phone = PhoneLink(
        scope = scope,
        name = { pcName() },
        code = { phoneCode() },
        handle = { cmd, arg -> handlePhone(cmd, arg) },
    )

    private var stt: SpeechToText? = null
    @Volatile private var transcriber: Transcriber? = null
    private var localWhisper: LocalWhisper? = null
    private val wakeSink = WakeSink { scope.launch { activate() } }

    private val _ui = MutableStateFlow(AssistantUi(agentName = settings.current.agentName))
    val ui: StateFlow<AssistantUi> = _ui.asStateFlow()

    private val _notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8)
    val notices: SharedFlow<Notice> = _notices.asSharedFlow()

    private var sessionJob: Job? = null
    private var hideJob: Job? = null

    /**
     * Los pedidos corren en su propio job, separado de la sesión de voz: se les puede
     * hablar o escribir mientras trabajan sin cancelarlos.
     */
    private val taskJobs = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()
    val taskRunning: Boolean get() = taskJobs.any { it.isActive }
    @Volatile private var conversationId: String? = null
    @Volatile private var pendingConfirmation: CompletableDeferred<Boolean>? = null

    private val confirmer = Confirmer { question -> askConfirmation(question) }

    /** Prioridad del usuario: si usa el mouse o el teclado, el agente espera. */
    val activity = UserActivity(System::currentTimeMillis)
    private val escs = DoubleEscDetector(System::currentTimeMillis)
    private val hooks = InputHooks(
        onUserInput = activity::onUserInput,
        // Esc dos veces seguidas corta lo que se esté haciendo.
        onEsc = { if (escs.onEsc()) scope.launch { dismiss() } },
    )

    /** Varias acciones seguidas en una sola llamada; cada paso pasa por la misma puerta de permisos. */
    private val steps = StepsTool(
        byName = ::stepByName,
        gate = { assistant.gate },
        snapshot = { runCatching { toolset.control.read() }.getOrNull() },
        foreground = ::foregroundWindow,
    )

    private fun stepByName(name: String): Tool? =
        toolset.all.firstOrNull { it.spec.name == name }
            ?.takeIf { hasVision() || it.spec.name !in WindowsToolset.VISION_TOOLS }

    val assistant = Assistant(
        llmConfigs = { llm.activeChain() },
        tools = { emptyList() },
        permissions = { settings.current.policy(it) },
        confirmer = confirmer,
        systemPrompt = { systemPrompt(settings.current) },
        toolGroups = { toolGroups() },
        screenConfigs = { llm.screenChain() },
        trace = { Log.i("Cerebro: $it") },
        beforeTool = { tool, call ->
            val category = tool.categoryFor(call.arguments)
            val fromPhone = kotlin.coroutines.coroutineContext[RemoteRequest.Key] != null
            (if (fromPhone) remoteRefusal(category) else null)
                ?: modeCheck(tool, call)
                ?: if (category in UI_CATEGORIES) waitForUserToStop() else null
        },
    )

    // ------------------------------------------------------------ Modo en vivo

    private val liveHotkey = GlobalHotkey { toggleLive() }
    private val liveEscs = DoubleEscDetector(System::currentTimeMillis)
    private val liveHooks = InputHooks(
        onUserInput = { live.onUserInput() },
        // Fuera del callback del hook: cortar la sesión cierra audio y red, y el hook de Windows tiene que volver enseguida.
        onEsc = { if (liveEscs.onEsc()) scope.launch { live.onDoubleEsc() } },
    )
    private val liveStarting = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var liveId = ""

    /** El servicio en vivo mantiene el WebSocket abierto sin tráfico: sin tope de lectura, con latido. */
    private val liveHttp = HttpJson.client.newBuilder()
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    /** Gemini da coordenadas de 0 a 999; OpenAI, píxeles de la captura. */
    private fun liveCoordinateMode(): CoordinateMode =
        if (settings.current.live.provider == LiveProvider.GEMINI) CoordinateMode.NORMALIZED_1000 else CoordinateMode.PIXELS

    /** El mouse del modo en vivo: sin capturas ni zoom (el modelo ya ve la pantalla por el video). */
    private val liveComputer: ComputerTool by lazy {
        ComputerTool(
            toolset.shooter, toolset.input, toolset.animator,
            mode = ::liveCoordinateMode, live = true,
            onAct = { x, y -> board.pulse(x, y) },
            strictTargets = { settings.current.live.strictTargets },
        )
    }

    private val liveSteps: StepsTool by lazy {
        StepsTool(
            byName = { name -> if (name == ComputerTool.NAME) liveComputer else toolset.all.firstOrNull { it.spec.name == name } },
            gate = { live.gate },
            snapshot = { runCatching { toolset.control.read() }.getOrNull() },
            foreground = ::foregroundWindow,
        )
    }

    /** Todas las herramientas a la vez (el modelo en vivo ve la pantalla): las de Windows, MCP y pizarra. */
    private fun liveTools(): List<Tool> =
        // El encadenado usa el cerebro de siempre: si ese modelo no ve imágenes, no se le ofrece el mouse por coordenadas.
        toolGroups(vision = settings.current.live.provider != LiveProvider.CASCADE || hasVision(), steps = liveSteps).flatMap { it.tools }.map {
            when (it.spec.name) {
                ComputerTool.NAME -> liveComputer
                StepsTool.NAME -> liveSteps
                else -> it
            }
        }.distinctBy { it.spec.name }

    private fun liveConfig(): LiveConfig? {
        val prefs = settings.current.live
        val keyFrom = prefs.provider.keyFrom
        val key = if (keyFrom == null) "" else secrets.get(SecretStore.llmKey(keyFrom))
        if (keyFrom != null && key.isBlank()) return null
        return LiveConfig(
            provider = prefs.provider,
            model = prefs.modelOrDefault(),
            apiKey = key,
            voice = prefs.voiceOrDefault(),
            agentName = settings.current.agentName,
            customInstructions = settings.current.customInstructions,
        )
    }

    private val liveConfirmer = LiveConfirmer({ stt?.newSession() })

    /** El do_steps de las tareas largas del modo en vivo pasa por la puerta de ese agente, no por la del modo normal. */
    private val taskSteps: StepsTool by lazy {
        StepsTool(
            byName = ::stepByName,
            gate = { taskAssistant.gate },
            snapshot = { runCatching { toolset.control.read() }.getOrNull() },
            foreground = ::foregroundWindow,
        )
    }

    /**
     * El agente de pantalla del modo normal (con su `computer` completo, que ve capturas) para las tareas largas del
     * modo en vivo: trabaja en segundo plano y le pregunta al usuario por la misma vía que el modelo de voz.
     */
    private val taskAssistant: Assistant by lazy {
        Assistant(
            llmConfigs = { llm.activeChain() },
            tools = { emptyList() },
            permissions = { settings.current.policy(it) },
            confirmer = liveConfirmer,
            systemPrompt = { systemPrompt(settings.current) },
            toolGroups = { toolGroups(steps = taskSteps) },
            screenConfigs = { llm.screenChain() },
            trace = { Log.i("Tarea en vivo: $it") },
            beforeTool = { tool, call ->
                modeCheck(tool, call) ?: if (tool.categoryFor(call.arguments) in UI_CATEGORIES) live.waitForUser() else null
            },
        )
    }

    private val liveTasks = JobTaskBackend(
        scope,
        run = { goal, onProgress ->
            // Cada tarea empieza de cero: lo anterior no hace falta y gasta contexto.
            taskAssistant.memory.clear()
            val reply = taskAssistant.process(goal + ExperienceStore.hint(experiences.similar(goal)) + TASK_NOTE, onProgress)
            ExperienceStore.stepsWorthKeeping(reply.actions)?.let { experiences.record(goal, it) }
            rememberActions(reply.actions)
            reply.spoken.ifBlank { reply.error.orEmpty() }
        },
        steerRunning = { taskAssistant.steer(it) },
        onStopped = ::releaseHeldInputs,
    )

    /** Minutos usados hoy del modo en vivo (la configuración los muestra). */
    val liveUsage = LiveUsage()

    private val livePlayer = AudioPlayer()

    val live: LiveController = LiveController(
        scope = scope,
        sessionFactory = {
            when (it) {
                LiveProvider.GEMINI -> GeminiLiveSession(liveHttp)
                LiveProvider.OPENAI -> OpenAiRealtimeSession(liveHttp)
                LiveProvider.CASCADE -> cascadeSession()
            }
        },
        config = ::liveConfig,
        tools = ::liveTools,
        permissions = { settings.current.policy(it) },
        audio = WindowsLiveAudio(mic, livePlayer, restoreSink = { wakeSink }),
        frameSource = {
            if (!settings.current.live.sendScreen) null
            else FrameSource(
                // Con una tarea en marcha, las capturas de la tarea mandan: el video no pisa el mapeo de coordenadas.
                ScreenFeed(
                    toolset.screenGrab, toolset.screenBounds, ::liveCoordinateMode,
                    onMapping = { m -> if (!liveTasks.running) toolset.shooter.adopt(m) },
                )::next,
            )
        },
        activity = activity,
        confirmer = liveConfirmer,
        usage = liveUsage,
        // El encadenado no cobra por minuto de audio: no tiene tope diario.
        dailyMinutes = { settings.current.live.let { if (it.provider == LiveProvider.CASCADE) 0 else it.dailyMinutes } },
        board = board,
        onExchange = { user, model -> recordLiveExchange(user, model) },
        bargeInLevel = { settings.current.live.bargeInLevel },
        tasks = liveTasks,
        notes = appNotes::read,
        foreground = ::foregroundProcess,
        beforeAction = { tool, call -> modeCheck(tool, call) },
    )

    val liveUi: StateFlow<LiveUi> get() = live.ui

    /** Modo en vivo con el cerebro de siempre: Whisper para entender, el LLM elegido y la voz de Windows. */
    private fun cascadeSession() = CascadeLiveSession(
        configs = { llm.activeChain() },
        transcribe = { pcm ->
            val t = transcriber
            if (t == null) "" else t.transcribe(pcm, hint = settings.current.agentName).trim().takeUnless { isWhisperHallucination(it) }.orEmpty()
        },
        synthesize = { text -> sapi.synthesize(text, settings.current.voice) },
        readiness = {
            if (transcriber == null) {
                "Para el modo en vivo con Groq o un modelo local necesito Whisper: elegilo en Configuración → Voz (con Groq es gratis)."
            } else null
        },
        isStop = { isStopPhrase(it, settings.current.agentName) },
        toolGroups = { toolGroups(vision = hasVision(), steps = liveSteps) },
        log = { Log.i("En vivo (encadenado): $it") },
    )

    /** Prende o apaga el modo en vivo (atajo, voz o ícono de la bandeja). */
    fun toggleLive() {
        // También mientras conecta: si no, el segundo toque se perdía y la sesión arrancaba igual.
        if (live.isActive || live.ui.value.state == LiveState.CONNECTING) {
            live.stop("Listo.")
            return
        }
        scope.launch { startLive() }
    }

    /** Corta el modo en vivo (o cierra su error); a diferencia de [toggleLive], nunca arranca uno nuevo. */
    fun stopLive() = live.stop("Listo.")

    /** El usuario contestó Sí o No a una pregunta del modo en vivo (botones del indicador). */
    fun answerLiveConfirmation(yes: Boolean) = liveConfirmer.answer(yes)

    private suspend fun startLive() {
        if (!liveStarting.compareAndSet(false, true)) return
        try {
            // El modo en vivo se hace cargo: se corta lo que estaba pasando en el modo normal.
            tts.stop()
            hideJob?.cancel()
            pendingConfirmation?.complete(false)
            cancelTasks()
            // Que la sesión de voz suelte el micrófono antes de que lo tome el modo en vivo.
            withTimeoutOrNull(2_000) { sessionJob?.cancelAndJoin() }
            _ui.update {
                it.copy(overlayVisible = false, phase = idlePhase(), status = "", confirmQuestion = null, transcript = "")
            }
            liveId = java.util.UUID.randomUUID().toString()
            val message = live.start()
            if (message != null) {
                _notices.tryEmit(Notice("Modo en vivo", message))
                say(message)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Modo en vivo", e)
            live.stop("Error: ${e.message}")
        } finally {
            liveStarting.set(false)
        }
    }

    private fun recordLiveExchange(user: String, model: String) {
        if (!settings.current.historyEnabled) return
        history.add(HistoryEntry(System.currentTimeMillis(), user, model, listOf("en vivo"), liveId))
    }

    private fun applyLiveHotkey() {
        liveHotkey.register(settings.current.live.hotkey)?.let { error ->
            Log.e(error)
            _notices.tryEmit(Notice("Atajo del modo en vivo", error))
        }
    }

    /** Si el usuario está usando la PC, espera a que pare. Devuelve el motivo si se rindió. */
    private suspend fun waitForUserToStop(): String? {
        if (!activity.isActive()) return null
        Log.i("Acción: espera a que el usuario suelte el mouse/teclado")
        _ui.update { it.copy(status = "Espero a que termines de usar el mouse o el teclado…") }
        return if (activity.awaitIdle()) null else "No lo hice: el usuario siguió usando la PC más de un minuto."
    }

    fun start() {
        mcp.start()
        scope.launch {
            settings.state.map { it.phoneLink }.distinctUntilChanged().collect { on ->
                if (on) phone.start() else phone.stop()
            }
        }
        timers.onFire = ::onAlert
        timers.restore()
        scope.launch { toolset.apps.warmUp() }
        scope.launch(Dispatchers.IO) {
            runCatching { (tts as? SapiTextToSpeech)?.prewarm() }.onFailure { Log.e("Voz de Windows", it) }
        }
        applyHotkey()
        applyLiveHotkey()
        Autostart.apply(settings.current.autostart)?.let { Log.i(it) }
        reloadVoice()
        // Cambios de configuración que requieren rearmar la escucha.
        scope.launch {
            // Se espera a que el usuario termine de tipear antes de rearmar.
            settings.state.map { Triple(it.wake, it.voskModelPath, it.listeningPaused) }
                .distinctUntilChanged().drop(1).debounce(SETTINGS_DEBOUNCE_MS).collect { reloadVoice() }
        }
        scope.launch {
            settings.state.map { it.stt }.distinctUntilChanged().drop(1).debounce(SETTINGS_DEBOUNCE_MS)
                .collect { reloadTranscriber() }
        }
        scope.launch {
            settings.state.map { it.hotkey }.distinctUntilChanged().drop(1)
                .debounce(SETTINGS_DEBOUNCE_MS).collect { applyHotkey() }
        }
        scope.launch {
            settings.state.map { it.live.hotkey }.distinctUntilChanged().drop(1)
                .debounce(SETTINGS_DEBOUNCE_MS).collect { applyLiveHotkey() }
        }
        // Mientras el modo en vivo está andando, se vigila el mouse y el teclado (el usuario tiene prioridad; Esc Esc corta).
        scope.launch {
            live.ui.map { it.state != LiveState.OFF && it.state != LiveState.ERROR }.distinctUntilChanged().collect { on ->
                if (on) liveHooks.start() else { liveHooks.stop(); releaseHeldInputs() }
            }
        }
        // Un error al conectar se muestra unos segundos en el indicador y después se limpia.
        scope.launch {
            live.ui.map { it.state == LiveState.ERROR }.distinctUntilChanged().collectLatest { error ->
                if (error) {
                    delay(LIVE_ERROR_SHOWN_MS)
                    if (live.ui.value.state == LiveState.ERROR) live.stop()
                }
            }
        }
        scope.launch {
            settings.state.map { it.autostart }.distinctUntilChanged().drop(1).collect {
                Autostart.apply(it)?.let { msg -> _notices.tryEmit(Notice("Arranque automático", msg)) }
            }
        }
        scope.launch {
            settings.state.map { it.live.resumeAfterMs }.distinctUntilChanged().collect { activity.resumeAfterMs = it }
        }
        // Mientras haya algo en la pizarra, se sacan cada medio segundo las marcas que ya vencieron.
        scope.launch {
            board.state.map { it.items.isNotEmpty() }.distinctUntilChanged().collectLatest { any ->
                while (any) {
                    delay(BOARD_PRUNE_MS)
                    board.prune()
                }
            }
        }
        scope.launch {
            settings.state.map { it.agentName }.distinctUntilChanged().collect { name ->
                _ui.update { it.copy(agentName = name) }
            }
        }
    }

    // ---------------------------------------------------------------- Escucha

    /** Rearma micrófono, palabra de activación y transcripción según la configuración. */
    fun reloadVoice() {
        scope.launch(Dispatchers.IO) {
            val s = settings.current
            wakeSink.replace(null)
            if (s.listeningPaused) {
                if (!live.isActive) mic.stop()
                _ui.update { it.copy(phase = Phase.PAUSED, wakeStatus = "Escucha pausada") }
                return@launch
            }

            val modelDir = VoskModels.resolveDir(s.voskModelPath)
            val model = runCatching { if (VoskModels.isInstalled(modelDir)) VoskModels.load(modelDir) else null }
                .onFailure { Log.e("No se pudo cargar Vosk", it) }.getOrNull()
            stt = model?.let { VoskSpeechToText(it) }

            reloadTranscriber()
            val (engine, status) = buildWakeEngine(s, model)
            wakeSink.replace(engine)
            val micError = runCatching { if (!live.isActive) mic.sink = wakeSink; mic.start() }.exceptionOrNull()
            if (micError != null) Log.e("Micrófono", micError)

            _ui.update {
                it.copy(
                    phase = if (it.phase == Phase.STARTING || it.phase == Phase.PAUSED) Phase.IDLE else it.phase,
                    wakeStatus = micError?.let { e -> "Sin micrófono: ${e.message}" } ?: status,
                    voiceInputReady = stt != null && micError == null,
                )
            }
        }
    }

    /** Arma el transcriptor final (Whisper) según la configuración. Vosk queda de respaldo. */
    fun reloadTranscriber() {
        val prefs = settings.current.stt
        val (next, status) = when (prefs.engine) {
            SttEngine.VOSK -> null to "Vosk"
            SttEngine.WHISPER_CLOUD -> {
                val key = llm.sttCloudKey()
                if (key.isBlank()) null to "Falta la API key de Whisper: se usa Vosk"
                else CloudWhisper(prefs.cloudBaseUrl, key, prefs.cloudModel).let { it to it.label }
            }
            SttEngine.WHISPER_LOCAL -> {
                val file = WhisperModels.file(prefs.localModel)
                if (!WhisperModels.isInstalled(prefs.localModel)) {
                    null to "Falta descargar el modelo ${prefs.localModel.fileName}: se usa Vosk"
                } else {
                    val reuse = localWhisper?.takeIf { it.label.contains(file.name) }
                    if (reuse == null) localWhisper?.close()
                    (reuse ?: LocalWhisper(file)).also { localWhisper = it }.let { it to it.label }
                }
            }
        }
        transcriber = next
        _ui.update { it.copy(transcriberStatus = status) }
    }

    /**
     * Grupos de herramientas para el modelo: los de Windows, uno por cada
     * programa conectado por MCP y el de integraciones.
     */
    /** Gemini da coordenadas de 0 a 999 (como su computer use); el resto, píxeles de la captura. */
    private fun screenCoordinateMode(): CoordinateMode {
        // Para la pantalla manda el modelo elegido para eso, si hay.
        val type = (llm.screenChain().firstOrNull() ?: llm.activeChain().firstOrNull())?.type
        return if (type == LlmProviderType.GEMINI) CoordinateMode.NORMALIZED_1000 else CoordinateMode.PIXELS
    }

    /** ¿Hay algún modelo que vea imágenes: el principal o el elegido para la pantalla? */
    private fun hasVision(): Boolean {
        val primary = llm.activeChain().firstOrNull()
        return (primary != null && ModelCapabilities.supportsVision(primary.type, primary.model)) ||
            llm.screenChain().any { ModelCapabilities.supportsVision(it.type, it.model) }
    }

    /** La primera vez que el agente toca el mouse o el teclado, se le explica al usuario. */
    private fun onAgentActs() {
        if (settings.current.agentIntroShown) return
        settings.update { it.copy(agentIntroShown = true) }
        val message = "Voy a usar el mouse y el teclado; lo delicado te lo pregunto. Podés cambiarlo en Permisos."
        _notices.tryEmit(Notice(settings.current.agentName, message))
        scope.launch { say(message) }
    }

    private fun toolGroups(vision: Boolean = hasVision(), steps: Tool = this.steps): List<ToolGroup> {
        // Sin visión, el modelo no puede ver capturas: ni se le ofrecen ni el mouse por coordenadas.
        val integrations = ToolGroup(
            "integraciones", "instalar o desconectar integraciones con programas (MCP)",
            listOf("integracion", "integraciones", "mcp", "instala", "conecta", "desconecta", "plugin", "complemento", "extension"),
            mcp.voiceTools(),
        )
        val pizarra = ToolGroup(
            "pizarra", "mostrar tarjetas, listas y marcas sobre la pantalla para explicar o enseñar, y esperar a que el usuario lo haga",
            listOf("mostrame", "mostra", "marca", "marcalas", "senala", "resalta", "ideas", "pasos", "lista", "tarjeta", "pizarra",
                "ensename", "explicame", "donde esta", "donde queda", "como se hace", "como hago"),
            boardTools + waitForUser,
        )
        val extra = mcp.toolGroups() + integrations + pizarra + listOfNotNull((steps as? StepsTool)?.let(::routineGroup))
        return toolset.groups(vision, extra, steps, programTools = notesTools, basicTools = listOf(readWebPage))
    }

    // ------------------------------------------------------------ Teléfono

    fun pcName(): String = settings.current.pcName.ifBlank { System.getenv("COMPUTERNAME") ?: "PC" }

    /** El código de vinculación; se crea la primera vez. */
    fun phoneCode(): String = secrets.get(SecretStore.PHONE_CODE).ifBlank {
        PhoneProtocol.newCode().also { secrets.set(SecretStore.PHONE_CODE, it) }
    }

    fun newPhoneCode(): String = PhoneProtocol.newCode().also { secrets.set(SecretStore.PHONE_CODE, it) }

    /** Marca los pedidos que llegan del teléfono: nadie en la PC puede confirmar. */
    private object RemoteRequest : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
        object Key : kotlin.coroutines.CoroutineContext.Key<RemoteRequest>
    }

    /** Pedidos del teléfono: los mismos que el script ControlXIA-PC.ps1, más "ask" (un pedido libre a Xia). */
    private suspend fun handlePhone(cmd: String, arg: String): PhoneAnswer {
        fun times(default: Int) = arg.toIntOrNull()?.takeIf { it in 1..50 } ?: default
        return when (cmd) {
            "ping" -> PhoneAnswer(true, "ok")
            "shutdown" -> PhoneAnswer(true, "apagando") { ProcessBuilder("shutdown", "/s", "/t", "5").start() }
            "restart" -> PhoneAnswer(true, "reiniciando") { ProcessBuilder("shutdown", "/r", "/t", "5").start() }
            "sleep" -> PhoneAnswer(true, "suspendiendo") { scope.launch { runCatching { toolset.power.suspend() } } }
            "lock" -> { Win32.lockWorkstation(); PhoneAnswer(true, "bloqueada") }
            "volume_up" -> { repeat(times(5)) { Win32.tapVirtualKey(Win32.VK_VOLUME_UP) }; PhoneAnswer(true, "ok") }
            "volume_down" -> { repeat(times(5)) { Win32.tapVirtualKey(Win32.VK_VOLUME_DOWN) }; PhoneAnswer(true, "ok") }
            "mute" -> { Win32.tapVirtualKey(Win32.VK_VOLUME_MUTE); PhoneAnswer(true, "ok") }
            "play_pause" -> { Win32.tapVirtualKey(Win32.VK_MEDIA_PLAY_PAUSE); PhoneAnswer(true, "ok") }
            "next" -> { Win32.tapVirtualKey(Win32.VK_MEDIA_NEXT_TRACK); PhoneAnswer(true, "ok") }
            "previous" -> { Win32.tapVirtualKey(Win32.VK_MEDIA_PREV_TRACK); PhoneAnswer(true, "ok") }
            "open" -> if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(arg)) {
                runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(arg)) }
                PhoneAnswer(true, "ok")
            } else {
                PhoneAnswer(false, "solo abro paginas web")
            }
            // Nuevo: un pedido cualquiera para Xia ("abrí Spotify en la compu"). Se contesta al toque
            // (el teléfono espera 5 s) y se hace en la PC; lo que pide confirmación no se hace.
            "ask" -> if (arg.isBlank()) PhoneAnswer(false, "pedido vacio") else {
                scope.launch(RemoteRequest) {
                    startConversationIfNeeded()
                    handleCommand("📱 " + arg.take(500))
                    _ui.update { it.copy(phase = idlePhase()) }
                    scheduleHide()
                }
                PhoneAnswer(true, "recibido")
            }
            else -> PhoneAnswer(false, "no conozco ese pedido")
        }
    }

    private fun showNumbers(snapshot: ScreenSnapshot?) {
        numbersJob?.cancel()
        _ui.update { it.copy(numbers = snapshot?.elements.orEmpty()) }
        if (snapshot != null && snapshot.elements.isNotEmpty()) {
            numbersJob = scope.launch {
                delay(NUMBERS_VISIBLE_MS)
                _ui.update { it.copy(numbers = emptyList()) }
            }
        }
    }

    private fun buildWakeEngine(s: AppSettings, model: org.vosk.Model?): Pair<WakeWordEngine?, String> {
        val hotkeyHint = "o tocá ${s.hotkey}"
        return try {
            when (s.wake.engine) {
                WakeEngineType.NONE -> null to "Activá con ${s.hotkey}"
                WakeEngineType.VOSK -> {
                    if (model == null) null to "Falta el modelo de voz: descargalo en Configuración"
                    else VoskWakeWord(model, s.wake.voskPhrase.ifBlank { s.agentName }) to
                        "Decí «${s.wake.voskPhrase.ifBlank { s.agentName }}» $hotkeyHint"
                }
                WakeEngineType.PORCUPINE -> {
                    val engine = PorcupineWakeWord(
                        accessKey = secrets.get(SecretStore.PORCUPINE_ACCESS_KEY),
                        builtInKeyword = s.wake.porcupineKeyword,
                        customKeywordPath = s.wake.customKeywordPath.ifBlank { null },
                        modelPath = s.wake.porcupineModelPath.ifBlank { null },
                        sensitivity = s.wake.sensitivity,
                    )
                    val word = if (s.wake.customKeywordPath.isNotBlank()) s.agentName
                    else s.wake.porcupineKeyword.lowercase().replace('_', ' ')
                    engine to "Decí «$word» $hotkeyHint"
                }
            }
        } catch (e: Exception) {
            Log.e("Palabra de activación", e)
            null to "${e.message} — usá ${s.hotkey}"
        }
    }

    private fun applyHotkey() {
        hotkey.register(settings.current.hotkey)?.let { error ->
            Log.e(error)
            _notices.tryEmit(Notice("Atajo de teclado", error))
        }
    }

    fun setPaused(paused: Boolean) = settings.update { it.copy(listeningPaused = paused) }

    // ------------------------------------------------------------ Interacción

    /** Palabra de activación o atajo: empieza a escuchar un pedido. */
    fun activate() {
        Log.i("Voz: activación (palabra o atajo) · fase ${_ui.value.phase} · en vivo ${live.isActive}")
        if (live.isActive || liveStarting.get()) return
        val phase = _ui.value.phase
        if (phase == Phase.CONFIRMING) return
        // RF-08: si está hablando o pensando, se calla y escucha.
        tts.stop()
        sessionJob?.cancel()
        hideJob?.cancel()
        if (taskRunning) {
            // Con una tarea en marcha no se cancela: se escucha una frase y se le suma o la frena.
            sessionJob = scope.launch { listenWhileBusy() }
            return
        }
        startConversationIfNeeded()
        if (!canListen()) {
            _ui.update {
                it.copy(
                    overlayVisible = true, transcript = "", confirmQuestion = null,
                    phase = if (settings.current.listeningPaused) Phase.PAUSED else Phase.IDLE,
                    status = "Escribí tu pedido",
                )
            }
            return
        }
        sessionJob = scope.launch { voiceSession() }
    }

    /** Pedido escrito desde el indicador flotante: se suma a la misma conversación. */
    fun submitText(text: String) {
        if (text.isBlank()) return
        Log.i("Pedido escrito: «${text.take(120)}»")
        tts.stop()
        hideJob?.cancel()
        if (taskRunning) {
            scope.launch { routeWhileBusy(text.trim()) }
            return
        }
        sessionJob?.cancel()
        startConversationIfNeeded()
        sessionJob = scope.launch {
            handleCommand(text.trim())
            // Escrito: no se abre el micrófono solo, pero el chat queda a mano.
            _ui.update { it.copy(phase = idlePhase(), status = "") }
            scheduleHide(TYPED_HIDE_AFTER_MS)
        }
    }

    fun answerConfirmation(yes: Boolean) {
        pendingConfirmation?.complete(yes)
    }

    fun stopSpeaking() = tts.stop()

    /** Cierra el indicador y cancela lo que esté en curso. */
    fun dismiss() {
        pendingConfirmation?.complete(false)
        tts.stop()
        sessionJob?.cancel()
        cancelTasks()
        _ui.update { it.copy(overlayVisible = false, phase = idlePhase(), status = "", confirmQuestion = null, transcript = "") }
    }

    private fun cancelTasks() {
        taskJobs.toList().forEach { it.cancel() }
        releaseHeldInputs()
    }

    /** Suelta botones y teclas que una acción cortada pudo haber dejado apretados. */
    private fun releaseHeldInputs() {
        runCatching { toolset.input.releaseAll() }
    }

    /** Escucha una frase mientras hay una tarea en marcha y se la manda. */
    private suspend fun listenWhileBusy() {
        try {
            if (!canListen()) {
                _ui.update { it.copy(overlayVisible = true, status = "Escribí lo que querés agregar") }
                return
            }
            _ui.update { it.copy(phase = Phase.LISTENING, overlayVisible = true, transcript = "", status = "Te escucho…") }
            Chime.listening()
            delay(200) // que el sonido no entre en la transcripción
            val heard = listenOnce(FIRST_LISTEN_TIMEOUT_MS) { partial -> _ui.update { it.copy(transcript = partial) } }
            val text = if (heard.text.isBlank()) "" else refine(heard)
            if (text.isBlank()) {
                _ui.update { it.copy(transcript = "", phase = if (taskRunning) Phase.THINKING else idlePhase(), status = "No te escuché") }
                return
            }
            _ui.update { it.copy(transcript = "", phase = if (taskRunning) Phase.THINKING else it.phase) }
            routeWhileBusy(text)
            // Cuando la tarea termina, la conversación sigue como siempre.
            taskJobs.toList().forEach { it.join() }
            if (settings.current.conversationMode && canListen() && _ui.value.overlayVisible) voiceSession(first = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Sesión de voz", e)
            _ui.update { it.copy(phase = idlePhase(), status = "Error: ${e.message}") }
        }
    }

    /**
     * Algo dicho o escrito mientras el agente trabaja: "pará" lo corta; cualquier otra cosa
     * se la ve en el paso siguiente como una corrección.
     */
    private suspend fun routeWhileBusy(text: String) {
        addLine(ChatLine(Speaker.USER, text))
        if (isStopPhrase(text, settings.current.agentName)) {
            pendingConfirmation?.complete(false)
            cancelTasks()
            val reply = "Listo, paré."
            addLine(ChatLine(Speaker.ASSISTANT, reply))
            _ui.update { it.copy(phase = Phase.SPEAKING, response = reply, status = "", confirmQuestion = null, taskRunning = false) }
            say(reply)
            _ui.update { it.copy(phase = idlePhase()) }
            scheduleHide()
            return
        }
        if (assistant.steer(text)) {
            _ui.update { it.copy(phase = Phase.THINKING, status = "Entendido: $text") }
            return
        }
        // La tarea justo terminó: es un pedido nuevo.
        handleCommand(text, alreadyShown = true)
    }

    /** Olvida el contexto del LLM y empieza una conversación nueva. */
    // ------------------------------------------------------------ Diagnóstico

    /** El informe para mandar cuando algo no anda: configuración sin claves, estado actual y el registro. */
    fun diagnosticReport(lines: Int = 400): String {
        val ui = _ui.value
        val l = live.ui.value
        val status = listOf(
            "Asistente: fase ${ui.phase} · tarea en marcha ${ui.taskRunning} · estado «${ui.status}»",
            "Micrófono y activación: ${ui.wakeStatus.ifBlank { "-" }} · voz lista ${ui.voiceInputReady}",
            "Transcripción: ${ui.transcriberStatus.ifBlank { "-" }}",
            "Micrófono: ${if (mic.isRunning) "abierto «${mic.openedDevice}»" else "cerrado"} · ganancia ×${"%.1f".format(settings.current.stt.micGain)} · " +
                "pico reciente ${mic.rawPeak} · disponibles: ${micDevices().joinToString().ifBlank { "-" }}",
            "En vivo: ${l.state}" + (if (l.status.isNotBlank()) " · «${l.status}»" else "") +
                (if (l.lastAction.isNotBlank()) " · última acción ${if (l.lastActionOk) "ok" else "FALLÓ"}: ${l.lastAction}" else ""),
        )
        return Diagnostics.report(
            settings.current,
            hasKey = { secrets.get(SecretStore.llmKey(it)).isNotBlank() },
            status = status,
            log = Diagnostics.tail(lines = lines),
        )
    }

    /** Los micrófonos que se pueden elegir. */
    fun micDevices(): List<String> = Microphone.devices()

    /** Volumen del micrófono ahora (0 a 1, ya amplificado); null si está cerrado. */
    fun micLevel(): Float? = if (mic.isRunning) mic.level else null

    /** Elige otro micrófono y lo reabre en el momento. */
    fun setMicDevice(name: String) {
        settings.update { it.copy(stt = it.stt.copy(micDevice = name)) }
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { mic.restart() }.onFailure { Log.e("Micrófono: no pude cambiarlo", it) }
        }
    }

    /**
     * Escucha 3 segundos mientras el usuario habla y ajusta la ganancia para que la voz llegue con buen volumen.
     * Devuelve qué hizo, para mostrarlo.
     */
    suspend fun calibrateMic(): String {
        if (!mic.isRunning) return "El micrófono está cerrado (¿la escucha está pausada?)."
        mic.resetPeak()
        delay(CALIBRATE_MS)
        val peak = mic.rawPeak
        Log.i("Micrófono: calibración, pico $peak en «${mic.openedDevice}»")
        if (peak < MIN_VOICE_PEAK) {
            return "Casi no llega sonido por «${mic.openedDevice}» (pico $peak). Probá otro micrófono de la lista, " +
                "o revisá en Windows: Configuración → Sistema → Sonido → Entrada (que sea el correcto y con volumen), y " +
                "Privacidad → Micrófono → permitir a las aplicaciones de escritorio."
        }
        val gain = Microphone.gainFor(peak)
        settings.update { it.copy(stt = it.stt.copy(micGain = gain)) }
        return "Listo: ganancia ×${"%.1f".format(gain)} (tu voz llegó con pico $peak)."
    }

    /** Un aviso en la bandeja del sistema. */
    fun notify(title: String, message: String) {
        _notices.tryEmit(Notice(title, message))
    }

    /** Guarda el informe en el Escritorio y devuelve la ruta. */
    fun saveDiagnosticReport(): java.io.File = Diagnostics.saveToDesktop(diagnosticReport())

    fun forgetConversation() {
        assistant.memory.clear()
        conversationId = null
        _ui.update { it.copy(conversation = emptyList()) }
    }

    private fun canListen() = !settings.current.listeningPaused && stt != null && mic.isRunning

    /**
     * Si el indicador estaba cerrado, arranca una conversación nueva (el chat
     * se vacía; el LLM conserva su memoria corta igual que antes).
     */
    private fun startConversationIfNeeded() {
        if (conversationId == null || !_ui.value.overlayVisible) {
            conversationId = java.util.UUID.randomUUID().toString()
            _ui.update { it.copy(conversation = emptyList()) }
        }
    }

    private suspend fun voiceSession(first: Boolean = true) {
        try {
            var first = first
            // Modo conversación: después de responder sigue escuchando sin la
            // palabra de activación, hasta que haya silencio o el usuario cierre.
            while (true) {
                _ui.update {
                    it.copy(
                        phase = Phase.LISTENING, overlayVisible = true, transcript = "",
                        status = if (first) "Escuchando…" else "Te sigo escuchando…", confirmQuestion = null,
                    )
                }
                if (first) {
                    Chime.listening()
                    delay(200) // que el sonido no entre en la transcripción
                }
                val silence = if (first) FIRST_LISTEN_TIMEOUT_MS else settings.current.followUpSeconds * 1000L
                val heardAt = System.currentTimeMillis()
                val heard = listenOnce(silence) { partial -> _ui.update { it.copy(transcript = partial) } }
                Log.i("Voz: Vosk oyó «${heard.text.take(120)}» (${heard.audio.size / 16} ms de audio, ${(System.currentTimeMillis() - heardAt) / 1000.0} s)")
                val text = if (heard.text.isBlank()) "" else refine(heard)
                if (text.isBlank()) {
                    val quiet = heard.audio.isNotEmpty() && heard.audio.maxOf { kotlin.math.abs(it.toInt()) } < QUIET_PEAK
                    Log.i("Voz: no se entendió nada" + if (quiet) " (casi no llega sonido del micrófono)" else "")
                    val status = when {
                        quiet -> "No me llega tu voz: elegí el micrófono o subí la ganancia en Configuración → Voz"
                        first -> "No te escuché"
                        else -> ""
                    }
                    _ui.update { it.copy(transcript = "", status = status) }
                    break
                }
                if (!first && isClosingPhrase(text)) {
                    addLine(ChatLine(Speaker.USER, text))
                    val bye = "Cuando quieras."
                    addLine(ChatLine(Speaker.ASSISTANT, bye))
                    _ui.update { it.copy(phase = Phase.SPEAKING, transcript = "") }
                    say(bye)
                    break
                }
                handleCommand(text)
                first = false
                if (!settings.current.conversationMode || !canListen()) break
            }
            _ui.update { it.copy(phase = idlePhase()) }
            scheduleHide()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Sesión de voz", e)
            _ui.update { it.copy(phase = idlePhase(), status = "Error: ${e.message}") }
            scheduleHide()
        }
    }

    private suspend fun handleCommand(text: String, alreadyShown: Boolean = false) {
        if (!alreadyShown) addLine(ChatLine(Speaker.USER, text))
        _ui.update {
            it.copy(
                phase = Phase.THINKING, overlayVisible = true, transcript = "",
                response = "", status = "Pensando…", confirmQuestion = null,
            )
        }
        // Lo cotidiano se resuelve sin el modelo: al instante y sin gastar tokens.
        DirectCommands.parse(text, settings.current.agentName, _ui.value.numbers.isNotEmpty())?.let { command ->
            Log.i("Pedido directo (sin modelo): ${command::class.simpleName}")
            if (command == DirectCommands.LiveMode) {
                // Los pedidos del teléfono nunca prenden el modo en vivo: abre el micrófono de la PC.
                if (kotlin.coroutines.coroutineContext[RemoteRequest.Key] != null) {
                    val reply = "El modo en vivo se prende desde la PC."
                    addLine(ChatLine(Speaker.ASSISTANT, reply))
                    _ui.update { it.copy(phase = Phase.SPEAKING, response = reply, status = "") }
                    return
                }
                toggleLive()
                _ui.update { it.copy(overlayVisible = false, phase = idlePhase(), status = "", transcript = "") }
                // La conversación normal termina acá: el micrófono pasa al modo en vivo.
                throw CancellationException("Modo en vivo")
            }
            val answer = runCatching { runDirect(command) }.onFailure { Log.e("Comando directo", it) }.getOrNull()
            if (answer != null) {
                assistant.remember(text, answer)
                if (settings.current.historyEnabled) {
                    history.add(HistoryEntry(System.currentTimeMillis(), text, answer, listOf("directo"), conversationId.orEmpty()))
                }
                addLine(ChatLine(Speaker.ASSISTANT, answer))
                _ui.update { it.copy(phase = Phase.SPEAKING, response = answer, status = "") }
                say(answer)
                return
            }
        }
        // El pedido corre en su propio job (con el mismo origen: los del teléfono no confirman).
        val origin = kotlin.coroutines.coroutineContext[RemoteRequest.Key]
        val job = scope.launch(origin ?: kotlin.coroutines.EmptyCoroutineContext, start = CoroutineStart.LAZY) {
            try {
                runRequest(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Pedido", e)
                _ui.update { it.copy(phase = idlePhase(), status = "Error: ${e.message}") }
            }
        }
        taskJobs += job
        _ui.update { it.copy(taskRunning = true) }
        // Se anota al terminar el pedido, no al terminar de esperarlo: si la sesión de voz se
        // cancela (se le habla al agente), el pedido sigue en marcha y se lo puede cortar.
        job.invokeOnCompletion {
            taskJobs -= job
            if (taskJobs.isEmpty()) _ui.update { it.copy(taskRunning = false) }
        }
        job.start()
        job.join()
        // Cancelado ("pará", Esc Esc): no hay nada más que decir ni seguir escuchando.
        if (job.isCancelled) throw CancellationException("Pedido cancelado")
    }

    /** Un comando directo, incluidos los que atiende el controlador (rutinas, «otra vez», modos). */
    private suspend fun runDirect(command: DirectCommands.Command): String? = when (command) {
        is DirectCommands.RunRoutine -> runRoutineDirect(command.name)
        DirectCommands.Again -> lastDirect?.let { runDirect(it) } ?: "No tengo nada para repetir."
        is DirectCommands.SetMode -> {
            settings.update { it.copy(agentMode = command.mode) }
            when (command.mode) {
                AgentMode.ACT -> "Listo, vuelvo a hacer las cosas yo."
                AgentMode.GUIDE -> "Modo guía: te muestro dónde está cada cosa y lo hacés vos."
                AgentMode.DRY_RUN -> "Modo prueba: te muestro dónde actuaría, sin hacer clic."
            }
        }
        else -> direct.run(command)
    }.also { if (it != null && command != DirectCommands.Again && command !is DirectCommands.SetMode) lastDirect = command }

    /** Procesa el pedido con el cerebro, lo anota en el historial y dice la respuesta. */
    private suspend fun runRequest(text: String) {
        hooks.start()
        val reply = try {
            // Si ya se resolvió algo parecido, el agente lo ve como guía (sin volver a descubrir el camino).
            assistant.process(text + ExperienceStore.hint(experiences.similar(text))) { progress -> _ui.update { it.copy(status = progress) } }
        } finally {
            hooks.stop()
        }
        ExperienceStore.stepsWorthKeeping(reply.actions)?.let { experiences.record(text, it) }
        rememberActions(reply.actions)
        if (settings.current.historyEnabled) {
            history.add(
                HistoryEntry(
                    timestamp = System.currentTimeMillis(),
                    command = text,
                    response = reply.spoken,
                    actions = reply.actions.map { it.forHistory() },
                    conversationId = conversationId.orEmpty(),
                ),
            )
        }
        reply.error?.let { Log.e("Asistente: $it") }
        addLine(ChatLine(Speaker.ASSISTANT, reply.spoken, reply.actions.filter { it.tool != ToolRouter.LOAD_TOOLS }.map { it.result.lineSequence().first().take(120) }))
        _ui.update { it.copy(phase = Phase.SPEAKING, response = reply.spoken, status = "") }
        say(reply.spoken)
    }

    private fun addLine(line: ChatLine) {
        _ui.update { it.copy(conversation = (it.conversation + line).takeLast(MAX_CHAT_LINES)) }
    }

    /** Escucha una frase con el micrófono compartido y devuelve el texto. */
    private suspend fun listenOnce(
        silenceTimeoutMs: Long = FIRST_LISTEN_TIMEOUT_MS,
        onPartial: (String) -> Unit = {},
    ): Heard {
        val engine = stt ?: return Heard("", ShortArray(0))
        // Con el modo en vivo prendido, el micrófono es suyo.
        if (live.isActive) return Heard("", ShortArray(0))
        val session = engine.newSession(onPartial)
        mic.sink = session
        return try {
            val text = session.await(silenceTimeoutMs = silenceTimeoutMs)
            Heard(text, session.recordedAudio())
        } finally {
            // Si mientras tanto arrancó el modo en vivo, el micrófono ya es suyo: no se lo saca.
            if (mic.sink === session) mic.sink = wakeSink
            session.close()
        }
    }

    private class Heard(val text: String, val audio: ShortArray)

    /**
     * Transcripción final: Vosk ya detectó que hubo una frase; Whisper la
     * vuelve a transcribir con mucha más precisión. Si falla, queda el texto de Vosk.
     */
    private suspend fun refine(heard: Heard): String {
        val t = transcriber ?: return heard.text
        if (heard.audio.size < MIN_WHISPER_SAMPLES) return heard.text
        _ui.update { it.copy(transcript = heard.text, status = "Transcribiendo…") }
        val start = System.currentTimeMillis()
        val result = runCatching { t.transcribe(heard.audio, hint = settings.current.agentName) }
            .onFailure { if (it is CancellationException) throw it else Log.e("Transcripción con ${t.label}", it) }
            .getOrNull()
        Log.i("Voz: ${t.label} → «${result.orEmpty().take(160)}» en ${(System.currentTimeMillis() - start) / 1000.0} s")
        return result?.takeUnless { isWhisperHallucination(it) } ?: heard.text
    }

    /** Graba una frase y devuelve lo que entendió cada motor, para la configuración. */
    suspend fun testTranscription(): String {
        if (!canListen()) return "El micrófono no está disponible o la escucha está pausada."
        Chime.listening()
        delay(200)
        val heard = listenOnce(FIRST_LISTEN_TIMEOUT_MS)
        if (heard.text.isBlank()) return "No escuché nada."
        val t = transcriber ?: return "Vosk: ${heard.text}"
        val whisper = runCatching { t.transcribe(heard.audio, hint = settings.current.agentName) }
            .getOrElse { "error: ${it.message}" }
        return "Vosk: ${heard.text}\n${t.label}: $whisper"
    }

    private suspend fun askConfirmation(question: String): Boolean {
        if (kotlin.coroutines.coroutineContext[RemoteRequest.Key] != null) {
            addLine(ChatLine(Speaker.ASSISTANT, "No hice «$question»: los pedidos del teléfono no pueden confirmar."))
            return false
        }
        val answer = CompletableDeferred<Boolean>()
        pendingConfirmation = answer
        val previous = _ui.value.phase
        _ui.update { it.copy(phase = Phase.CONFIRMING, confirmQuestion = question, overlayVisible = true, status = "") }
        val listener = scope.launch {
            say(question)
            if (stt == null || !mic.isRunning || settings.current.listeningPaused) return@launch
            repeat(2) {
                val heard = listenOnce { partial -> _ui.update { it.copy(transcript = partial) } }.text
                when (parseYesNo(heard)) {
                    true -> { answer.complete(true); return@launch }
                    false -> { answer.complete(false); return@launch }
                    null -> if (heard.isNotBlank()) say("Decime sí o no.")
                }
            }
        }
        val result = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { answer.await() } ?: false
        listener.cancel()
        tts.stop()
        pendingConfirmation = null
        // Contestar la confirmación (clic o voz) no es "usar la PC": el agente sigue enseguida.
        activity.reset()
        _ui.update { it.copy(phase = previous, confirmQuestion = null, status = if (result) "Confirmado" else "Cancelado") }
        return result
    }

    /**
     * Dice [text] con la voz de Windows. Si la voz se cuelga, no traba al asistente: se corta al pasar el
     * tiempo razonable para esa frase y queda en el registro.
     */
    private suspend fun say(text: String) = ttsMutex.withLock {
        val limit = (8_000L + text.length * 120L).coerceAtMost(120_000L)
        val done = withTimeoutOrNull(limit) {
            runCatching { tts.speak(text, settings.current.voice) }
                .onFailure { if (it is CancellationException) throw it else Log.e("Voz", it) }
        }
        if (done == null) {
            tts.stop()
            Log.i("Voz: la voz de Windows no terminó en ${limit / 1000} s; se cortó")
        }
    }

    private fun scheduleHide(afterMs: Long = HIDE_AFTER_MS) {
        hideJob?.cancel()
        hideJob = scope.launch {
            delay(afterMs)
            _ui.update { if (it.phase == Phase.IDLE || it.phase == Phase.PAUSED) it.copy(overlayVisible = false) else it }
        }
    }

    private fun idlePhase() = if (settings.current.listeningPaused) Phase.PAUSED else Phase.IDLE

    private suspend fun onAlert(alert: ScheduledAlert) {
        val message = if (alert.isReminder) "Recordatorio: ${alert.label}" else "Terminó el temporizador: ${alert.label}"
        _notices.emit(Notice(if (alert.isReminder) "Recordatorio" else "Temporizador", message))
        Chime.alarm()
        delay(1_500)
        if (_ui.value.phase == Phase.IDLE || _ui.value.phase == Phase.PAUSED) say(message)
    }

    // ------------------------------------------------------- Configuración

    suspend fun voices(): List<VoiceInfo> = runCatching { tts.voices() }.getOrElse {
        Log.e("Voces SAPI", it)
        emptyList()
    }

    suspend fun testVoice() = say("Hola, soy ${settings.current.agentName}. Así sueno con esta configuración.")

    fun shutdown() {
        runCatching { live.stop() }
        liveHooks.stop()
        liveHotkey.unregister()
        runCatching { livePlayer.close() }
        releaseHeldInputs()
        hotkey.unregister()
        mic.stop()
        wakeSink.replace(null)
        tts.stop()
        (tts as? SapiTextToSpeech)?.close()
        localWhisper?.close()
        mcp.stopAll()
        phone.stop()
        shell.close()
        scope.cancel()
    }

    private fun systemPrompt(s: AppSettings): String {
        val now = LocalDateTime.now().format(
            DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Locale.forLanguageTag("es-AR")),
        )
        return """
            Sos ${s.agentName}, un asistente de voz que vive en una computadora con Windows. El usuario te
            habla en español rioplatense y vos respondés para ser escuchado en voz alta: frases cortas,
            naturales, sin markdown, listas ni emojis.

            Fecha y hora actual: $now.

            Cuando el usuario pida algo de la computadora (abrir o cerrar programas, abrir carpetas, páginas web, volumen,
            música, temporizadores, recordatorios, bloquear, apagar), usá la herramienta correspondiente.
            Para preguntas generales respondé vos mismo en una o dos frases. No inventes acciones que no
            tenés; si algo no se puede, decilo.

            Para usar programas: si los botones tienen nombre, preferí screen_read y screen_tap, que son más
            rápidos y exactos. Para dibujar, arrastrar, jugar o tocar cosas sin nombre, usá computer: mirá la
            captura, usá element si hay una marca con número o coordenadas x,y. Después de cada acción recibís
            una captura nueva. Seguí hasta terminar toda la tarea sin pedir permiso para cada paso. Si podés
            resolverlo con un atajo de teclado o con una herramienta directa (open_app, open_url), preferí eso.
            Para varias acciones seguidas en el mismo programa usá do_steps en una sola llamada.
            Si te piden mostrar ideas o pasos en pantalla, usá overlay_card y tildá cada viñeta con overlay_check a medida que la hacés.
            Si te piden que les enseñes ("enseñame", "mostrame cómo", "dónde está"), no lo hagas vos: marcá el control con overlay_mark (con número de paso), explicalo en una frase y llamá wait_for_user. Seguí con el próximo paso cuando vuelva.
            Si no conocés el programa: primero app_notes_read; después screen_read para ver menús y botones; si hace falta, read_web_page con la ayuda oficial. Cuando aprendas dónde está algo o un atajo útil, guardalo con app_notes_save.
            Si el usuario agrega algo mientras trabajás, tenelo en cuenta desde el paso siguiente.
            Antes de decir que terminaste una tarea en pantalla, comprobá cómo quedó (screen_read o una captura): si no se
            cumplió, seguí o decí qué faltó. Nunca digas «listo» sin haberlo comprobado.
            Si te piden guardar lo que hiciste como rutina, usá save_routine; para repetirla, run_routine.
            ${modePrompt(s.agentMode)}
            ${if (hasVision()) "" else NO_VISION_NOTE}
            Nunca borres archivos ni envíes mensajes o compras sin que el usuario lo haya pedido explícitamente.

            Hacé las cosas vos con las herramientas: no le expliques al usuario los pasos para que los haga él.
            Para manejar un programa sin ver la pantalla, usá screen_read (lista numerada de botones y campos de
            la ventana activa), screen_tap y screen_type; para atajos comunes (pestañas, guardar, copiar), app_command.
            Si no tenés la herramienta que hace falta, pedila con load_tools antes de decir que no podés.
            Si te falta un dato (por ejemplo, el nombre de un archivo), preguntalo en una sola frase corta.
            Si una acción fue cancelada o bloqueada por el usuario, no la reintentes por otro camino.
            Al terminar, resumí en una frase lo que hiciste.
        """.trimIndent() + s.customInstructions.trim().let { if (it.isEmpty()) "" else "\n\nInstrucciones del usuario: $it" }
    }

    private companion object {
        /** Va con cada tarea del modo en vivo: los modelos chicos se rendían sin intentar. */
        const val TASK_NOTE = "\n\n(Nota de la app) Hacelo vos con las herramientas, paso a paso, aunque sea largo: no " +
            "respondas que no podés sin haberlo intentado. Si el programa tiene integración (list_integrations / " +
            "install_integration, por ejemplo blender, excel o word), usala: es mucho más precisa que manejar la pantalla."

        /** Por debajo de este pico (de 32.767) no hubo voz cerca del micrófono. */
        private const val QUIET_PEAK = 300
        private const val MIN_VOICE_PEAK = 120
        private const val CALIBRATE_MS = 3_000L
        const val NO_VISION_NOTE = "No ves la pantalla: usá screen_read y screen_tap. Si te piden dibujar, jugar o tocar algo sin " +
            "nombre, explicá que hace falta un modelo con visión en Configuración → Cerebro → Modelo para controlar la pantalla."
        const val BOARD_PRUNE_MS = 500L
        const val LIVE_ERROR_SHOWN_MS = 6_000L
        const val CONFIRM_TIMEOUT_MS = 20_000L
        const val HIDE_AFTER_MS = 6_000L
        const val TYPED_HIDE_AFTER_MS = 30_000L
        const val FIRST_LISTEN_TIMEOUT_MS = 6_000L
        const val MAX_CHAT_LINES = 40
        /** Menos de 0,3 s de audio no vale la pena mandarlo a Whisper. */
        const val MIN_WHISPER_SAMPLES = 4_800
        const val NUMBERS_VISIBLE_MS = 30_000L
        const val SETTINGS_DEBOUNCE_MS = 800L
    }
}

/**
 * Sink del micrófono para la palabra de activación. Sincroniza el reemplazo
 * del motor (al cambiar la configuración) con el procesamiento de cuadros.
 */
private class WakeSink(private val onDetected: () -> Unit) : AudioSink {
    private var engine: WakeWordEngine? = null
    private var lastDetection = 0L

    @Synchronized
    fun replace(next: WakeWordEngine?) {
        engine?.let { runCatching { it.close() } }
        engine = next
    }

    @Synchronized
    override fun onFrame(frame: ShortArray) {
        val e = engine ?: return
        val detected = runCatching { e.process(frame) }.getOrDefault(false)
        val now = System.currentTimeMillis()
        if (detected && now - lastDetection > 1_500) {
            lastDetection = now
            onDetected()
        }
    }
}
