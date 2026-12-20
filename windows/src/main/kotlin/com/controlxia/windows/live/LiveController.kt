package com.controlxia.windows.live

import com.controlxia.brain.agent.ToolGate
import com.controlxia.brain.live.LiveEvent
import com.controlxia.brain.live.LiveException
import com.controlxia.brain.live.LiveProvider
import com.controlxia.brain.live.LiveSetup
import com.controlxia.brain.live.RealtimeSession
import com.controlxia.brain.llm.ToolCall as LlmToolCall
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.PermissionStore
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.tool
import com.controlxia.windows.assistant.Log
import com.controlxia.windows.input.UI_CATEGORIES
import com.controlxia.windows.input.UserActivity
import com.controlxia.windows.overlay.OverlayBoard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class LiveState { OFF, CONNECTING, LISTENING, THINKING, SPEAKING, ACTING, USER_HAS_CONTROL, CONFIRMING, ERROR }

data class LiveUi(
    val state: LiveState = LiveState.OFF,
    /** Lo que dijo el usuario en este turno (transcripción). */
    val userText: String = "",
    /** Lo que dijo el agente en este turno. */
    val modelText: String = "",
    val status: String = "",
    val sharingScreen: Boolean = false,
    val muted: Boolean = false,
    val elapsedSeconds: Long = 0,
    /** Lo que queda del límite diario; null = sin límite. */
    val remainingSeconds: Long? = null,
    /** Volumen del micrófono, de 0 a 1. */
    val level: Float = 0f,
    val confirmQuestion: String? = null,
    /** La última acción y cómo salió (se muestra en el indicador: si algo no se hizo, se ve por qué). */
    val lastAction: String = "",
    val lastActionOk: Boolean = true,
)

/** El audio de la PC: micrófono y parlantes. */
interface LiveAudio {
    fun startCapture(onFrame: (ShortArray) -> Unit)
    fun stopCapture()
    fun play(pcm: ByteArray)
    fun clearPlayback()
    val isPlaying: Boolean
    /** Vuelve a tomar el micrófono si otro consumidor se lo quedó (o lo arranca si se apagó). */
    fun reclaim() {}
}

/** De dónde salen los cuadros de la pantalla; null si no hay (no se manda la pantalla). */
fun interface FrameSource {
    fun next(force: Boolean): Frame?
}

data class LiveConfig(
    val provider: LiveProvider,
    val model: String,
    val apiKey: String,
    val voice: String,
    val agentName: String,
    val customInstructions: String,
)

/**
 * El modo en vivo: una conversación de voz continua con el agente, que ve la pantalla y usa las mismas herramientas
 * (con los mismos permisos) que el asistente normal. Esta clase junta el micrófono, la sesión con el servicio,
 * la voz de salida y la ejecución de herramientas, y se asegura de que las confirmaciones las haga la app.
 */
class LiveController(
    private val scope: CoroutineScope,
    private val sessionFactory: (LiveProvider) -> RealtimeSession,
    private val config: () -> LiveConfig?,
    private val tools: () -> List<Tool>,
    permissions: PermissionStore,
    private val audio: LiveAudio,
    /** Se pregunta al iniciar: el ajuste "mandar la pantalla" puede cambiar entre una sesión y otra. */
    private val frameSource: () -> FrameSource?,
    private val activity: UserActivity,
    private val confirmer: LiveConfirmer,
    private val usage: LiveUsage,
    private val dailyMinutes: () -> Int,
    private val board: OverlayBoard,
    private val onExchange: (user: String, model: String) -> Unit = { _, _ -> },
    private val bargeInLevel: () -> Int = { 1_800 },
    /** Quien hace las tareas largas (do_task); null = no se ofrecen. */
    private val tasks: TaskBackend? = null,
    /** Lo que el agente anotó de un programa (por nombre de proceso); se le muestra al volver a usarlo. */
    private val notes: (String) -> String = { "" },
    /** Nombre del programa que está en primer plano; null si no se sabe. */
    private val foreground: () -> String? = { null },
    /** Corre antes de cada herramienta ya autorizada (ej. el modo guía): null para seguir, o el motivo para no hacerla. */
    private val beforeAction: suspend (com.controlxia.brain.tools.Tool, com.controlxia.brain.llm.ToolCall) -> String? = { _, _ -> null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _ui = MutableStateFlow(LiveUi())
    val ui: StateFlow<LiveUi> = _ui.asStateFlow()

    @Volatile private var active = false
    @Volatile private var frames: FrameSource? = null
    /** Lo que va haciendo la tarea en segundo plano; se muestra cuando no hay otra cosa más urgente. */
    @Volatile private var taskStatus = ""
    private var lastNotesApp: String? = null
    val isActive: Boolean get() = active

    /** La puerta de herramientas de esta sesión (también la usa el do_steps del modo en vivo). */
    val gate = ToolGate(
        permissions, confirmer, maxIdenticalCalls = MAX_IDENTICAL_CALLS,
        beforeRun = { tool, call ->
            beforeAction(tool, call) ?: if (tool.categoryFor(call.arguments) in UI_CATEGORIES) waitForUser() else null
        },
    )

    /** Si el usuario está usando la PC, espera a que pare; devuelve el motivo si se rindió. */
    suspend fun waitForUser(): String? {
        if (activity.isActive()) setState(LiveState.USER_HAS_CONTROL, "Tu turno: estás usando la PC")
        return if (activity.awaitIdle()) null else "No lo hice: el usuario siguió usando la PC más de un minuto."
    }

    @Volatile private var session: RealtimeSession? = null
    private val echo = EchoGate()
    private val jobs = mutableListOf<Job>()
    /** Cada sesión tiene su cola: lo que quedó pendiente al cortar no corre en la sesión siguiente. */
    @Volatile private var calls = Channel<LiveEvent.ToolCall>(Channel.UNLIMITED)
    /** Sube con cada [start] y cada [stop]: así un start que sigue conectando sabe que lo cortaron. */
    @Volatile private var generation = 0
    @Volatile private var running: Pair<String, Job>? = null
    private val cancelledIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var queued = 0
    private var frameJob: Job? = null
    private var failures = 0
    private var pendingSeconds = 0L

    private val userBuf = StringBuilder()
    private val modelBuf = StringBuilder()
    private var newTurn = true
    private var micFrames = 0

    // Salud de la sesión: si no llega audio o nada pasa, se ve en pantalla y queda en el registro.
    @Volatile private var lastMicAt = 0L
    @Volatile private var peakLevel = 0.0
    @Volatile private var heardAnything = false
    /** Cuadros que se mandaron en silencio (mudo, confirmación o eco mientras habla el agente). */
    @Volatile private var silencedFrames = 0
    private val eventCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** null = arrancó; si no, el mensaje para mostrar o decir. */
    suspend fun start(): String? {
        if (active) return null
        if (usage.remainingSeconds(dailyMinutes()) <= 0) return "Ya usaste los minutos de hoy del modo en vivo."
        val cfg = config()
            ?: return "Para el modo en vivo necesito una clave de Gemini u OpenAI, o elegí «Groq o modelo local» en Configuración → En vivo."
        frames = frameSource()
        val setup = LiveSetup(
            model = cfg.model,
            apiKey = cfg.apiKey,
            instructions = LivePrompt.build(cfg.agentName, cfg.customInstructions, sendScreen = frames != null),
            tools = offeredTools().map { it.spec },
            voice = cfg.voice,
            googleSearch = cfg.provider == LiveProvider.GEMINI,
        )
        val mine = ++generation
        calls = Channel(Channel.UNLIMITED)
        queued = 0
        gate.reset()
        cancelledIds.clear()
        userBuf.clear(); modelBuf.clear(); newTurn = true; failures = 0; pendingSeconds = 0
        lastMicAt = clock(); reclaims = 0; peakLevel = 0.0; heardAnything = false; eventCounts.clear(); micFrames = 0; silencedFrames = 0
        _ui.value = LiveUi(state = LiveState.CONNECTING, status = "Conectando…", sharingScreen = frames != null)
        val s = sessionFactory(cfg.provider)
        val connectAt = System.currentTimeMillis()
        Log.i("En vivo: arranca ${cfg.provider} · modelo ${cfg.model.ifBlank { "(el del cerebro)" }} · ${setup.tools.size} herramientas · pantalla ${frames != null}")
        try {
            s.connect(setup)
            Log.i("En vivo: conectado en ${(System.currentTimeMillis() - connectAt) / 1000.0} s")
        } catch (e: CancellationException) {
            s.close()
            throw e
        } catch (e: Exception) {
            s.close()
            val message = if (e is LiveException) e.message.orEmpty() else "No pude conectar: ${e.message}"
            Log.e("En vivo: no conectó", e)
            _ui.value = LiveUi(state = LiveState.ERROR, status = message)
            return message
        }
        if (mine != generation) {
            // Lo cortaron (■, Esc Esc, atajo) mientras conectaba: no se enciende nada.
            s.close()
            return null
        }
        session = s
        active = true
        try {
            audio.play(Tones.START)
            audio.startCapture(::onMic)
        } catch (e: Exception) {
            val message = "No pude abrir el micrófono: ${e.message}"
            stop(message)
            _ui.update { it.copy(state = LiveState.ERROR) }
            return message
        }
        jobs += scope.launch { s.events.collect { handle(it) } }
        val queue = calls
        jobs += scope.launch { for (call in queue) runToolCall(call) }
        jobs += scope.launch { watchConfirmations() }
        jobs += scope.launch { tick() }
        frames?.let { source -> if (s.capabilities.continuousVideo) jobs += scope.launch { streamFrames(s, source) } }
        _ui.update { it.copy(state = LiveState.LISTENING, status = "") }
        return null
    }

    fun stop(reason: String = "") {
        val wasActive = active
        generation++
        active = false
        calls.cancel()
        taskStatus = ""
        lastNotesApp = null
        tasks?.stop()
        jobs.forEach { it.cancel() }
        jobs.clear()
        running?.second?.cancel()
        running = null
        frameJob?.cancel()
        frameJob = null
        queued = 0
        if (wasActive) {
            audio.stopCapture()
            audio.clearPlayback()
            audio.play(Tones.STOP)
        }
        session?.close()
        session = null
        if (pendingSeconds > 0) usage.add(pendingSeconds)
        pendingSeconds = 0
        board.clear()
        _ui.value = LiveUi(state = LiveState.OFF, status = reason)
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        session?.sendText(text)
    }

    /** El usuario movió el mouse o tocó una tecla (lo avisan los hooks de entrada). */
    fun onUserInput() = activity.onUserInput()

    /** Esc dos veces seguidas: corta todo, incluso una herramienta en marcha. */
    fun onDoubleEsc() = stop("Paré.")

    fun setMuted(muted: Boolean) {
        _ui.update { it.copy(muted = muted) }
    }

    /** La herramienta con la que el modelo cierra el modo en vivo. */
    fun endLiveTool(): Tool = tool(
        "end_live",
        "Termina el modo en vivo. Usala cuando el usuario diga que terminaron o que ya está.",
        ActionCategory.INFO,
    ) {
        stop("Listo, salgo del modo en vivo.")
        ToolResult("ok")
    }

    private val taskTools: List<Tool> by lazy {
        tasks?.let { liveTaskTools(it, ::onTaskProgress, ::onTaskDone) }.orEmpty()
    }

    private fun offeredTools(): List<Tool> = (tools() + endLiveTool() + taskTools).distinctBy { it.spec.name }

    private fun onTaskProgress(text: String) {
        taskStatus = text
        if (!active) return
        _ui.update { if (it.state == LiveState.CONFIRMING) it else it.copy(status = text) }
    }

    /** La tarea terminó: se le avisa al modelo de voz para que se lo cuente al usuario. */
    private fun onTaskDone(summary: String) {
        taskStatus = ""
        if (!active) return
        _ui.update { if (it.state == LiveState.CONFIRMING) it else it.copy(status = "") }
        session?.sendText("(Aviso de la app, no del usuario) La tarea terminó: $summary")
        // Sin video continuo, el modelo ve cómo quedó la pantalla recién con el próximo cuadro.
        scheduleFrame()
    }

    // ------------------------------------------------------------------ Micrófono

    private fun onMic(frame: ShortArray) {
        val s = session ?: return
        lastMicAt = clock()
        val raw = rms(frame)
        if (raw > peakLevel) peakLevel = raw
        if (++micFrames % LEVEL_EVERY == 0) {
            val level = (raw / 32768.0 * LEVEL_GAIN).toFloat().coerceIn(0f, 1f)
            _ui.update { it.copy(level = level) }
        }
        val out = when {
            _ui.value.muted -> ShortArray(frame.size)
            confirmer.listening -> {
                // La pregunta de confirmación la contesta el usuario a la app, no al servidor.
                confirmer.onFrame(frame)
                ShortArray(frame.size)
            }
            else -> {
                echo.bargeInLevel = bargeInLevel()
                echo.filter(frame, audio.isPlaying)
            }
        }
        if (out !== frame) silencedFrames++
        s.sendAudio(out)
    }

    // ------------------------------------------------------------------ Eventos del servidor

    private suspend fun handle(event: LiveEvent) {
        event::class.simpleName?.let { name -> eventCounts.merge(name, 1, Int::plus) }
        when (event) {
            is LiveEvent.Working -> {
                if (running == null && queued == 0) setState(if (event.listening) LiveState.LISTENING else LiveState.THINKING, event.text)
            }
            is LiveEvent.AudioOut -> {
                failures = 0
                // Mientras se espera una confirmación, el agente no habla: lo que diga no se reproduce.
                if (!confirmer.listening) {
                    audio.play(event.pcm24k)
                    setState(LiveState.SPEAKING)
                }
            }
            LiveEvent.Interrupted -> {
                audio.clearPlayback()
                setState(LiveState.LISTENING)
                sendFrameNow()
            }
            is LiveEvent.UserTranscript -> {
                heardAnything = true
                startTurnIfNeeded()
                if (event.final) {
                    userBuf.setLength(0)
                    userBuf.append(event.text.trim())
                    Log.i("En vivo: oí «${event.text.trim().take(160)}»")
                    gate.resetRepeats()
                } else {
                    userBuf.append(event.text)
                }
                publishText()
            }
            is LiveEvent.ModelTranscript -> {
                startTurnIfNeeded()
                if (event.final) {
                    modelBuf.setLength(0)
                    modelBuf.append(event.text.trim())
                } else {
                    modelBuf.append(event.text)
                }
                publishText()
            }
            is LiveEvent.ToolCall -> {
                queued++
                calls.trySend(event)
            }
            is LiveEvent.ToolCancel -> cancelCalls(event.ids)
            LiveEvent.TurnComplete -> {
                failures = 0
                gate.resetRepeats()
                val user = userBuf.toString().trim()
                val model = modelBuf.toString().trim()
                if (user.isNotEmpty() || model.isNotEmpty()) onExchange(user, model)
                if (model.isNotEmpty()) Log.i("En vivo: dijo «${model.take(160)}»")
                newTurn = true
                if (running == null && queued == 0) setState(LiveState.LISTENING)
            }
            is LiveEvent.Usage -> Unit
            is LiveEvent.GoingAway -> reconnectOrStop()
            is LiveEvent.Failed -> {
                Log.i("En vivo: falló la sesión — ${event.message}")
                if (event.retryable && failures++ == 0) reconnectOrStop() else stop(if (event.retryable) CUT_MESSAGE else event.message)
            }
            LiveEvent.Closed -> stop("Se cerró la conexión del modo en vivo.")
        }
    }

    private fun startTurnIfNeeded() {
        if (!newTurn) return
        newTurn = false
        userBuf.setLength(0)
        modelBuf.setLength(0)
    }

    private fun publishText() {
        _ui.update { it.copy(userText = userBuf.toString().trim(), modelText = modelBuf.toString().trim()) }
    }

    private suspend fun reconnectOrStop() {
        val s = session ?: return
        try {
            s.reconnect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Modo en vivo: reconexión", e)
            stop(CUT_MESSAGE)
        }
    }

    // ------------------------------------------------------------------ Herramientas

    private fun cancelCalls(ids: List<String>) {
        for (id in ids) {
            val current = running
            if (current != null && current.first == id) current.second.cancel() else cancelledIds += id
        }
    }

    private suspend fun runToolCall(call: LiveEvent.ToolCall) {
        queued--
        if (cancelledIds.remove(call.id)) {
            reply(call, ToolResult("Cancelado.", isError = true))
            return
        }
        val tool = offeredTools().firstOrNull { it.spec.name == call.name }
        // Con una tarea en marcha, el mouse y el teclado son suyos: el modelo de voz la corrige o la frena, no compite con ella.
        if (tool != null && tasks?.running == true && tool.categoryFor(call.arguments) in UI_CATEGORIES) {
            reply(call, ToolResult(TASK_BUSY_MESSAGE, isError = true))
            if (queued == 0 && active) setState(LiveState.LISTENING)
            return
        }
        setState(LiveState.ACTING, tool?.progressText(call.arguments).orEmpty())
        val job = scope.launch {
            val outcome = gate.run(tool, LlmToolCall(call.id, call.name, call.arguments), onProgress = { text -> setState(LiveState.ACTING, text) })
            noteAction(call.name, tool?.progressText(call.arguments).orEmpty(), outcome.result)
            reply(call, withNotes(call.name, outcome.result))
        }
        running = call.id to job
        job.join()
        running = null
        if (job.isCancelled && active) reply(call, ToolResult("Cancelado.", isError = true))
        // Sin video continuo, el modelo ve cómo quedó la pantalla recién después de cada acción sobre ella.
        if (active && tool != null && tool.categoryFor(call.arguments) in UI_CATEGORIES) scheduleFrame()
        if (queued == 0 && active) setState(LiveState.LISTENING)
    }

    /** Deja anotado (en pantalla y en el registro) qué se hizo y, si falló, por qué. */
    private fun noteAction(name: String, label: String, result: ToolResult) {
        val text = result.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(140)
        Log.i("En vivo: $name ${if (result.isError) "FALLÓ" else "ok"} — $text")
        if (name == "end_live") return
        val shown = if (result.isError) text.ifBlank { "No se pudo." } else label.ifBlank { text }.ifBlank { name }
        _ui.update { it.copy(lastAction = shown, lastActionOk = !result.isError) }
    }

    /** Si el programa en primer plano cambió y el agente tiene notas de él, se las suma al resultado. */
    private fun withNotes(toolName: String, result: ToolResult): ToolResult {
        if (toolName.startsWith("app_notes")) return result
        val app = runCatching(foreground).getOrNull()?.lowercase()?.takeIf { it.isNotBlank() } ?: return result
        if (app == lastNotesApp) return result
        lastNotesApp = app
        val text = runCatching { notes(app) }.getOrDefault("").trim()
        if (text.isEmpty()) return result
        return result.copy(text = result.text + "\n\nNotas guardadas sobre $app:\n$text")
    }

    // ------------------------------------------------------------------ Confirmaciones, pantalla y tiempo

    /** Mientras hay una pregunta pendiente, la pantalla la muestra y el agente se calla. */
    private suspend fun watchConfirmations() {
        confirmer.pending.collect { question ->
            if (!active) return@collect
            if (question != null) {
                audio.clearPlayback()
                _ui.update { it.copy(state = LiveState.CONFIRMING, confirmQuestion = question, status = "Esperando tu respuesta") }
            } else {
                _ui.update {
                    // Sin pregunta pendiente (ej. al arrancar) no hay nada que limpiar: no se borra el estado de otro.
                    if (it.confirmQuestion == null && it.state != LiveState.CONFIRMING) return@update it
                    it.copy(
                        confirmQuestion = null,
                        status = "",
                        state = if (it.state == LiveState.CONFIRMING) (if (running != null) LiveState.ACTING else LiveState.LISTENING) else it.state,
                    )
                }
            }
        }
    }

    /** Video continuo: un cuadro cada [RealtimeSession.capabilities] intervalo, solo si la pantalla cambió. */
    private suspend fun streamFrames(s: RealtimeSession, source: FrameSource) {
        while (true) {
            source.next(false)?.let { s.sendFrame(it.jpeg) }
            delay(s.capabilities.minFrameIntervalMs)
        }
    }

    /** Manda un cuadro ya (solo sin video continuo). False si no había qué mandar o el servicio lo descartó por el ritmo. */
    private fun sendFrameNow(): Boolean {
        val s = session ?: return false
        val source = frames ?: return false
        if (s.capabilities.continuousVideo) return false
        return source.next(true)?.let { s.sendFrame(it.jpeg) } ?: false
    }

    /**
     * Un cuadro poco después de la última acción (si vienen varias seguidas, solo cuenta la última). Si el servicio lo
     * descarta por el ritmo, se reintenta cuando se pueda: es la única forma en que el modelo ve el resultado.
     */
    private fun scheduleFrame() {
        val s = session ?: return
        if (frames == null || s.capabilities.continuousVideo) return
        frameJob?.cancel()
        frameJob = scope.launch {
            delay(AFTER_ACTION_FRAME_MS)
            var retries = 0
            while (active && !sendFrameNow() && retries++ < MAX_FRAME_RETRIES) delay(s.capabilities.minFrameIntervalMs)
        }
    }

    /** Cada segundo: el tiempo de la sesión, lo que queda del día y el corte al llegar al límite. */
    private suspend fun tick() {
        var elapsed = 0L
        while (true) {
            delay(1_000)
            elapsed++
            pendingSeconds++
            if (pendingSeconds >= SAVE_USAGE_EVERY_S) {
                usage.add(pendingSeconds)
                pendingSeconds = 0
            }
            val remaining = usage.remainingSeconds(dailyMinutes()).let { if (it == Long.MAX_VALUE) null else it - pendingSeconds }
            _ui.update { it.copy(elapsedSeconds = elapsed, remainingSeconds = remaining) }
            checkHealth(elapsed)
            if (remaining != null && remaining <= 0) {
                stop("Llegaste al límite de minutos de hoy.")
                return
            }
        }
    }

    private var reclaims = 0

    /**
     * Cada segundo: si el micrófono dejó de mandar audio (otro lo tomó o se apagó) se lo recupera; si no hay voz
     * o no se oye nada, se avisa en pantalla. Cada 10 s deja un resumen en el registro para el informe.
     */
    private fun checkHealth(elapsed: Long) {
        if (!active) return
        val silentFor = clock() - lastMicAt
        if (silentFor > MIC_STALL_MS) {
            if (reclaims < MAX_RECLAIMS) {
                reclaims++
                Log.i("En vivo: no llega audio del micrófono hace ${silentFor / 1000} s; lo vuelvo a tomar")
                runCatching { audio.reclaim() }.onFailure { Log.e("En vivo: no pude retomar el micrófono", it) }
            }
            if (_ui.value.state == LiveState.LISTENING) {
                _ui.update { it.copy(status = "No me llega audio del micrófono. Revisá que esté conectado y permitido en Windows.") }
            }
        } else if (elapsed >= QUIET_HINT_S && !heardAnything && _ui.value.state == LiveState.LISTENING && _ui.value.status.isBlank() &&
            peakLevel < QUIET_LEVEL
        ) {
            _ui.update { it.copy(status = "Casi no te oigo: elegí el micrófono o subí la ganancia en Configuración → Voz") }
        }
        if (elapsed % HEALTH_LOG_EVERY_S == 0L) {
            val events = eventCounts.entries.sortedBy { it.key }.joinToString { "${it.key} ${it.value}" }.ifBlank { "ninguno" }
            Log.i(
                "En vivo: ${elapsed} s · ${_ui.value.state} · micrófono ${micFrames} cuadros, último hace ${silentFor} ms, " +
                    "volumen máx ${peakLevel.toInt()}, en silencio ${silencedFrames} (sonando ${audio.isPlaying}, " +
                    "confirmando ${confirmer.listening}, mudo ${_ui.value.muted}) · eventos: $events",
            )
            peakLevel = 0.0
        }
    }

    private fun reply(call: LiveEvent.ToolCall, result: ToolResult) {
        session?.sendToolResult(call.id, call.name, result)
    }

    /** Mientras se espera una confirmación, el estado sigue siendo CONFIRMING pase lo que pase. */
    private fun setState(state: LiveState, status: String = "") {
        if (!active) return
        _ui.update { it.copy(state = if (confirmer.listening) LiveState.CONFIRMING else state, status = status.ifBlank { if (tasks?.running == true) taskStatus else "" }) }
    }

    private companion object {
        const val MAX_IDENTICAL_CALLS = 50
        const val LEVEL_EVERY = 3
        /** El volumen de la voz suele quedar muy abajo del máximo: se amplifica para que el orbe se mueva. */
        const val LEVEL_GAIN = 6.0
        const val MIC_STALL_MS = 3_000L
        const val MAX_RECLAIMS = 3
        const val QUIET_HINT_S = 20L
        /** Por debajo de este volumen (de 32.768) en 10 s, no hubo nadie hablando cerca del micrófono. */
        const val QUIET_LEVEL = 300.0
        const val HEALTH_LOG_EVERY_S = 10L
        const val AFTER_ACTION_FRAME_MS = 300L
        const val MAX_FRAME_RETRIES = 2
        const val SAVE_USAGE_EVERY_S = 10
        const val CUT_MESSAGE = "Se cortó la conexión del modo en vivo."
    }
}
