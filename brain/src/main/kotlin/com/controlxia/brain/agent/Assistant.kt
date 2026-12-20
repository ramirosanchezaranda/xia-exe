package com.controlxia.brain.agent

import com.controlxia.brain.llm.ChatMessage
import com.controlxia.brain.llm.ChatRole
import com.controlxia.brain.llm.LlmConfig
import com.controlxia.brain.llm.LlmException
import com.controlxia.brain.llm.LlmProvider
import com.controlxia.brain.llm.LlmProviderFactory
import com.controlxia.brain.llm.LlmResponse
import com.controlxia.brain.llm.ToolCall
import com.controlxia.brain.llm.ToolSpec
import com.controlxia.brain.tools.Confirmer
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.PermissionStore
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolGroup
import com.controlxia.brain.tools.ToolRouter
import com.controlxia.brain.tools.ToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/** Qué pasó con una acción pedida por el modelo. */
enum class ActionStatus { DONE, FAILED, DENIED, BLOCKED }

data class ExecutedAction(
    val tool: String,
    val arguments: JsonObject,
    val result: String,
    val status: ActionStatus,
)

/** Resultado de procesar un pedido: la frase a decir y lo que se ejecutó. */
data class AssistantReply(
    val spoken: String,
    val actions: List<ExecutedAction> = emptyList(),
    val error: String? = null,
)

/**
 * Cerebro del asistente. Toma el pedido transcripto, lo manda al LLM con el
 * catálogo de tools y ejecuta en bucle lo que el modelo pida hasta que
 * responde con texto (ej. "abrí el bloc de notas y escribí hola" son varios
 * pasos). Aplica las políticas de permiso de cada acción (RF-17/RF-18) y usa
 * proveedores de respaldo si el principal falla.
 *
 * Nunca lanza (salvo cancelación): los errores se traducen a una frase.
 */
class Assistant(
    /** Proveedor principal seguido de los de respaldo. Vacío = sin configurar. */
    private val llmConfigs: () -> List<LlmConfig>,
    private val tools: () -> List<Tool>,
    private val permissions: PermissionStore,
    private val confirmer: Confirmer,
    private val systemPrompt: () -> String,
    private val providerFactory: (LlmConfig) -> LlmProvider = LlmProviderFactory::create,
    private val maxSteps: Int = 15,
    /**
     * Herramientas agrupadas. Si se da, reemplaza a [tools]: en cada pedido
     * van solo los grupos que corresponden (y los usados hace poco), más
     * `load_tools` para que el modelo pida otro si le falta.
     */
    private val toolGroups: (() -> List<ToolGroup>)? = null,
    /** Corre antes de cada tool ya autorizada: null para seguir, o el motivo para no hacerla. */
    beforeTool: suspend (Tool, ToolCall) -> String? = { _, _ -> null },
    /**
     * Modelo (y respaldos) para los pasos en los que está activo un grupo que
     * usa capturas. Vacío = el mismo de [llmConfigs].
     */
    private val screenConfigs: () -> List<LlmConfig> = { emptyList() },
    /** Si el pedido usa alguna de estas, es una tarea larga y el límite pasa a [maxTaskSteps]. */
    private val longTaskTools: Set<String> = setOf("computer", "do_steps"),
    private val maxTaskSteps: Int = 60,
    /** Registro paso a paso (modelo, herramientas, tiempos, errores) para encontrar por qué algo no anduvo. */
    private val trace: (String) -> Unit = {},
) {

    /** Permisos y guardia de repeticiones de este asistente (la comparte el `do_steps`). */
    val gate = ToolGate(permissions, confirmer, MAX_IDENTICAL_CALLS, beforeTool)

    /** Grupos usados en los últimos pedidos: siguen disponibles para "y ahora…". */
    private val recentGroups = ArrayDeque<Set<String>>()

    val memory = ConversationMemory()
    private val mutex = Mutex()

    /** Lo que el usuario agregó mientras se trabaja; se lee al empezar cada paso. */
    private val steerLock = Any()
    private val pending = ArrayDeque<String>()
    private var busy = false

    /**
     * Le pasa al pedido en curso algo que el usuario agregó ("hacé los números
     * más grandes"). Devuelve false si no hay ningún pedido corriendo.
     */
    fun steer(text: String): Boolean = synchronized(steerLock) {
        if (!busy || text.isBlank()) return false
        pending.addLast(text.trim())
        true
    }

    private fun takePending(): List<String> = synchronized(steerLock) { pending.toList().also { pending.clear() } }

    /** true si se puede terminar el pedido (no llegó nada nuevo del usuario). */
    private fun tryFinish(): Boolean = synchronized(steerLock) {
        if (pending.isEmpty()) busy = false
        !busy
    }

    suspend fun process(
        command: String,
        onProgress: (String) -> Unit = {},
    ): AssistantReply {
        if (mutex.isLocked) {
            trace("espera: hay un pedido anterior todavía en marcha")
            onProgress("Termino lo anterior y sigo…")
        }
        return mutex.withLock { processLocked(command, onProgress) }
    }

    private suspend fun processLocked(command: String, onProgress: (String) -> Unit): AssistantReply {
        val started = System.currentTimeMillis()
        trace("pedido: «${command.take(200)}»")
        val configs = llmConfigs()
        if (configs.isEmpty()) {
            trace("sin cerebro configurado")
            return AssistantReply(
                spoken = "Necesito que configures el cerebro para poder entenderte.",
                error = "LLM sin configurar",
            )
        }

        val groups = toolGroups?.invoke()?.map { g ->
            g.copy(tools = g.tools.filter { permissions.policy(it.category) != PermissionPolicy.BLOCK })
        }?.filter { it.tools.isNotEmpty() }
        val activeGroups = mutableSetOf<String>()
        if (groups != null) {
            activeGroups += groups.filter { it.alwaysOn }.map { it.id }
            activeGroups += ToolRouter.matching(command, groups)
            recentGroups.forEach { activeGroups += it }
        }
        val plainTools = if (groups == null) tools().filter { permissions.policy(it.category) != PermissionPolicy.BLOCK } else emptyList()

        /** Las herramientas de este paso (cambian si el modelo carga un grupo). */
        fun currentTools(): List<Tool> {
            if (groups == null) return plainTools
            val active = groups.filter { it.id in activeGroups }.flatMap { it.tools }.distinctBy { it.spec.name }
            val inactive = groups.filter { it.id !in activeGroups }
            return if (inactive.isEmpty()) active else active + ToolRouter.loadTool(inactive) { id ->
                groups.firstOrNull { it.id == id }?.also { activeGroups += it.id }
            }
        }
        val actions = mutableListOf<ExecutedAction>()
        // Dentro de un mismo pedido, una categoría confirmada no se vuelve a preguntar
        // y una acción idéntica no se repite más de MAX_IDENTICAL_CALLS veces.
        gate.reset()
        var checked = false
        var claimedText: String? = null

        memory.startTurn(command)
        synchronized(steerLock) {
            pending.clear()
            busy = true
        }

        try {
            var step = -1
            while (true) {
                step++
                val limit = if (actions.any { it.tool in longTaskTools }) maxTaskSteps else maxSteps
                if (step >= limit) break
                for (extra in takePending()) {
                    memory.add(ChatMessage(ChatRole.USER, "El usuario agrega mientras trabajás: «$extra»"))
                    onProgress("Entendido: $extra")
                }
                val messages = buildList {
                    add(ChatMessage(ChatRole.SYSTEM, systemPrompt()))
                    addAll(memory.history())
                }
                val stepTools = currentTools()
                val byName = stepTools.associateBy { it.spec.name }
                val visionStep = groups != null && groups.any { it.needsVision && it.id in activeGroups }
                val stepConfigs = if (visionStep) screenConfigs().ifEmpty { configs } else configs
                val chars = messages.sumOf { it.content.length } + stepTools.sumOf { it.spec.description.length + it.spec.parameters.toString().length }
                trace(
                    "paso ${step + 1}: ${stepConfigs.first().type}/${stepConfigs.first().model} · ${messages.size} mensajes · " +
                        "${stepTools.size} herramientas · ~${chars / 4} tokens" + if (messages.any { it.images.isNotEmpty() }) " · con captura" else "",
                )
                val response = completeWithFallback(stepConfigs, messages, stepTools.map { it.spec }, onProgress)
                trace(
                    "respuesta: " + if (response.toolCalls.isEmpty()) "«${response.text.take(160)}»"
                    else "pide ${response.toolCalls.joinToString { it.name }}",
                )
                memory.add(response.assistantMessage)

                if (response.toolCalls.isEmpty()) {
                    // El modelo contestó "OK" al control: vale la respuesta anterior.
                    val text = if (claimedText != null && response.text.trim().trimEnd('.').equals("ok", ignoreCase = true)) {
                        claimedText!!
                    } else {
                        response.text
                    }
                    if (!checked && TaskCheck.claimsUndoneAction(command, text, actions.count { it.tool != ToolRouter.LOAD_TOOLS })) {
                        checked = true
                        claimedText = text
                        memory.add(ChatMessage(ChatRole.USER, TaskCheck.NUDGE))
                        onProgress("Comprobando…")
                        continue
                    }
                    // Si el usuario agregó algo justo al final, se sigue trabajando con eso.
                    if (!tryFinish()) continue
                    rememberGroups(groups, activeGroups, actions)
                    val spoken = toSpeakable(text).ifBlank { "Listo." }
                    trace("listo en ${(System.currentTimeMillis() - started) / 1000.0} s, ${actions.size} acciones")
                    return AssistantReply(spoken, actions)
                }

                var denied = false
                val results = mutableListOf<Pair<Tool?, ToolResult>>()
                for (call in response.toolCalls) {
                    val tool = byName[call.name]
                    val result = if (denied) {
                        ToolResult("No ejecutado: el usuario canceló el pedido.", isError = true)
                    } else {
                        val outcome = gate.run(tool, call, onProgress)
                        if (outcome.denied) denied = true
                        outcome.action?.let { actions += it }
                        outcome.result
                    }
                    results += tool to result
                    trace("herramienta ${call.name} ${if (result.isError) "FALLÓ" else "ok"}: ${result.text.lineSequence().firstOrNull().orEmpty().take(160)}")
                    memory.add(
                        ChatMessage(
                            role = ChatRole.TOOL,
                            content = result.text,
                            images = listOfNotNull(result.image),
                            toolCallId = call.id,
                            toolName = call.name,
                            isError = result.isError,
                        ),
                    )
                }

                if (denied) {
                    val spoken = "Listo, no lo hago."
                    memory.add(ChatMessage(ChatRole.ASSISTANT, spoken))
                    return AssistantReply(spoken, actions)
                }

                // Atajo de latencia: "¿qué hora es?" no necesita otra vuelta al LLM.
                val direct = step == 0 && results.all { (tool, r) -> tool?.speakDirectly == true && !r.isError }
                if (direct) {
                    val spoken = results.joinToString(". ") { it.second.text }
                    memory.add(ChatMessage(ChatRole.ASSISTANT, spoken))
                    return AssistantReply(spoken, actions)
                }
                onProgress("Pensando…")
            }
            val used = if (actions.any { it.tool in longTaskTools }) maxTaskSteps else maxSteps
            val spoken = "Me quedé sin pasos para terminar eso. ¿Lo intentamos de otra forma?"
            memory.add(ChatMessage(ChatRole.ASSISTANT, spoken))
            return AssistantReply(spoken, actions, error = "Límite de $used pasos")
        } catch (e: CancellationException) {
            trace("cancelado")
            memory.add(ChatMessage(ChatRole.ASSISTANT, "(pedido cancelado)"))
            throw e
        } catch (e: LlmException) {
            trace("ERROR del proveedor ${e.statusCode ?: "(red)"}: ${e.message.orEmpty().take(400)}")
            // Se dice una frase corta; el JSON del proveedor queda en el historial.
            memory.add(ChatMessage(ChatRole.ASSISTANT, "(error: ${e.message})"))
            return AssistantReply(e.spokenMessage, actions, error = e.message)
        } catch (e: Exception) {
            trace("ERROR: ${e::class.simpleName}: ${e.message}")
            val spoken = "Tuve un problema para procesar eso: ${e.message}"
            memory.add(ChatMessage(ChatRole.ASSISTANT, "(error: ${e.message})"))
            return AssistantReply(spoken, actions, error = e.message)
        } finally {
            synchronized(steerLock) {
                busy = false
                pending.clear()
            }
        }
    }

    private companion object {
        const val MAX_IDENTICAL_CALLS = 2
        /** Hasta cuánto se espera si el proveedor pide esperar (límite por minuto de Groq). */
        const val MAX_WAIT_MS = 60_000L
        const val MAX_429_RETRIES = 3
        const val SLOW_NOTICE_MS = 6_000L
    }

    private suspend fun completeWithFallback(
        configs: List<LlmConfig>,
        messages: List<ChatMessage>,
        specs: List<ToolSpec>,
        onProgress: (String) -> Unit,
    ): LlmResponse {
        var firstError: LlmException? = null
        // Un respaldo igual al principal no es otro intento: solo gasta el mismo límite.
        val chain = configs.distinctBy { Triple(it.type, it.model, it.baseUrl) }
        for ((index, config) in chain.withIndex()) {
            try {
                return timed(config, onProgress) { providerFactory(config).complete(messages, specs) }
            } catch (e: LlmException) {
                trace("falló ${config.type}/${config.model}: ${e.statusCode ?: "red"} ${e.message.orEmpty().take(300)}")
                if (firstError == null) firstError = e
                // Sin respaldo que probar: límite por minuto (Groq gratis). Se espera lo que pide y se reintenta;
                // el presupuesto de tokens ya frena los pedidos siguientes para no volver a chocar.
                var error: LlmException = e
                var retries = 0
                while (index == chain.lastIndex && error.statusCode == 429 && retries++ < MAX_429_RETRIES) {
                    val wait = error.retryAfterMs ?: break
                    if (wait > MAX_WAIT_MS) break
                    onProgress("Espero ${(wait + 999) / 1000} s por el límite gratis del proveedor…")
                    trace("límite del proveedor: espero ${wait / 1000.0} s y reintento")
                    kotlinx.coroutines.delay(wait + 500)
                    try {
                        return timed(config, onProgress) { providerFactory(config).complete(messages, specs) }
                    } catch (again: LlmException) {
                        error = again
                    }
                }
            }
        }
        throw firstError ?: LlmException("Sin proveedores de LLM")
    }

    /**
     * Mide la llamada al modelo y, si tarda, lo va diciendo en pantalla ("Sigue pensando… 12 s") para que no
     * parezca colgado; queda en el registro cuánto tardó.
     */
    private suspend fun timed(config: LlmConfig, onProgress: (String) -> Unit, call: suspend () -> LlmResponse): LlmResponse =
        kotlinx.coroutines.coroutineScope {
            val start = System.currentTimeMillis()
            val progress = com.controlxia.brain.llm.LlmProgress { text -> trace(text); onProgress(text) }
            val ticker = launch {
                kotlinx.coroutines.delay(SLOW_NOTICE_MS)
                while (true) {
                    val s = (System.currentTimeMillis() - start) / 1000
                    // Si se está esperando por el límite del proveedor, ese aviso manda.
                    if (System.currentTimeMillis() - progress.lastReportAt > 3_500) onProgress("${config.model} sigue pensando… $s s")
                    if (s >= 30 && s % 30 < 3) trace("sigue esperando a ${config.type}/${config.model}: $s s")
                    kotlinx.coroutines.delay(3_000)
                }
            }
            try {
                kotlinx.coroutines.withContext(progress) { call() }
                    .also { trace("${config.model} respondió en ${(System.currentTimeMillis() - start) / 1000.0} s") }
            } finally {
                ticker.cancel()
            }
        }

    /** Anota en la memoria un pedido que se resolvió sin el modelo, para que el siguiente lo sepa. */
    fun remember(command: String, reply: String) {
        memory.startTurn(command)
        memory.add(ChatMessage(ChatRole.ASSISTANT, reply))
    }

    /** Recuerda los grupos que se usaron (por 3 pedidos) para que sigan a mano en la conversación. */
    private fun rememberGroups(groups: List<ToolGroup>?, active: Set<String>, actions: List<ExecutedAction>) {
        if (groups == null) return
        val usedNames = actions.map { it.tool }.toSet()
        val used = groups.filter { g -> !g.alwaysOn && g.id in active && g.tools.any { it.spec.name in usedNames } }.map { it.id }.toSet()
        recentGroups.addLast(used)
        while (recentGroups.size > 3) recentGroups.removeFirst()
    }
}
