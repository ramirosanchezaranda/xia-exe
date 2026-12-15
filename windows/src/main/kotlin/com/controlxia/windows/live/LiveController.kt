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
)

/** El audio de la PC: micrófono y parlantes. */
interface LiveAudio {
    fun startCapture(onFrame: (ShortArray) -> Unit)
    fun stopCapture()
    fun play(pcm: ByteArray)
    fun clearPlayback()
    val isPlaying: Boolean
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
    private val frames: FrameSource?,
    private val activity: UserActivity,
    private val confirmer: LiveConfirmer,
    private val usage: LiveUsage,
    private val dailyMinutes: () -> Int,
    private val board: OverlayBoard,
    private val onExchange: (user: String, model: String) -> Unit = { _, _ -> },
    private val bargeInLevel: () -> Int = { 1_800 },
) {
    private val _ui = MutableStateFlow(LiveUi())
    val ui: StateFlow<LiveUi> = _ui.asStateFlow()

    @Volatile private var active = false
    val isActive: Boolean get() = active

    /** La puerta de herramientas de esta sesión (también la usa el do_steps del modo en vivo). */
    val gate = ToolGate(
        permissions, confirmer, maxIdenticalCalls = MAX_IDENTICAL_CALLS,
        beforeRun = { tool, call ->
            if (tool.categoryFor(call.arguments) in UI_CATEGORIES && !activity.awaitIdle()) {
                "No lo hice: el usuario siguió usando la PC más de un minuto."
            } else {
                null
            }
        },
    )

    @Volatile private var session: RealtimeSession? = null
    private val echo = EchoGate()
    private val jobs = mutableListOf<Job>()
    private val calls = Channel<LiveEvent.ToolCall>(Channel.UNLIMITED)
    @Volatile private var running: Pair<String, Job>? = null
    private val cancelledIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var queued = 0
    private var failures = 0

    private val userBuf = StringBuilder()
    private val modelBuf = StringBuilder()
    private var newTurn = true
    private var micFrames = 0

    /** null = arrancó; si no, el mensaje para mostrar o decir. */
    suspend fun start(): String? {
        if (active) return null
        if (usage.remainingSeconds(dailyMinutes()) <= 0) return "Ya usaste los minutos de hoy del modo en vivo."
        val cfg = config()
            ?: return "Para el modo en vivo necesito una clave de Gemini (o OpenAI). Cargala en Configuración → En vivo."
        val setup = LiveSetup(
            model = cfg.model,
            apiKey = cfg.apiKey,
            instructions = LivePrompt.build(cfg.agentName, cfg.customInstructions, sendScreen = frames != null),
            tools = offeredTools().map { it.spec },
            voice = cfg.voice,
            googleSearch = cfg.provider == LiveProvider.GEMINI,
        )
        gate.reset()
        cancelledIds.clear()
        userBuf.clear(); modelBuf.clear(); newTurn = true; failures = 0
        _ui.value = LiveUi(state = LiveState.CONNECTING, status = "Conectando…", sharingScreen = frames != null)
        val s = sessionFactory(cfg.provider)
        try {
            s.connect(setup)
        } catch (e: CancellationException) {
            s.close()
            throw e
        } catch (e: Exception) {
            s.close()
            val message = if (e is LiveException) e.message.orEmpty() else "No pude conectar: ${e.message}"
            _ui.value = LiveUi(state = LiveState.ERROR, status = message)
            return message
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
        jobs += scope.launch { for (call in calls) runToolCall(call) }
        _ui.update { it.copy(state = LiveState.LISTENING, status = "") }
        return null
    }

    fun stop(reason: String = "") {
        val wasActive = active
        active = false
        jobs.forEach { it.cancel() }
        jobs.clear()
        running?.second?.cancel()
        running = null
        queued = 0
        if (wasActive) {
            audio.stopCapture()
            audio.clearPlayback()
            audio.play(Tones.STOP)
        }
        session?.close()
        session = null
        board.clear()
        _ui.value = LiveUi(state = LiveState.OFF, status = reason)
    }

    fun sendText(text: String) {
        if (text.isBlank()) return
        session?.sendText(text)
    }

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

    private fun offeredTools(): List<Tool> = (tools() + endLiveTool()).distinctBy { it.spec.name }

    // ------------------------------------------------------------------ Micrófono

    private fun onMic(frame: ShortArray) {
        val s = session ?: return
        if (++micFrames % LEVEL_EVERY == 0) {
            val level = (rms(frame) / 32768.0).toFloat().coerceIn(0f, 1f)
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
        s.sendAudio(out)
    }

    // ------------------------------------------------------------------ Eventos del servidor

    private suspend fun handle(event: LiveEvent) {
        when (event) {
            is LiveEvent.AudioOut -> {
                failures = 0
                audio.play(event.pcm24k)
                setState(LiveState.SPEAKING)
            }
            LiveEvent.Interrupted -> {
                audio.clearPlayback()
                setState(LiveState.LISTENING)
            }
            is LiveEvent.UserTranscript -> {
                startTurnIfNeeded()
                if (event.final) {
                    userBuf.setLength(0)
                    userBuf.append(event.text.trim())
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
                newTurn = true
                if (running == null && queued == 0) setState(LiveState.LISTENING)
            }
            is LiveEvent.Usage -> Unit
            is LiveEvent.GoingAway -> reconnectOrStop()
            is LiveEvent.Failed ->
                if (event.retryable && failures++ == 0) reconnectOrStop() else stop(if (event.retryable) CUT_MESSAGE else event.message)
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
        setState(LiveState.ACTING, tool?.progressText(call.arguments).orEmpty())
        val job = scope.launch {
            val outcome = gate.run(tool, LlmToolCall(call.id, call.name, call.arguments), onProgress = { text -> setState(LiveState.ACTING, text) })
            reply(call, outcome.result)
        }
        running = call.id to job
        job.join()
        running = null
        if (job.isCancelled && active) reply(call, ToolResult("Cancelado.", isError = true))
        if (queued == 0 && active) setState(LiveState.LISTENING)
    }

    private fun reply(call: LiveEvent.ToolCall, result: ToolResult) {
        session?.sendToolResult(call.id, call.name, result)
    }

    private fun setState(state: LiveState, status: String = "") {
        if (!active) return
        _ui.update { it.copy(state = state, status = status) }
    }

    private companion object {
        const val MAX_IDENTICAL_CALLS = 50
        const val LEVEL_EVERY = 3
        const val CUT_MESSAGE = "Se cortó la conexión del modo en vivo."
    }
}
