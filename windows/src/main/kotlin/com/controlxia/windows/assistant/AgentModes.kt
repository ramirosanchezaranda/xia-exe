package com.controlxia.windows.assistant

import com.controlxia.brain.tools.ActionCategory
import com.controlxia.windows.config.AgentMode

/** Lo que cambia algo en la PC; los modos guía y prueba no lo hacen. Mirar, leer y dibujar en la pizarra sí. */
private val ACTING = setOf(
    ActionCategory.SCREEN_CONTROL, ActionCategory.INPUT_CONTROL, ActionCategory.SENSITIVE,
    ActionCategory.OPEN_APPS, ActionCategory.CLOSE_APPS, ActionCategory.POWER, ActionCategory.LOCK_SCREEN,
)

/** Herramientas de categoría «controlar programas» que solo leen. */
private val READ_ONLY = setOf("screen_read", "list_routines", "save_routine", "delete_routine")

/**
 * Los modos de freefall: en **guía** el agente señala y explica pero no toca nada; en **prueba** muestra dónde
 * actuaría y no hace clic. Devuelve el motivo para no hacer la acción (va al modelo como resultado), o null.
 */
fun modeRefusal(mode: AgentMode, tool: String, category: ActionCategory, what: String): String? {
    if (mode == AgentMode.ACT || category !in ACTING || tool in READ_ONLY) return null
    return when (mode) {
        AgentMode.GUIDE -> "Modo guía: no toco nada. Marcá el lugar con overlay_mark, explicale al usuario cómo hacerlo " +
            "y esperalo con wait_for_user."
        AgentMode.DRY_RUN -> "Modo prueba: no lo hice a propósito ($what). Seguí planeando como si se hubiera hecho y al " +
            "final contale al usuario, paso por paso, qué habrías hecho."
        AgentMode.ACT -> null
    }
}

/** La regla del modo para el prompt del sistema. */
fun modePrompt(mode: AgentMode): String = when (mode) {
    AgentMode.ACT -> ""
    AgentMode.GUIDE -> "Estás en MODO GUÍA: no hacés acciones en la PC. Mirá la pantalla, marcá con overlay_mark dónde " +
        "tiene que tocar el usuario, explicalo en una frase y esperalo con wait_for_user."
    AgentMode.DRY_RUN -> "Estás en MODO PRUEBA: las acciones no se hacen, solo se muestra dónde irían. Planeá la tarea " +
        "completa y al final resumí qué harías, paso por paso."
}

fun modeName(mode: AgentMode): String = when (mode) {
    AgentMode.ACT -> "normal"
    AgentMode.GUIDE -> "guía"
    AgentMode.DRY_RUN -> "prueba"
}
