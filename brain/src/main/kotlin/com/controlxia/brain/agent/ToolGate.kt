package com.controlxia.brain.agent

import com.controlxia.brain.llm.ToolCall
import com.controlxia.brain.tools.ActionCategory
import com.controlxia.brain.tools.Confirmer
import com.controlxia.brain.tools.DynamicCategory
import com.controlxia.brain.tools.PermissionPolicy
import com.controlxia.brain.tools.PermissionStore
import com.controlxia.brain.tools.Tool
import com.controlxia.brain.tools.ToolResult
import kotlinx.coroutines.CancellationException

/** Lo que pasó al pedir una tool: el resultado para el modelo y la acción para el historial. */
data class GateOutcome(
    val result: ToolResult,
    val action: ExecutedAction?,
    /** El usuario dijo que no: el pedido se corta. */
    val denied: Boolean = false,
)

/**
 * Puerta común para ejecutar tools: aplica los permisos (RF-17/RF-18), frena
 * las repeticiones idénticas y traduce los errores a texto. La usan el
 * asistente normal y el modo en vivo.
 *
 * [beforeRun] corre justo antes de ejecutar (ya autorizada): devuelve null
 * para seguir o el motivo para no hacerlo (ej. el usuario está usando la PC).
 */
class ToolGate(
    private val permissions: PermissionStore,
    private val confirmer: Confirmer,
    private val maxIdenticalCalls: Int = 2,
    private val beforeRun: suspend (Tool, ToolCall) -> String? = { _, _ -> null },
) {
    private val approved = mutableSetOf<ActionCategory>()
    private val repeats = mutableMapOf<String, Int>()

    /** Olvida las aprobaciones y las repeticiones (al empezar un pedido). */
    fun reset() {
        approved.clear()
        repeats.clear()
    }

    /** Olvida solo las repeticiones (ej. el usuario volvió a hablar). */
    fun resetRepeats() = repeats.clear()

    /** [countRepeats] es false para los pasos de una tanda (do_steps), donde repetir una tecla es normal. */
    suspend fun run(tool: Tool?, call: ToolCall, onProgress: (String) -> Unit = {}, countRepeats: Boolean = true): GateOutcome {
        val signature = call.name + call.arguments.toString()
        val counted = countRepeats && tool?.countsAsRepeat(call.arguments) != false
        val count = if (counted) (repeats[signature] ?: 0) + 1 else 0
        if (counted) repeats[signature] = count
        if (count > maxIdenticalCalls) {
            return GateOutcome(
                ToolResult(
                    "No repitas esta acción con los mismos datos: ya se ejecutó. Si no dio el resultado " +
                        "esperado, probá otra herramienta o decile al usuario qué pasó.",
                    isError = true,
                ),
                action = null,
            )
        }
        if (tool == null) {
            return GateOutcome(ToolResult("La herramienta ${call.name} no existe o está bloqueada.", isError = true), null)
        }

        val refusal = authorize(tool, call)
        if (refusal != null) {
            return GateOutcome(ToolResult(refusal.result, isError = true), refusal, denied = refusal.status == ActionStatus.DENIED)
        }

        val skip = beforeRun(tool, call)
        if (skip != null) {
            return GateOutcome(ToolResult(skip, isError = true), action(call, skip, ActionStatus.FAILED))
        }

        onProgress(tool.progressText(call.arguments))
        val result = try {
            tool.run(call.arguments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("Error al ejecutar ${call.name}: ${e.message}", isError = true)
        }
        // Después de una acción la pantalla cambió: volver a mirarla ya no es repetir.
        if (!isObservation(call.name)) repeats.keys.removeAll { key -> isObservation(key.substringBefore('{')) }
        return GateOutcome(result, action(call, result.text, if (result.isError) ActionStatus.FAILED else ActionStatus.DONE))
    }

    /** Herramientas que solo miran (leer la pantalla, listar ventanas, leer notas): no cambian nada. */
    private fun isObservation(name: String): Boolean =
        name.contains("read") || name.startsWith("list_") || name.contains("screenshot") || name == "load_tools"

    /** Devuelve null si la acción puede ejecutarse, o la acción rechazada con el motivo. */
    private suspend fun authorize(tool: Tool, call: ToolCall): ExecutedAction? {
        val dynamic = tool as? DynamicCategory
        val category = dynamic?.categoryNow(call.arguments) ?: tool.categoryFor(call.arguments)
        return when (permissions.policy(category)) {
            PermissionPolicy.ALLOW -> null
            PermissionPolicy.BLOCK -> action(call, "Acción bloqueada por el usuario en la configuración.", ActionStatus.BLOCKED)
            PermissionPolicy.ASK -> {
                // Lo delicado (enviar, comprar, borrar) se pregunta cada vez, no una por pedido.
                if (category in approved && category != ActionCategory.SENSITIVE) {
                    null
                } else if (confirmer.confirm(dynamic?.confirmationQuestionNow(call.arguments) ?: tool.confirmationQuestion(call.arguments))) {
                    approved += category
                    null
                } else {
                    action(call, "El usuario no autorizó la acción.", ActionStatus.DENIED)
                }
            }
        }
    }

    private fun action(call: ToolCall, text: String, status: ActionStatus) =
        ExecutedAction(tool = call.name, arguments = call.arguments, result = text, status = status)
}
