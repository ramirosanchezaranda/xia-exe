package com.controlxia.brain.live

import com.controlxia.brain.llm.ChatMessage
import com.controlxia.brain.llm.ChatRole
import com.controlxia.brain.llm.ImageData
import com.controlxia.brain.llm.LlmConfig
import com.controlxia.brain.llm.LlmException
import com.controlxia.brain.llm.LlmProvider
import com.controlxia.brain.llm.LlmProviderFactory
import com.controlxia.brain.llm.LlmResponse
import com.controlxia.brain.llm.ModelCapabilities
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.ToolGroup
import com.controlxia.brain.tools.ToolResult
import com.controlxia.brain.tools.ToolRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Modo en vivo "encadenado", para cerebros sin voz en tiempo real (Groq, Ollama y cualquier otro): el micrófono
 * queda abierto, [SpeechSegmenter] corta las frases, [transcribe] las pasa a texto, el LLM elegido piensa y pide
 * herramientas (que corre el [LiveController] de siempre, con sus permisos y confirmaciones) y [synthesize] convierte
 * la respuesta en audio. Tarda más que Gemini Live u OpenAI Realtime, pero funciona con cualquier modelo.
 */
class CascadeLiveSession(
    /** El cerebro principal y sus respaldos. */
    private val configs: () -> List<LlmConfig>,
    /** Audio de 16 kHz a texto; vacío si no se entendió nada. */
    private val transcribe: suspend (ShortArray) -> String,
    /** Texto a PCM de 16 bits a 24 kHz; null si no se pudo. */
    private val synthesize: suspend (String) -> ByteArray?,
    /** null si se puede arrancar; si no, por qué no (ej. falta la transcripción). */
    private val readiness: () -> String? = { null },
    /** true si la frase es un "pará" / "basta": corta lo que se esté haciendo. */
    private val isStop: (String) -> Boolean = { false },
    private val providerFactory: (LlmConfig) -> LlmProvider = LlmProviderFactory::create,
    /**
     * Las herramientas agrupadas, como en el asistente normal: en cada pedido van solo los grupos que corresponden
     * (y los usados hace poco) más `load_tools`. Mandarlas todas pasa el límite de Groq gratis (8.000 tokens por
     * minuto) y el modelo no llega a hacer nada. Vacío = todas las de la sesión.
     */
    private val toolGroups: () -> List<ToolGroup> = { emptyList() },
    private val segmenter: SpeechSegmenter = SpeechSegmenter(),
    /** Para el registro: cada frase, cada paso del modelo y los errores. */
    private val log: (String) -> Unit = {},
    private val maxSteps: Int = 25,
    private val toolTimeoutMs: Long = 10 * 60_000L,
    /** Cuánto se espera una captura nueva después de una acción (la manda el controlador). */
    private val frameWaitMs: Long = 900,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default,
) : RealtimeSession {

    override val capabilities = LiveCapabilities(continuousVideo = false, minFrameIntervalMs = 500, inputSampleRate = 16_000)

    private val channel = Channel<LiveEvent>(Channel.UNLIMITED)
    override val events: Flow<LiveEvent> = channel.receiveAsFlow()

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var setup: LiveSetup? = null
    private val history = ArrayList<ChatMessage>()
    private val historyLock = Any()

    /** Frases que llegaron mientras se trabaja: se suman antes del próximo paso del modelo. */
    private val pending = ArrayDeque<String>()
    @Volatile private var turn: Job? = null
    @Volatile private var speech: Job? = null
    private val results = ConcurrentHashMap<String, CompletableDeferred<ToolResult>>()

    @Volatile private var lastFrame: ByteArray? = null
    @Volatile private var frameVersion = 0
    private var sentFrameVersion = 0
    @Volatile private var closed = false
    private val recentGroups = ArrayDeque<Set<String>>()
    private var callSeq = 0

    override suspend fun connect(setup: LiveSetup) {
        if (configs().isEmpty()) {
            throw LiveException("Para el modo en vivo con Groq o un modelo local, primero elegí el cerebro en Configuración → Cerebro.")
        }
        readiness()?.let { throw LiveException(it) }
        this.setup = setup
        synchronized(historyLock) {
            history.clear()
            history += ChatMessage(ChatRole.SYSTEM, setup.instructions + "\n\n" + CASCADE_NOTE)
        }
    }

    /** No hay conexión que se corte: no hace nada. */
    override suspend fun reconnect() = Unit

    override fun sendAudio(pcm16k: ShortArray) {
        if (closed) return
        when (val e = segmenter.accept(pcm16k)) {
            SpeechSegmenter.Event.Started -> {
                // El usuario habla encima: se corta la voz del agente (y el controlador manda una captura nueva).
                if (speech?.isActive == true) speech?.cancel()
                log("voz detectada")
                channel.trySend(LiveEvent.Interrupted)
                if (turn?.isActive != true) channel.trySend(LiveEvent.Working("Te escucho…", listening = true))
            }
            is SpeechSegmenter.Event.Ended -> {
                log("fin de frase: ${e.pcm.size / 16} ms de audio")
                scope.launch { onUtterance(e.pcm) }
            }
            null -> Unit
        }
    }

    override fun sendFrame(jpeg: ByteArray): Boolean {
        lastFrame = jpeg
        frameVersion++
        return true
    }

    override fun sendText(text: String) {
        if (closed || text.isBlank()) return
        scope.launch { onText(text.trim(), fromUser = !text.startsWith("(Aviso de la app")) }
    }

    override fun sendToolResult(id: String, name: String, result: ToolResult) {
        results.remove(id)?.complete(result)
    }

    override fun close() {
        if (closed) return
        closed = true
        results.values.forEach { it.complete(ToolResult("Cancelado.", isError = true)) }
        results.clear()
        scope.cancel()
        channel.close()
    }

    // ------------------------------------------------------------------ Frases

    private suspend fun onUtterance(pcm: ShortArray) {
        if (pcm.size < MIN_UTTERANCE_SAMPLES) return
        val busy = turn?.isActive == true
        if (!busy) channel.trySend(LiveEvent.Working("Transcribiendo…"))
        val startedAt = System.currentTimeMillis()
        val text = try {
            transcribe(pcm).trim()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("transcripción: ${e.message}")
            say("No pude transcribir lo que dijiste: ${e.message}")
            if (!busy) channel.trySend(LiveEvent.TurnComplete)
            return
        }
        log("oí «${text.take(160)}» (${pcm.size / 16} ms de audio, transcripto en ${(System.currentTimeMillis() - startedAt) / 1000.0} s)")
        if (text.isEmpty()) {
            if (!busy) channel.trySend(LiveEvent.Working("No te entendí: repetilo un poco más fuerte", listening = true))
            return
        }
        channel.trySend(LiveEvent.UserTranscript(text, true))
        onText(text, fromUser = true)
    }

    private fun onText(text: String, fromUser: Boolean) {
        val running = turn
        if (running?.isActive == true) {
            if (fromUser && isStop(text)) {
                running.cancel()
                speech?.cancel()
                synchronized(pending) { pending.clear() }
                val ids = results.keys.toList()
                ids.forEach { results.remove(it)?.complete(ToolResult("Cancelado: el usuario dijo que pare.", isError = true)) }
                if (ids.isNotEmpty()) channel.trySend(LiveEvent.ToolCancel(ids))
                channel.trySend(LiveEvent.Interrupted)
                scope.launch { say("Listo, paré."); channel.trySend(LiveEvent.TurnComplete) }
                return
            }
            synchronized(pending) { pending.addLast(text) }
            return
        }
        synchronized(pending) { pending.addLast(text) }
        turn = scope.launch { runTurn() }
    }

    // ------------------------------------------------------------------ Turno del modelo

    private suspend fun runTurn() {
        turnBody()
        // Si se canceló (el usuario dijo que pare), esto ya no corre: el aviso de fin lo da quien cortó.
        speech?.join()
        if (!closed) channel.trySend(LiveEvent.TurnComplete)
    }

    private suspend fun turnBody() {
        val s = setup ?: return
        val groups = toolGroups()
        val active = mutableSetOf<String>()
        try {
            var steps = 0
            while (steps++ < maxSteps) {
                val said = takePending()
                said.forEach { addMessage(ChatMessage(ChatRole.USER, it)) }
                said.forEach { active += ToolRouter.matching(it, groups) }
                attachFrameIfNew()
                val offered = offeredTools(s.tools, groups, active)
                val askedAt = System.currentTimeMillis()
                log("paso $steps: ${offered.specs.size} herramientas")
                val response = try {
                    complete(snapshot(), offered.specs).also {
                        log(
                            "respuesta en ${(System.currentTimeMillis() - askedAt) / 1000.0} s: " +
                                if (it.toolCalls.isEmpty()) "«${it.text.take(160)}»" else "pide ${it.toolCalls.joinToString { c -> c.name }}",
                        )
                    }
                } catch (e: LlmException) {
                    log("cerebro: ${e.statusCode ?: "red"} ${e.message.orEmpty().take(300)}")
                    say(e.spokenMessage)
                    return
                }
                addMessage(response.assistantMessage)
                if (response.text.isNotBlank()) say(response.text)
                if (response.toolCalls.isEmpty()) {
                    if (hasPending()) continue
                    return
                }
                val framesBefore = frameVersion
                for (call in response.toolCalls) {
                    val id = call.id.ifBlank { "call_${callSeq + 1}" }
                    // load_tools lo resuelve la sesión: suma el grupo para el próximo paso.
                    val result = offered.local[call.name]?.run(call.arguments) ?: runTool(id, call.name, call.arguments)
                    addMessage(
                        ChatMessage(
                            ChatRole.TOOL, result.text, images = listOfNotNull(result.image.takeIf { canSee() }),
                            toolCallId = id, toolName = call.name, isError = result.isError,
                        ),
                    )
                }
                // Después de tocar la pantalla, el controlador manda una captura: se la espera un momento.
                if (canSee() && lastFrame != null) waitForFrame(framesBefore)
            }
            say("Me quedé sin pasos para esto. Decime cómo sigo.")
        } finally {
            synchronized(recentGroups) {
                recentGroups.addLast(active.toSet())
                while (recentGroups.size > RECENT_TURNS) recentGroups.removeFirst()
            }
        }
    }

    private class Offered(val specs: List<ToolSpec>, val local: Map<String, com.controlxia.brain.tools.Tool>)

    /** Lo básico, los grupos activos y los de los últimos turnos, lo que no está en ningún grupo y `load_tools`. */
    private fun offeredTools(all: List<ToolSpec>, groups: List<ToolGroup>, active: MutableSet<String>): Offered {
        if (groups.isEmpty()) return Offered(all, emptyMap())
        active += groups.filter { it.alwaysOn }.map { it.id }
        synchronized(recentGroups) { recentGroups.forEach { active += it } }
        val grouped = groups.flatMap { g -> g.tools.map { it.spec.name } }.toSet()
        val wanted = groups.filter { it.id in active }.flatMap { g -> g.tools.map { it.spec.name } }.toSet()
        // Las de la sesión mandan (ej. el computer del modo en vivo reemplaza al normal con el mismo nombre).
        val specs = all.filter { it.name in wanted || it.name !in grouped }.toMutableList()
        val inactive = groups.filter { it.id !in active && it.tools.any { t -> t.spec.name in all.map { a -> a.name } } }
        if (inactive.isEmpty()) return Offered(specs, emptyMap())
        val load = ToolRouter.loadTool(inactive) { id -> groups.firstOrNull { it.id == id }?.also { active += it.id } }
        return Offered(specs + load.spec, mapOf(load.spec.name to load))
    }

    private suspend fun runTool(id: String, name: String, arguments: kotlinx.serialization.json.JsonObject): ToolResult {
        // Algunos modelos locales repiten o no dan identificadores: el del evento es siempre único.
        val key = "c${++callSeq}_$id"
        val done = CompletableDeferred<ToolResult>()
        results[key] = done
        channel.trySend(LiveEvent.ToolCall(key, name, arguments))
        return withTimeoutOrNull(toolTimeoutMs) { done.await() }
            ?: ToolResult("La herramienta tardó demasiado.", isError = true).also {
                results.remove(key)
                channel.trySend(LiveEvent.ToolCancel(listOf(key)))
            }
    }

    private suspend fun waitForFrame(before: Int) {
        if (frameVersion != before) return
        withTimeoutOrNull(frameWaitMs) {
            while (frameVersion == before) kotlinx.coroutines.delay(50)
        }
    }

    private suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): LlmResponse {
        var first: LlmException? = null
        val chain = configs().distinctBy { Triple(it.type, it.model, it.baseUrl) }
        for ((index, config) in chain.withIndex()) {
            val name = config.model.ifBlank { config.type.name }
            channel.trySend(LiveEvent.Working("Pensando con $name…"))
            // Si tarda, el indicador lo dice: así se sabe que no está colgado.
            val progress = com.controlxia.brain.llm.LlmProgress { text -> log(text); channel.trySend(LiveEvent.Working(text)) }
            val ticker = scope.launch {
                val startedAt = System.currentTimeMillis()
                kotlinx.coroutines.delay(SLOW_NOTICE_MS)
                while (true) {
                    if (System.currentTimeMillis() - progress.lastReportAt > 3_500)
                        channel.trySend(LiveEvent.Working("$name sigue pensando… ${(System.currentTimeMillis() - startedAt) / 1000} s"))
                    kotlinx.coroutines.delay(3_000)
                }
            }
            try {
                return kotlinx.coroutines.withContext(progress) { providerFactory(config).complete(messages, tools) }
            } catch (e: LlmException) {
                log("${config.type}/$name falló: ${e.statusCode ?: "red"} ${e.message.orEmpty().take(300)}")
                if (first == null) first = e
                // Último proveedor y límite por minuto: se espera (avisando) y se reintenta una vez.
                val wait = e.retryAfterMs
                if (index == chain.lastIndex && e.statusCode == 429 && wait != null && wait <= 45_000L) {
                    channel.trySend(LiveEvent.Working("Espero ${(wait + 999) / 1000} s por el límite gratis del proveedor…"))
                    kotlinx.coroutines.delay(wait + 500)
                    try {
                        return kotlinx.coroutines.withContext(progress) { providerFactory(config).complete(messages, tools) }
                    } catch (again: LlmException) {
                        log("${config.type}/$name volvió a fallar: ${again.statusCode ?: "red"}")
                    }
                }
            } finally {
                ticker.cancel()
            }
        }
        throw first ?: LlmException("Sin proveedores de LLM")
    }

    /** La voz: frase por frase, para que la primera suene apenas está lista. */
    private suspend fun say(text: String) {
        val clean = speakable(text)
        if (clean.isEmpty()) return
        channel.trySend(LiveEvent.ModelTranscript(clean, true))
        speech?.join()
        val job = scope.launch {
            for (sentence in sentences(clean)) {
                // Con tope: si la voz de Windows se cuelga, el turno no puede quedar esperando para siempre.
                val pcm = try {
                    withTimeoutOrNull(SYNTH_TIMEOUT_MS + sentence.length * 60L) { synthesize(sentence) }
                        .also { if (it == null) log("la voz no respondió a tiempo: «${sentence.take(60)}»") }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("la voz falló: ${e.message}")
                    null
                }
                if (pcm != null && pcm.isNotEmpty()) channel.trySend(LiveEvent.AudioOut(pcm))
                else if (pcm != null) log("la voz devolvió audio vacío")
            }
        }
        speech = job
    }

    // ------------------------------------------------------------------ Historial y capturas

    private fun canSee(): Boolean = configs().firstOrNull()?.let { ModelCapabilities.supportsVision(it.type, it.model) } == true

    /** Suma la última captura si cambió desde el paso anterior; las anteriores se sacan para no gastar contexto. */
    private fun attachFrameIfNew() {
        val frame = lastFrame ?: return
        val version = frameVersion
        if (version == sentFrameVersion || !canSee()) return
        sentFrameVersion = version
        synchronized(historyLock) {
            for (i in history.indices) if (history[i].images.isNotEmpty()) history[i] = history[i].copy(images = emptyList())
            history += ChatMessage(
                ChatRole.USER,
                "(Captura actual de la pantalla, la manda la app)",
                images = listOf(ImageData(Base64.getEncoder().encodeToString(frame), "image/jpeg")),
            )
        }
    }

    private fun addMessage(message: ChatMessage) = synchronized(historyLock) {
        history += message
        trim()
    }

    /** Deja el sistema y las últimas frases; corta siempre en un mensaje del usuario para no separar herramientas. */
    private fun trim() {
        if (history.size <= MAX_HISTORY) return
        var cut = history.size - MAX_HISTORY
        while (cut < history.size && history[cut].role != ChatRole.USER) cut++
        if (cut >= history.size - 1) return
        val system = history.first()
        val kept = history.subList(cut, history.size).toList()
        history.clear()
        history += system
        history += kept
    }

    private fun snapshot(): List<ChatMessage> = synchronized(historyLock) { history.toList() }
    private fun takePending(): List<String> = synchronized(pending) { pending.toList().also { pending.clear() } }
    private fun hasPending(): Boolean = synchronized(pending) { pending.isNotEmpty() }

    companion object {
        private const val MAX_HISTORY = 40
        private const val RECENT_TURNS = 2
        /** Menos de un cuarto de segundo es un golpe o un ruido, no una frase. */
        private const val MIN_UTTERANCE_SAMPLES = 4_000
        private const val SLOW_NOTICE_MS = 6_000L
        private const val SYNTH_TIMEOUT_MS = 12_000L

        const val CASCADE_NOTE =
            "Lo que dice el usuario te llega ya transcripto, y lo que respondas se lee en voz alta: contestá en una o " +
                "dos frases cortas, en texto plano, sin listas, emojis ni markdown. Si en la conversación no hay una " +
                "captura de la pantalla, usá screen_read para ver qué hay antes de tocar algo. Las capturas que te " +
                "manda la app son la referencia de las coordenadas de computer."

        /** Saca lo que no se puede leer en voz alta (markdown, enlaces, código). */
        fun speakable(text: String): String = text
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("https?://\\S+"), "el enlace")
            .replace(Regex("[*_`#>|~]"), "")
            .replace(Regex("(?m)^\\s*[-•]\\s+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        /** Corta en frases, juntando las muy cortas para que la voz no suene entrecortada. */
        fun sentences(text: String): List<String> {
            val raw = text.split(Regex("(?<=[.!?…:;])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
            val out = ArrayList<String>()
            for (part in raw) {
                if (out.isNotEmpty() && (out.last().length < 25 || part.length < 12)) out[out.lastIndex] = out.last() + " " + part
                else out += part
            }
            return out
        }
    }
}
